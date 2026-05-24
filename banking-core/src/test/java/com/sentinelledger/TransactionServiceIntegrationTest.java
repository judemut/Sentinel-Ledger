package com.sentinelledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.sentinelledger.dto.FraudScoreResponse;
import com.sentinelledger.dto.TransactionRequest;
import com.sentinelledger.dto.TransactionResponse;
import com.sentinelledger.exception.InsufficientFundsException;
import com.sentinelledger.exception.TransactionQuarantinedException;
import com.sentinelledger.model.Account;
import com.sentinelledger.model.Transaction;
import com.sentinelledger.model.TransactionAudit;
import com.sentinelledger.model.TransactionStatus;
import com.sentinelledger.repository.AccountRepository;
import com.sentinelledger.repository.TransactionAuditRepository;
import com.sentinelledger.repository.TransactionRepository;
import com.sentinelledger.service.FraudScoringClient;
import com.sentinelledger.service.TransactionService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class TransactionServiceIntegrationTest {

    @Container
    @SuppressWarnings("resource")
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("sentinel_ledger_test")
        .withUsername("sentinel")
        .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("DATABASE_URL", postgres::getJdbcUrl);
        registry.add("DATABASE_USER", postgres::getUsername);
        registry.add("DATABASE_PASSWORD", postgres::getPassword);
        registry.add("API_USERNAME", () -> "test");
        registry.add("API_PASSWORD", () -> "test");
    }

    @Autowired
    private TransactionService transactionService;

    @MockBean
    private FraudScoringClient fraudScoringClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private TransactionAuditRepository auditRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final UUID ALICE_ID = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID BOB_ID = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @BeforeEach
    void setUp() {
        auditRepository.deleteAll();
        transactionRepository.deleteAll();
        accountRepository.deleteAll();
        jdbcTemplate.update(
            "INSERT INTO accounts (id, owner_name, balance, currency, created_at, updated_at)"
                + " VALUES (?, 'Alice Test', 10000.0000, 'GBP', now(), now())",
            ALICE_ID
        );
        jdbcTemplate.update(
            "INSERT INTO accounts (id, owner_name, balance, currency, created_at, updated_at)"
                + " VALUES (?, 'Bob Test', 5000.0000, 'GBP', now(), now())",
            BOB_ID
        );
        Mockito.reset(fraudScoringClient);
    }

    @Test
    void processTransaction_approvesValidTransaction_updatesBalancesAndWritesAuditRecord() {
        when(fraudScoringClient.score(any())).thenReturn(
            new FraudScoreResponse(UUID.randomUUID(), new BigDecimal("0.15"), "Low risk transfer.")
        );

        TransactionRequest request = new TransactionRequest(
            ALICE_ID, BOB_ID, new BigDecimal("1000.00"), "GBP"
        );
        TransactionResponse response = transactionService.processTransaction(request);

        assertThat(response.status()).isEqualTo(TransactionStatus.APPROVED);
        assertThat(response.fraudScore()).isEqualByComparingTo("0.15");
        assertThat(response.settledAt()).isNotNull();

        Account alice = accountRepository.findById(ALICE_ID).orElseThrow();
        Account bob = accountRepository.findById(BOB_ID).orElseThrow();
        assertThat(alice.getBalance()).isEqualByComparingTo("9000.00");
        assertThat(bob.getBalance()).isEqualByComparingTo("6000.00");

        List<TransactionAudit> audits = auditRepository.findAll();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getEvent()).isEqualTo("APPROVED");
    }

    @Test
    void processTransaction_highFraudScore_quarantinesTransactionAndLeavesSourceBalanceUnchanged() {
        when(fraudScoringClient.score(any())).thenReturn(
            new FraudScoreResponse(
                UUID.randomUUID(),
                new BigDecimal("0.90"),
                "Unusually large transfer detected."
            )
        );

        TransactionRequest request = new TransactionRequest(
            ALICE_ID, BOB_ID, new BigDecimal("9000.00"), "GBP"
        );

        assertThatThrownBy(() -> transactionService.processTransaction(request))
            .isInstanceOf(TransactionQuarantinedException.class);

        Account alice = accountRepository.findById(ALICE_ID).orElseThrow();
        assertThat(alice.getBalance()).isEqualByComparingTo("10000.00");

        List<Transaction> transactions = transactionRepository.findAll();
        assertThat(transactions).hasSize(1);
        assertThat(transactions.get(0).getStatus()).isEqualTo(TransactionStatus.QUARANTINED);
        assertThat(transactions.get(0).getFraudScore()).isEqualByComparingTo("0.90");

        List<TransactionAudit> audits = auditRepository.findAll();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getEvent()).isEqualTo("QUARANTINED");
        assertThat(audits.get(0).getDetail()).isEqualTo("Unusually large transfer detected.");
    }

    @Test
    void processTransaction_fraudServiceUnavailable_approvesTransactionWithNullFraudScore() {
        // Simulate scoring service being down — client returns null
        when(fraudScoringClient.score(any())).thenReturn(null);

        TransactionRequest request = new TransactionRequest(
            ALICE_ID, BOB_ID, new BigDecimal("500.00"), "GBP"
        );
        TransactionResponse response = transactionService.processTransaction(request);

        assertThat(response.status()).isEqualTo(TransactionStatus.APPROVED);
        assertThat(response.fraudScore()).isNull();
        assertThat(response.fraudReason()).isNull();
        assertThat(response.settledAt()).isNotNull();

        Account alice = accountRepository.findById(ALICE_ID).orElseThrow();
        assertThat(alice.getBalance()).isEqualByComparingTo("9500.00");

        List<TransactionAudit> audits = auditRepository.findAll();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getEvent()).isEqualTo("APPROVED");
    }

    @Test
    void processTransaction_concurrentDebitsFromSameAccount_exactlyOneApprovedAndOneRejected()
        throws InterruptedException {
        jdbcTemplate.update("UPDATE accounts SET balance = 5000.0000 WHERE id = ?", ALICE_ID);

        // Both threads see a passing score so that fraud scoring is not the deciding factor
        when(fraudScoringClient.score(any())).thenReturn(
            new FraudScoreResponse(UUID.randomUUID(), new BigDecimal("0.10"), "Low risk transfer.")
        );

        TransactionRequest request = new TransactionRequest(
            ALICE_ID, BOB_ID, new BigDecimal("4000.00"), "GBP"
        );

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger insufficientFundsCount = new AtomicInteger(0);
        AtomicReference<Throwable> unexpectedException = new AtomicReference<>();

        Runnable task = () -> {
            try {
                startLatch.await();
                transactionService.processTransaction(request);
                successCount.incrementAndGet();
            } catch (InsufficientFundsException e) {
                insufficientFundsCount.incrementAndGet();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                unexpectedException.compareAndSet(null, t);
            } finally {
                doneLatch.countDown();
            }
        };

        Thread t1 = new Thread(task);
        Thread t2 = new Thread(task);
        t1.start();
        t2.start();
        startLatch.countDown();

        assertTrue(doneLatch.await(15, TimeUnit.SECONDS), "Threads did not complete within timeout");
        assertThat(unexpectedException.get())
            .as("Unexpected exception in concurrent thread")
            .isNull();

        assertThat(successCount.get()).isEqualTo(1);
        assertThat(insufficientFundsCount.get()).isEqualTo(1);

        Account alice = accountRepository.findById(ALICE_ID).orElseThrow();
        assertThat(alice.getBalance()).isEqualByComparingTo("1000.00");

        List<Transaction> transactions = transactionRepository.findAll();
        assertThat(transactions).hasSize(1);
        assertThat(transactions.get(0).getStatus()).isEqualTo(TransactionStatus.APPROVED);
    }

    @Test
    void processTransaction_insufficientFunds_throwsExceptionAndWritesNoStateChanges() {
        // Fraud scoring is never reached when balance check fails — no stub needed
        TransactionRequest request = new TransactionRequest(
            ALICE_ID, BOB_ID, new BigDecimal("15000.00"), "GBP"
        );

        assertThatThrownBy(() -> transactionService.processTransaction(request))
            .isInstanceOf(InsufficientFundsException.class);

        assertThat(transactionRepository.findAll()).isEmpty();
        assertThat(auditRepository.findAll()).isEmpty();

        Account alice = accountRepository.findById(ALICE_ID).orElseThrow();
        assertThat(alice.getBalance()).isEqualByComparingTo("10000.00");
    }
}
