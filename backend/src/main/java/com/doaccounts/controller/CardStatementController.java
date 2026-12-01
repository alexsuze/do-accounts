package com.doaccounts.controller;

import com.doaccounts.config.AuthFilter;
import com.doaccounts.model.User;
import com.doaccounts.service.CardStatementService;
import com.doaccounts.service.CardStatementService.CreateRequest;
import com.doaccounts.service.CardStatementService.StatementDetail;
import com.doaccounts.service.CardStatementService.StatementView;
import com.doaccounts.service.CardStatementService.Unbilled;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 信用卡帳單 API（SD 3.11），只限目前登入者自己的信用卡。 */
@RestController
public class CardStatementController {

    private final CardStatementService service;

    public CardStatementController(CardStatementService service) {
        this.service = service;
    }

    @GetMapping("/api/accounts/{accountId}/statements")
    public List<StatementView> list(@RequestAttribute(AuthFilter.USER) User user, @PathVariable String accountId) {
        return service.list(user.id, accountId);
    }

    @GetMapping("/api/accounts/{accountId}/statements/unbilled")
    public Unbilled unbilled(@RequestAttribute(AuthFilter.USER) User user, @PathVariable String accountId) {
        return service.unbilled(user.id, accountId);
    }

    @PostMapping("/api/accounts/{accountId}/statements")
    public StatementView create(@RequestAttribute(AuthFilter.USER) User user, @PathVariable String accountId, @RequestBody CreateRequest req) {
        return service.create(user.id, accountId, req);
    }

    @GetMapping("/api/accounts/{accountId}/statements/{id}")
    public StatementDetail detail(@RequestAttribute(AuthFilter.USER) User user, @PathVariable String accountId, @PathVariable String id) {
        return service.detail(user.id, accountId, id);
    }

    @DeleteMapping("/api/accounts/{accountId}/statements/{id}")
    public void delete(@RequestAttribute(AuthFilter.USER) User user, @PathVariable String accountId, @PathVariable String id) {
        service.delete(user.id, accountId, id);
    }

    /** 每張信用卡最近一張還沒繳清的帳單與已出帳未繳合計（總覽） */
    @GetMapping("/api/statements/open")
    public List<CardStatementService.OpenBill> open(@RequestAttribute(AuthFilter.USER) User user) {
        return service.open(user.id);
    }
}
