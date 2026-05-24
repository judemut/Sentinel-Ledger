package com.sentinelledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sentinelledger.dto.FraudScoreResponse;
import com.sentinelledger.dto.TransactionRequest;
import com.sentinelledger.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;

@ExtendWith(MockitoExtension.class)
class FraudScoringClientTest {

    @Mock private WebClient webClient;
    @Mock private TransactionRepository transactionRepository;
    @Mock private WebClient.RequestBodyUriSpec requestBodyUriSpec;
    @Mock private WebClient.RequestBodySpec requestBodySpec;
    @Mock private WebClient.ResponseSpec responseSpec;

    @SuppressWarnings("rawtypes")
    @Mock private WebClient.RequestHeadersSpec requestHeadersSpec;

    private FraudScoringClient client;

    @BeforeEach
    void setUp() {
        client = new FraudScoringClient(webClient, Duration.ofSeconds(3), transactionRepository);
    }

    @Test
    void returnsNullWhenScoringServiceTimesOut() {
        when(transactionRepository.countBySourceAccountIdSince(any(UUID.class), any(OffsetDateTime.class)))
            .thenReturn(0L);
        stubWebClientChain(Mono.error(new TimeoutException("Read timeout after 3000ms")));

        FraudScoreResponse result = client.score(buildRequest());

        assertThat(result).isNull();
        verify(webClient).post();
    }

    @Test
    void returnsNullWhenConnectionIsRefused() {
        when(transactionRepository.countBySourceAccountIdSince(any(UUID.class), any(OffsetDateTime.class)))
            .thenReturn(0L);
        stubWebClientChain(Mono.error(new WebClientRequestException(
            new java.net.ConnectException("Connection refused"),
            org.springframework.http.HttpMethod.POST,
            java.net.URI.create("http://fraud-scoring-engine:8001/score"),
            org.springframework.http.HttpHeaders.EMPTY
        )));

        FraudScoreResponse result = client.score(buildRequest());

        assertThat(result).isNull();
    }

    @Test
    void returnsResponseWhenScoringSucceeds() {
        UUID txId = UUID.randomUUID();
        FraudScoreResponse expected = new FraudScoreResponse(txId, new BigDecimal("0.12"), "Normal transaction pattern.");

        when(transactionRepository.countBySourceAccountIdSince(any(UUID.class), any(OffsetDateTime.class)))
            .thenReturn(1L);
        stubWebClientChain(Mono.just(expected));

        FraudScoreResponse result = client.score(buildRequest());

        assertThat(result).isNotNull();
        assertThat(result.riskScore()).isEqualByComparingTo("0.12");
        assertThat(result.reason()).isEqualTo("Normal transaction pattern.");
    }

    @Test
    void returnsNullOnHttpErrorResponse() {
        when(transactionRepository.countBySourceAccountIdSince(any(UUID.class), any(OffsetDateTime.class)))
            .thenReturn(0L);
        stubWebClientChain(Mono.error(
            org.springframework.web.reactive.function.client.WebClientResponseException.create(
                503, "Service Unavailable",
                org.springframework.http.HttpHeaders.EMPTY,
                new byte[0],
                java.nio.charset.StandardCharsets.UTF_8
            )
        ));

        FraudScoreResponse result = client.score(buildRequest());

        assertThat(result).isNull();
    }

    @SuppressWarnings("unchecked")
    private void stubWebClientChain(Mono<FraudScoreResponse> terminalMono) {
        when(webClient.post()).thenReturn(requestBodyUriSpec);
        when(requestBodyUriSpec.uri(anyString())).thenReturn(requestBodySpec);
        when(requestBodySpec.bodyValue(any())).thenReturn(requestHeadersSpec);
        when(requestHeadersSpec.retrieve()).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(FraudScoreResponse.class)).thenReturn(terminalMono);
    }

    private TransactionRequest buildRequest() {
        return new TransactionRequest(
            UUID.randomUUID(),
            UUID.randomUUID(),
            new BigDecimal("500.00"),
            "GBP"
        );
    }
}
