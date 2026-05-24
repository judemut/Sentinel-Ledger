package com.sentinelledger.exception;

public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException() {
        super("The source account does not have sufficient funds for this transaction.");
    }
}
