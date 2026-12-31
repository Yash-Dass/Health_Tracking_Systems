package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** The latest sequence for a slot is current. Previous corrections are retained. */
@Entity
@Table(name = "rx_doses", uniqueConstraints = @UniqueConstraint(columnNames = {"course_id", "due_at", "sequence_no"}))
public class RxDose extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    int revision;
    @Column(nullable = false, name = "due_at") Instant dueAt;
    @Column(length = 40) String localDue;
    @Column(nullable = false, name = "sequence_no") int sequence;
    Long replacesId;
    @Column(nullable = false, length = 12) String outcome;
    Instant actualAt;
    Instant recorded;
    @ManyToOne(optional = false) @JoinColumn(name = "reporter_id") User reporter;
    @Column(length = 700) String reason;

    protected RxDose() {}
    public RxOrder getCourse() { return course; }
    public int getRevision() { return revision; }
    public Instant getDueAt() { return dueAt; }
    public String getLocalDue() { return localDue; }
    public int getSequence() { return sequence; }
    public Long getReplacesId() { return replacesId; }
    public String getOutcome() { return outcome; }
    public Instant getActualAt() { return actualAt; }
    public Instant getRecorded() { return recorded; }
    public User getReporter() { return reporter; }
    public String getReason() { return reason; }
}
