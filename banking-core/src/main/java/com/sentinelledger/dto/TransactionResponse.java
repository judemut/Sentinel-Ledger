package com.sentinelledger.dto;

import com.sentinelledger.model.Transaction;
import com.sentinelledger.model.TransactionStatus;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record TransactionResponse(
    UUID transactionId,
    TransactionStatus status,
    BigDecimal amount,
    String currency,
    BigDecimal fraudScore,
    String fraudReason,
    OffsetDateTime initiatedAt,
    OffsetDateTime settledAt
) {

    public static TransactionResponse from(Transaction transaction) {
        return new TransactionResponse(
            transaction.getId(),
            transaction.getStatus(),
            transaction.getAmount(),
            transaction.getCurrency(),
            transaction.getFraudScore(),
            transaction.getFraudReason(),
            transaction.getInitiatedAt(),
            transaction.getSettledAt()
        );
    }
}
