package com.sentinelledger.service;

import com.sentinelledger.dto.FraudScoreResponse;
import com.sentinelledger.dto.TransactionRequest;
import com.sentinelledger.dto.TransactionResponse;
import com.sentinelledger.exception.AccountNotFoundException;
import com.sentinelledger.exception.InsufficientFundsException;
import com.sentinelledger.exception.TransactionNotFoundException;
import com.sentinelledger.exception.TransactionQuarantinedException;
import com.sentinelledger.model.Account;
import com.sentinelledger.model.Transaction;
import com.sentinelledger.model.TransactionAudit;
import com.sentinelledger.model.TransactionStatus;
import com.sentinelledger.repository.AccountRepository;
import com.sentinelledger.repository.TransactionAuditRepository;
import com.sentinelledger.repository.TransactionRepository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionService.class);

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionAuditRepository auditRepository;
    private final FraudScoringClient fraudScoringClient;
    private final BigDecimal fraudThreshold;

    public TransactionService(
        AccountRepository accountRepository,
        TransactionRepository transactionRepository,
        TransactionAuditRepository auditRepository,
        FraudScoringClient fraudScoringClient,
        @Value("${fraud-scoring.threshold}") BigDecimal fraudThreshold
    ) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.auditRepository = auditRepository;
        this.fraudScoringClient = fraudScoringClient;
        this.fraudThreshold = fraudThreshold;
    }

    @Transactional(
        isolation = Isolation.SERIALIZABLE,
        noRollbackFor = TransactionQuarantinedException.class
    )
    public TransactionResponse processTransaction(TransactionRequest request) {
        Account source = accountRepository.findByIdWithLock(request.sourceAccountId())
            .orElseThrow(AccountNotFoundException::new);

        if (source.getBalance().compareTo(request.amount()) < 0) {
            throw new InsufficientFundsException();
        }

        FraudScoreResponse fraudScore = fraudScoringClient.score(request);

        if (fraudScore == null) {
            log.warn("Fraud scoring unavailable for source account {}; proceeding with approval",
                request.sourceAccountId());
        }

        if (fraudScore != null && fraudScore.riskScore().compareTo(fraudThreshold) > 0) {
            Transaction quarantined = buildTransaction(request, TransactionStatus.QUARANTINED, fraudScore);
            transactionRepository.save(quarantined);
            auditRepository.save(new TransactionAudit(quarantined.getId(), "QUARANTINED", fraudScore.reason()));
            throw new TransactionQuarantinedException(quarantined.getId(), fraudScore.reason());
        }

        source.debit(request.amount());

        Account target = accountRepository.findById(request.targetAccountId())
            .orElseThrow(AccountNotFoundException::new);
        target.credit(request.amount());

        Transaction approved = buildTransaction(request, TransactionStatus.APPROVED, fraudScore);
        transactionRepository.save(approved);
        auditRepository.save(new TransactionAudit(approved.getId(), "APPROVED", null));

        return TransactionResponse.from(approved);
    }

    @Transactional(readOnly = true)
    public TransactionResponse getTransaction(UUID id) {
        Transaction tx = transactionRepository.findById(id)
            .orElseThrow(() -> new TransactionNotFoundException(id));
        return TransactionResponse.from(tx);
    }

    @Transactional(readOnly = true)
    public List<TransactionResponse> getAccountTransactions(UUID accountId) {
        if (!accountRepository.existsById(accountId)) {
            throw new AccountNotFoundException();
        }
        return transactionRepository.findByAccountId(accountId).stream()
            .map(TransactionResponse::from)
            .toList();
    }

    private Transaction buildTransaction(
        TransactionRequest request,
        TransactionStatus status,
        FraudScoreResponse fraudScore
    ) {
        return new Transaction(
            request.sourceAccountId(),
            request.targetAccountId(),
            request.amount(),
            request.currency(),
            status,
            fraudScore != null ? fraudScore.riskScore() : null,
            fraudScore != null ? fraudScore.reason() : null,
            status == TransactionStatus.APPROVED ? OffsetDateTime.now(ZoneOffset.UTC) : null
        );
    }
}
