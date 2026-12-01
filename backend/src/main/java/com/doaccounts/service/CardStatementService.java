package com.doaccounts.service;

import com.doaccounts.model.Account;
import com.doaccounts.model.CardStatement;
import com.doaccounts.model.Transaction;
import com.doaccounts.model.Transaction.Entry;
import com.doaccounts.repository.CardStatementRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 信用卡手動結帳（SA FR-2.9～2.11、SD 4.12）。
 * 不依結帳日自動切期間：使用者按「結帳」時，從「還沒進過帳單」的項目中勾選，合計後固定成一張帳單。
 * 項目包含期初欠款（第一次）、消費與退款、沒指定帳單的繳款（前期已繳），和銀行「上期應繳 − 已繳 + 本期消費」一致。
 * 繳卡費是轉帳（不計入收支），以 transactions.statement_id 連到帳單，繳款狀態由這些轉帳即時算出。
 */
@Service
public class CardStatementService {

    public static final String UNPAID = "unpaid";
    public static final String PARTIAL = "partial";
    public static final String PAID = "paid";
    /** 結帳時代表「期初欠款」的項目 id */
    public static final String OPENING = "opening";
    public static final String TYPE_OPENING = "opening";
    public static final String TYPE_SPENDING = "spending";
    public static final String TYPE_PAYMENT = "payment";

    private final CardStatementRepository repo;
    private final LedgerQueries ledger;
    private final AccountService accounts;

    public CardStatementService(CardStatementRepository repo, LedgerQueries ledger, AccountService accounts) {
        this.repo = repo;
        this.ledger = ledger;
        this.accounts = accounts;
    }

    /**
     * 帳單中的一個項目；amount 為對信用卡的影響（欠款、消費為負，退款、繳款為正）。
     * type：opening（期初欠款，transaction 為 null）／spending（消費與退款）／payment（沒指定帳單的繳款，當作前期已繳）
     */
    public record Item(String id, String type, Transaction transaction, BigDecimal amount) {
        static Item of(Transaction t, BigDecimal amount, String type) {
            return new Item(t.id, type, t, amount);
        }
    }

    /** 還沒結帳的交易與合計應繳（正數為欠款） */
    public record Unbilled(List<Item> items, BigDecimal total) {}

    public record StatementView(String id, String accountId, String accountName, String currency, String closedOn, String dueDate,
                                BigDecimal amount, BigDecimal paid, BigDecimal remaining, String status,
                                String periodFrom, String periodTo, int count, String note) {}

    public record StatementDetail(StatementView statement, List<Item> items, List<Transaction> payments) {}

    public record CreateRequest(List<String> transactionIds, String dueDate, String note) {}

    // ---------- 讀取 ----------

    public List<StatementView> list(String userId, String accountId) {
        Account card = card(userId, accountId);
        List<CardStatement> list = repo.findByUserIdAndAccountIdOrderByClosedOnDesc(userId, card.id);
        Map<String, BigDecimal> paid = paidBy(userId, list);
        return list.stream().map(s -> view(s, card, paid)).toList();
    }

    public StatementDetail detail(String userId, String accountId, String id) {
        Account card = card(userId, accountId);
        CardStatement s = own(userId, card.id, id);
        List<Transaction> payments = ledger.payments(userId, List.of(s.id));
        Map<String, Transaction> byId = new HashMap<>();
        ledger.findByIds(userId, s.transactionIds).forEach(t -> byId.put(t.id, t));
        // 已刪除的交易不列出（帳單金額仍以結帳當下為準）
        List<Item> items = new ArrayList<>();
        if (s.openingAmount != null) items.add(new Item(OPENING, TYPE_OPENING, null, s.openingAmount));
        s.transactionIds.stream().map(byId::get).filter(t -> t != null).forEach(t -> items.add(Item.of(t, cardEffect(t, card.id), typeOf(t, card.id))));
        return new StatementDetail(view(s, card, paidBy(s, payments)), items, payments);
    }

