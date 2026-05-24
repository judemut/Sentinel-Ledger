package com.sentinelledger.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sentinelledger.dto.FraudScoreResponse;
import com.sentinelledger.dto.TransactionRequest;
import com.sentinelledger.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
public class FraudScoringClient {

    private static final Logger log = LoggerFactory.getLogger(FraudScoringClient.class);

    private static final Duration RECENT_WINDOW = Duration.ofMinutes(10);

    private final WebClient webClient;
    private final Duration timeout;
    private final TransactionRepository transactionRepository;

    @Autowired
    public FraudScoringClient(
        WebClient.Builder webClientBuilder,
        @Value("${fraud-scoring.base-url}") String baseUrl,
        @Value("${fraud-scoring.timeout-seconds}") long timeoutSeconds,
        TransactionRepository transactionRepository
    ) {
        this.webClient = webClientBuilder.baseUrl(baseUrl).build();
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        this.transactionRepository = transactionRepository;
    }

    FraudScoringClient(WebClient webClient, Duration timeout, TransactionRepository transactionRepository) {
        this.webClient = webClient;
        this.timeout = timeout;
        this.transactionRepository = transactionRepository;
    }

    @Nullable
    public FraudScoreResponse score(TransactionRequest request) {
        OffsetDateTime windowStart = OffsetDateTime.now(ZoneOffset.UTC).minus(RECENT_WINDOW);
        long recentCount = transactionRepository.countBySourceAccountIdSince(
            request.sourceAccountId(), windowStart
        );

        ScoringRequestBody body = new ScoringRequestBody(
            UUID.randomUUID(),
            request.sourceAccountId(),
            request.targetAccountId(),
            request.amount(),
            request.currency(),
            OffsetDateTime.now(ZoneOffset.UTC),
            (int) recentCount
        );

        try {
            return webClient
                .post()
                .uri("/score")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(FraudScoreResponse.class)
                .timeout(timeout)
                .block();
        } catch (Exception ex) {
            log.warn("Fraud scoring unavailable for source account {}: {}",
                request.sourceAccountId(), ex.getClass().getSimpleName());
            return null;
        }
    }

    private record ScoringRequestBody(
        @JsonProperty("transaction_id") UUID transactionId,
        @JsonProperty("source_account_id") UUID sourceAccountId,
        @JsonProperty("target_account_id") UUID targetAccountId,
        @JsonProperty("amount") BigDecimal amount,
        @JsonProperty("currency") String currency,
        @JsonProperty("initiated_at") OffsetDateTime initiatedAt,
        @JsonProperty("recent_transaction_count") int recentTransactionCount
    ) {}
}