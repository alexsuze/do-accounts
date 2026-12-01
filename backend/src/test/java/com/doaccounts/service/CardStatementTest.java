package com.doaccounts.service;

import com.doaccounts.model.Account;
import com.doaccounts.model.Category;
import com.doaccounts.model.Transaction;
import com.doaccounts.service.CardStatementService.CreateRequest;
import com.doaccounts.service.TransactionService.TransactionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

import static com.doaccounts.service.Fixture.ME;
import static com.doaccounts.service.Fixture.OTHER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 信用卡手動結帳與繳費（SD 4.12）。 */
class CardStatementTest {

    private final Fixture f = new Fixture();
    private final Account bank = f.account("銀行", "TWD");
    private final Account card = f.account(ME, "玉山卡", "credit_card", "TWD", "0", "2026-01-01");
    private final Category food;
    private final Category salary;

    CardStatementTest() {
        f.categoryService.ensureDefaults(ME);
        food = f.category(ME, "expense", "餐費");
        salary = f.category(ME, "income", "退款");
    }

    private Transaction spend(String amount, String date) {
        return f.txService.create(ME, Fixture.expense(card.id, food.id, amount, date));
    }

    private Transaction pay(String amount, String statementId) {
        var r = Fixture.transfer(bank.id, card.id, amount, null, null, "2026-11-30");
        return f.txService.create(ME, withStatement(r, statementId));
    }

    private static TransactionRequest withStatement(TransactionRequest r, String statementId) {
        return new TransactionRequest(r.kind(), r.date(), r.title(), r.note(), r.tags(), r.categoryId(), r.accountId(), r.amount(),
                r.toAccountId(), r.toAmount(), r.fee(), r.feeCategoryId(), r.version(), statementId);
    }

