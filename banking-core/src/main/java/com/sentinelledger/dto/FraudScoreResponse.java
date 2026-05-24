package com.sentinelledger.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.UUID;

public record FraudScoreResponse(
    @JsonProperty("transaction_id") UUID transactionId,
    @JsonProperty("risk_score") BigDecimal riskScore,
    String reason
) {}