    /**
     * 還沒進過任何帳單的項目，舊到新：期初欠款（還沒有帳單包含時）、消費與退款、沒指定帳單的繳款（前期已繳）。
     * 已指定帳單的繳款不列出（它們是在繳那張帳單）。
     */
    public Unbilled unbilled(String userId, String accountId) {
        Account card = card(userId, accountId);
        List<CardStatement> existing = repo.findByUserIdAndAccountIdOrderByClosedOnDesc(userId, card.id);
        Set<String> billed = new HashSet<>();
        for (CardStatement s : existing) billed.addAll(s.transactionIds);
        List<Item> items = new ArrayList<>();
        for (Transaction t : ledger.byAccount(userId, card.id)) {
            if (billed.contains(t.id) || t.statementId != null) continue;
            BigDecimal amt = cardEffect(t, card.id);
            if (amt == null || amt.signum() == 0) continue;
            items.add(Item.of(t, amt, typeOf(t, card.id)));
        }
        items.sort(Comparator.comparing((Item i) -> i.transaction().date).thenComparing(Item::id));
        boolean openingBilled = existing.stream().anyMatch(s -> s.openingAmount != null);
        if (!openingBilled && card.openingBalance != null && card.openingBalance.signum() != 0) {
            items.addFirst(new Item(OPENING, TYPE_OPENING, null, card.openingBalance));
        }
        return new Unbilled(items, owed(items));
    }

    /** 總覽用：一張信用卡最近一張未繳清的帳單，以及所有未繳清帳單的剩餘合計（已出帳未繳） */
    public record OpenBill(String accountId, BigDecimal outstanding, StatementView latest) {}

    /** 每張信用卡最近一張還沒繳清的帳單與已出帳未繳合計（總覽用） */
    public List<OpenBill> open(String userId) {
        List<CardStatement> all = repo.findByUserId(userId);
        Map<String, BigDecimal> paid = paidBy(userId, all);
        Map<String, Account> cards = new HashMap<>();
        for (Account a : accounts.list(userId, false)) if ("credit_card".equals(a.kind)) cards.put(a.id, a);
        Map<String, StatementView> latest = new HashMap<>();
        Map<String, BigDecimal> outstanding = new HashMap<>();
        for (CardStatement s : all) {
            Account card = cards.get(s.accountId);
            if (card == null) continue;
            StatementView v = view(s, card, paid);
            if (PAID.equals(v.status())) continue;
            outstanding.merge(card.id, v.remaining(), BigDecimal::add);
            StatementView cur = latest.get(card.id);
            if (cur == null || v.closedOn().compareTo(cur.closedOn()) > 0) latest.put(card.id, v);
        }
        return latest.values().stream()
                .sorted(Comparator.comparing(StatementView::dueDate, Comparator.nullsLast(String::compareTo)))
                .map(v -> new OpenBill(v.accountId(), outstanding.get(v.accountId()), v)).toList();
    }

    // ---------- 寫入 ----------

    public StatementView create(String userId, String accountId, CreateRequest req) {
        Account card = card(userId, accountId);
        Set<String> ids = new LinkedHashSet<>(req == null || req.transactionIds() == null ? List.of() : req.transactionIds());
        if (ids.isEmpty()) throw unprocessable("請至少勾選一筆交易");
        Map<String, Item> available = new HashMap<>();
        for (Item i : unbilled(userId, card.id).items()) available.put(i.id(), i);
        List<Item> picked = new ArrayList<>();
        for (String id : ids) {
            Item i = available.get(id);
            if (i == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "有交易已經在其他帳單裡或已被刪除，請重新整理後再結帳");
            picked.add(i);
        }
        String due = req.dueDate() == null || req.dueDate().isBlank() ? null : Dates.check(req.dueDate(), "繳款期限");
        String note = req.note() == null ? "" : req.note().trim();
        if (note.length() > 200) throw bad("備註最多 200 字");

        CardStatement s = new CardStatement();
        s.userId = userId;
        s.accountId = card.id;
        s.closedOn = Dates.today().toString();
        s.dueDate = due;
        s.amount = owed(picked);
        s.openingAmount = picked.stream().filter(i -> TYPE_OPENING.equals(i.type())).map(Item::amount).findFirst().orElse(null);
        s.transactionIds = new ArrayList<>(picked.stream().filter(i -> i.transaction() != null).map(Item::id).toList());
        String openingDate = s.openingAmount == null ? null : card.openingDate;
        s.periodFrom = java.util.stream.Stream.concat(picked.stream().filter(i -> i.transaction() != null).map(i -> i.transaction().date),
                java.util.stream.Stream.ofNullable(openingDate)).min(String::compareTo).orElse(null);
        s.periodTo = java.util.stream.Stream.concat(picked.stream().filter(i -> i.transaction() != null).map(i -> i.transaction().date),
                java.util.stream.Stream.ofNullable(openingDate)).max(String::compareTo).orElse(null);
        s.note = note;
        s = repo.save(s);
        return view(s, card, Map.of());
    }

