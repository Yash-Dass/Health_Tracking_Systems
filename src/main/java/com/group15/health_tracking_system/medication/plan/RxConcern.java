package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** Patient facts, including reports without a slot. Review never rewrites the fact. */
@Entity
@Table(name = "rx_events", indexes = @Index(columnList = "course_id"))
public class RxConcern extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    @Column(length = 24) String kind;
    @Column(length = 700) String detail;
    Instant occurred;
    Instant recorded;
    Instant reviewBy;
    @ManyToOne(optional = true) @JoinColumn(name = "reviewedBy_id") User reviewedBy;
    Instant reviewedAt;
    Long decisionId;

    protected RxConcern() {}
    public RxOrder getCourse() { return course; }
    public String getLabel() {
        return switch (kind) {
            case "STOPPED" -> "Patient reported stopping";
            case "SYMPTOMS" -> "Symptoms";
            case "PRIOR" -> "Prior or unscheduled dose";
            case "MISSED" -> "Missed dose, time unknown";
            case "AS_NEEDED" -> "Condition-only dose taken";
            case "EXTRA" -> "Extra dose";
            default -> kind;
        };
    }
    public String getKind() { return kind; }
    public String getDetail() { return detail; }
    public Instant getOccurred() { return occurred; }
    public Instant getRecorded() { return recorded; }
    public Instant getReviewBy() { return reviewBy; }
    public User getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public Long getDecisionId() { return decisionId; }
}
