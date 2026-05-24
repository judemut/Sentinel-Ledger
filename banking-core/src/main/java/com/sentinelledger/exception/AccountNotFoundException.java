package com.sentinelledger.exception;

public class AccountNotFoundException extends RuntimeException {

    public AccountNotFoundException() {
        super("The specified account does not exist.");
    }
}
