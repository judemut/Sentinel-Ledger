package com.sentinelledger.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Entity
@Table(name = "transaction_audit")
public class TransactionAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Column(nullable = false, length = 50)
    private String event;

    @Column
    private String detail;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private OffsetDateTime recordedAt;

    protected TransactionAudit() {}

    public TransactionAudit(UUID transactionId, String event, String detail) {
        this.transactionId = transactionId;
        this.event = event;
        this.detail = detail;
    }

    @PrePersist
    protected void prePersist() {
        recordedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() {
        return id;
    }

    public UUID getTransactionId() {
        return transactionId;
    }

    public String getEvent() {
        return event;
    }

    public String getDetail() {
        return detail;
    }

    public OffsetDateTime getRecordedAt() {
        return recordedAt;
    }
}