    private static void eq(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    @Test
    void closesPickedTransactionsAndLeavesTheRestForNextTime() {
        Transaction a = spend("500", "2026-11-01");
        Transaction b = spend("300", "2026-11-20");
        Transaction late = spend("200", "2026-11-29");
        f.txService.create(ME, Fixture.income(card.id, salary.id, "100", "2026-11-21"));   // 退款
        f.txService.create(ME, Fixture.transfer(bank.id, card.id, "50", null, null, "2026-11-10")); // 轉入不算消費

        var unbilled = f.statementService.unbilled(ME, card.id);
        assertEquals(4, unbilled.items().size(), "消費 3 筆＋退款 1 筆，轉入不列");
        eq("900", unbilled.total());

        var refund = unbilled.items().stream().filter(i -> i.amount().signum() > 0).findFirst().orElseThrow().transaction();
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id, b.id, refund.id), "2026-12-15", null));
        eq("700", s.amount());
        assertEquals("unpaid", s.status());
        assertEquals("2026-11-01", s.periodFrom());
        assertEquals("2026-11-21", s.periodTo());
        assertEquals(Dates.today().toString(), s.closedOn());

        var rest = f.statementService.unbilled(ME, card.id);
        assertEquals(List.of(late.id), rest.items().stream().map(i -> i.transaction().id).toList(), "沒勾的留到下次");
        // 已在帳單裡的不能再結一次
        assertThrows(ResponseStatusException.class,
                () -> f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), null, null)));
        assertThrows(ResponseStatusException.class,
                () -> f.statementService.create(ME, card.id, new CreateRequest(List.of(), null, null)));
    }

    @Test
    void amountIsFixedAtClosingTime() {
        Transaction a = spend("500", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), null, null));
        f.txService.delete(ME, a.id);
        var v = f.statementService.list(ME, card.id).getFirst();
        eq("500", v.amount());
        assertEquals(0, f.statementService.detail(ME, card.id, s.id()).items().size(), "刪掉的交易不列出");
    }

    @Test
    void paymentsLinkToStatementAndUpdateStatus() {
        Transaction a = spend("1000", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), "2026-12-15", null));

        Transaction p1 = pay("400", s.id());
        assertEquals(s.id(), p1.statementId);
        var v = f.statementService.list(ME, card.id).getFirst();
        assertEquals("partial", v.status());
        eq("400", v.paid());
        eq("600", v.remaining());
        assertEquals(1, f.statementService.open(ME).size());

        pay("600", s.id());
        v = f.statementService.list(ME, card.id).getFirst();
        assertEquals("paid", v.status());
        eq("0", v.remaining());
        assertTrue(f.statementService.open(ME).isEmpty(), "繳清後總覽不再顯示");
        assertTrue(f.statementService.unbilled(ME, card.id).items().isEmpty(), "繳卡費不會變成下一期的消費");

        // 繳卡費是轉帳，不計入收支
        assertEquals(Transaction.TRANSFER, p1.kind);
        assertNull(p1.categoryId);
    }

    @Test
    void paymentMustTargetTheSameCard() {
        Account other = f.account(ME, "國泰卡", "credit_card", "TWD", "0", "2026-01-01");
        Transaction a = spend("100", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), null, null));
        var r = Fixture.transfer(bank.id, other.id, "100", null, null, "2026-11-30");
        assertThrows(ResponseStatusException.class, () -> f.txService.create(ME, withStatement(r, s.id())));
        // 別人的帳單當作不存在
        assertThrows(ResponseStatusException.class, () -> f.statementService.list(OTHER, card.id));
    }

    @Test
    void editingKeepsOrClearsTheLink() {
        Transaction a = spend("100", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), null, null));
        Transaction p = pay("100", s.id());

        // 不帶 statement_id（例如表格編輯）：維持原本的對應
        var keep = Fixture.transfer(bank.id, card.id, "80", null, null, "2026-11-30");
        p = f.txService.update(ME, p.id, new TransactionRequest(keep.kind(), keep.date(), keep.title(), null, null, null, keep.accountId(),
                keep.amount(), keep.toAccountId(), null, null, null, p.version));
        assertEquals(s.id(), p.statementId);

        // 空字串：取消對應
        p = f.txService.update(ME, p.id, withStatement(new TransactionRequest(keep.kind(), keep.date(), keep.title(), null, null, null,
                keep.accountId(), keep.amount(), keep.toAccountId(), null, null, null, p.version), ""));
        assertNull(p.statementId);
    }

    @Test
    void deleteOnlyWithoutPayments() {
        Transaction a = spend("100", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), null, null));
        Transaction p = pay("50", s.id());
        assertThrows(ResponseStatusException.class, () -> f.statementService.delete(ME, card.id, s.id()));
        f.txService.delete(ME, p.id);
        f.statementService.delete(ME, card.id, s.id());
        assertEquals(1, f.statementService.unbilled(ME, card.id).items().size(), "刪除帳單後交易回到未結帳");
    }

    @Test
    void onlyCreditCardsHaveStatements() {
        assertThrows(ResponseStatusException.class, () -> f.statementService.unbilled(ME, bank.id));
    }

    @Test
    void backupRestoresStatementsAndPaymentLinks() {
        Transaction a = spend("1000", "2026-11-01");
        var s = f.statementService.create(ME, card.id, new CreateRequest(List.of(a.id), "2026-12-15", "11 月"));
        pay("400", s.id());
        var backup = f.backupService.export(f.me);
        assertEquals(1, backup.cardStatements().size());

        Fixture g = new Fixture();
        g.categoryService.ensureDefaults(ME);
        g.backupService.restore(g.me, backup);
        Account restoredCard = g.accounts.stream().filter(x -> "credit_card".equals(x.kind)).findFirst().orElseThrow();
        var v = g.statementService.list(ME, restoredCard.id).getFirst();
        eq("1000", v.amount());
        eq("400", v.paid());
        assertEquals("11 月", v.note());
        assertEquals(1, g.statementService.detail(ME, restoredCard.id, v.id()).items().size());
        assertTrue(g.statementService.unbilled(ME, restoredCard.id).items().isEmpty());
    }
}
