package com.sentinelledger.exception;

import java.util.UUID;

public class TransactionQuarantinedException extends RuntimeException {

    private final UUID transactionId;

    public TransactionQuarantinedException(UUID transactionId, String reason) {
        super("Transaction flagged for manual review due to elevated fraud risk.");
        this.transactionId = transactionId;
    }

    public UUID getTransactionId() {
        return transactionId;
    }
}
