package com.doaccounts.repository;

import com.doaccounts.model.CardStatement;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface CardStatementRepository extends MongoRepository<CardStatement, String> {
    List<CardStatement> findByUserIdAndAccountIdOrderByClosedOnDesc(String userId, String accountId);

    List<CardStatement> findByUserId(String userId);
}