    /** 還沒有繳費紀錄的帳單才能刪除；刪除後裡面的交易回到未結帳 */
    public void delete(String userId, String accountId, String id) {
        Account card = card(userId, accountId);
        CardStatement s = own(userId, card.id, id);
        if (!ledger.payments(userId, List.of(s.id)).isEmpty()) {
            throw unprocessable("這張帳單已有繳費紀錄，不能刪除；請先刪除繳費的轉帳，或在轉帳中取消對應這張帳單");
        }
        repo.delete(s);
    }

    /**
     * 轉帳要繳的帳單：必須是自己的，而且是轉入的那張信用卡（TransactionService 呼叫）。
     * 已經在某張帳單裡算成「前期已繳」的轉帳不能再指定帳單，否則會重複扣。
     */
    public CardStatement forPayment(String userId, String statementId, String toAccountId, String transactionId) {
        CardStatement s = repo.findById(statementId).filter(x -> userId.equals(x.userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到此帳單"));
        if (!s.accountId.equals(toAccountId)) throw unprocessable("繳費的帳單必須屬於轉入的信用卡");
        if (transactionId != null && repo.findByUserIdAndAccountIdOrderByClosedOnDesc(userId, toAccountId).stream()
                .anyMatch(x -> x.transactionIds.contains(transactionId))) {
            throw unprocessable("這筆轉帳已在帳單中算成前期已繳，不能再指定帳單");
        }
        return s;
    }

    // ---------- 計算 ----------

    /** 交易對信用卡的影響（這張卡所有分錄的合計）；與這張卡無關時回 null */
    static BigDecimal cardEffect(Transaction t, String cardId) {
        BigDecimal sum = null;
        for (Entry e : t.entries) {
            if (!cardId.equals(e.accountId)) continue;
            sum = sum == null ? e.amount : sum.add(e.amount);
        }
        return sum;
    }

    /** 只有轉入（繳卡費）的是繳款，其他是消費與退款 */
    static String typeOf(Transaction t, String cardId) {
        boolean onlyIn = t.entries.stream().filter(e -> cardId.equals(e.accountId)).allMatch(e -> Transaction.ROLE_TRANSFER_IN.equals(e.role));
        return onlyIn ? TYPE_PAYMENT : TYPE_SPENDING;
    }

    /** 應繳 = −(項目合計)：欠款與消費是負的，所以應繳為正 */
    private static BigDecimal owed(List<Item> items) {
        return items.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
    }

    private Map<String, BigDecimal> paidBy(String userId, List<CardStatement> list) {
        if (list.isEmpty()) return Map.of();
        return paidBy(list, ledger.payments(userId, list.stream().map(s -> s.id).toList()));
    }

    private static Map<String, BigDecimal> paidBy(CardStatement s, List<Transaction> payments) {
        return paidBy(List.of(s), payments);
    }

    /** 繳費 = 連到帳單的轉帳轉入這張卡的金額（帳戶幣別） */
    private static Map<String, BigDecimal> paidBy(List<CardStatement> list, List<Transaction> payments) {
        Map<String, String> cardOf = new HashMap<>();
        list.forEach(s -> cardOf.put(s.id, s.accountId));
        Map<String, BigDecimal> out = new HashMap<>();
        for (Transaction t : payments) {
            String card = cardOf.get(t.statementId);
            if (card == null) continue;
            for (Entry e : t.entries) {
                if (card.equals(e.accountId) && Transaction.ROLE_TRANSFER_IN.equals(e.role)) out.merge(t.statementId, e.amount, BigDecimal::add);
            }
        }
        return out;
    }

    private static StatementView view(CardStatement s, Account card, Map<String, BigDecimal> paidMap) {
        BigDecimal paid = paidMap.getOrDefault(s.id, BigDecimal.ZERO);
        BigDecimal remaining = s.amount.subtract(paid);
        if (remaining.signum() < 0) remaining = BigDecimal.ZERO;
        String status = remaining.signum() == 0 ? PAID : paid.signum() == 0 ? UNPAID : PARTIAL;
        return new StatementView(s.id, s.accountId, card.name, card.currency, s.closedOn, s.dueDate, s.amount, paid, remaining, status,
                s.periodFrom, s.periodTo, s.transactionIds.size(), s.note);
    }

    private Account card(String userId, String accountId) {
        Account a = accounts.get(userId, accountId);
        if (!"credit_card".equals(a.kind)) throw unprocessable("只有信用卡帳戶可以結帳");
        return a;
    }

    private CardStatement own(String userId, String accountId, String id) {
        return repo.findById(id == null ? "" : id).filter(s -> userId.equals(s.userId) && accountId.equals(s.accountId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到此帳單"));
    }

    private static ResponseStatusException unprocessable(String m) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, m);
    }

    private static ResponseStatusException bad(String m) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, m);
    }
}
