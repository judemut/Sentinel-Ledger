package com.sentinelledger.dto;

import java.time.Instant;
import java.util.UUID;

public record ErrorResponse(
    Instant timestamp,
    int status,
    String error,
    String message,
    UUID transactionId
) {}
