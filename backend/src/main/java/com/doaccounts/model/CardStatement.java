package com.doaccounts.model;

import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 信用卡帳單（SD 2.12）：使用者按「結帳」時，把勾選的未結帳交易固定成一張帳單。
 * 金額在結帳當下固定，之後改動或刪除其中的交易不會改變帳單金額。繳費是轉帳，以 transactions.statement_id 連到帳單。
 * 帳單可包含期初欠款（opening_amount）與「沒指定帳單的繳款」（當作前期已繳，列在 transaction_ids）。
 */
@Document("card_statements")
public class CardStatement {

    @Id
    public String id;
    @Field("user_id")
    public String userId;
    @Field("account_id")
    public String accountId;
    /** 結帳日（按下結帳的那天，台北時間） */
    @Field("closed_on")
    public String closedOn;
    /** 繳款期限，可空白 */
    @Field("due_date")
    public String dueDate;
    /** 應繳金額（帳戶幣別）：正數為欠款；退款大於消費時為負數 */
    @Field(targetType = FieldType.DECIMAL128)
    public BigDecimal amount;
    /** 帳單包含的期初欠款（帳戶初始餘額，負數為欠款），結帳當下固定；沒有包含時為 null。每張卡只會有一張帳單包含 */
    @Field(value = "opening_amount", targetType = FieldType.DECIMAL128)
    public BigDecimal openingAmount;
    @Field("transaction_ids")
    public List<String> transactionIds = new ArrayList<>();
    /** 帳單內交易的最早、最晚日期 */
    @Field("period_from")
    public String periodFrom;
    @Field("period_to")
    public String periodTo;
    public String note = "";
    @CreatedDate
    @Field("created_at")
    public Instant createdAt;
}
