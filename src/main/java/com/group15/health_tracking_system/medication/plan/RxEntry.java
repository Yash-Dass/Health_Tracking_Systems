package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** Single ledger for command receipts, signed decisions and the in-app inbox. */
@Entity
@Table(name = "rx_entries", uniqueConstraints = @UniqueConstraint(columnNames = {"actor_id", "command_key"}), indexes = @Index(columnList = "course_id"))
public class RxEntry extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    @ManyToOne(optional = true) @JoinColumn(name = "actor_id") User actor;
    @Column(name = "command_key", length = 36, nullable = false) String commandKey;
    @Column(length = 64) String fingerprint;
    @Column(length = 40) String operation;
    int beforeRevision;
    int afterRevision;
    Instant recorded;
    Long requestId;
    @Column(length = 1000) String reason;
    @Column(length = 1000) String instructions;
    boolean patientUpdate;
    Instant seenAt;

    protected RxEntry() {}
    public RxOrder getCourse() { return course; }
    public User getActor() { return actor; }
    public String getCommandKey() { return commandKey; }
    public String getFingerprint() { return fingerprint; }
    public String getOperation() { return operation; }
    public int getBeforeRevision() { return beforeRevision; }
    public int getAfterRevision() { return afterRevision; }
    public Instant getRecorded() { return recorded; }
    public Long getRequestId() { return requestId; }
    public String getReason() { return reason; }
    public String getInstructions() { return instructions; }
    public boolean getPatientUpdate() { return patientUpdate; }
    public Instant getSeenAt() { return seenAt; }
}
