package com.sentinelledger.repository;

import com.sentinelledger.model.Transaction;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Transaction t WHERE t.id = :id")
    Optional<Transaction> findByIdWithLock(@Param("id") UUID id);

    List<Transaction> findBySourceAccountIdOrderByInitiatedAtDesc(UUID sourceAccountId);

    @Query("SELECT COUNT(t) FROM Transaction t WHERE t.sourceAccountId = :sourceAccountId AND t.initiatedAt >= :since")
    long countBySourceAccountIdSince(
        @Param("sourceAccountId") UUID sourceAccountId,
        @Param("since") OffsetDateTime since
    );

    @Query("SELECT t FROM Transaction t WHERE t.sourceAccountId = :accountId OR t.targetAccountId = :accountId ORDER BY t.initiatedAt DESC")
    List<Transaction> findByAccountId(@Param("accountId") UUID accountId);
}
