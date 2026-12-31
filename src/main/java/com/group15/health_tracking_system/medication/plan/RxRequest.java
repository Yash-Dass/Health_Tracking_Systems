package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** Only a pending request has a non-null pendingFor equal to its order ID. */
@Entity
@Table(name = "rx_requests")
public class RxRequest extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    @ManyToOne(optional = false) @JoinColumn(name = "recipient_id") User recipient;
    int baseRevision;
    @Column(length = 16) String intent;
    @Column(length = 16) String state;
    @Column(length = 700) String reason;
    Instant submitted;
    Instant reviewBy;
    Instant effectiveAt;
    @Embedded Timing proposal;
    @Column(unique = true) Long pendingFor;

    protected RxRequest() {}
    public RxOrder getCourse() { return course; }
    public User getRecipient() { return recipient; }
    public int getBaseRevision() { return baseRevision; }
    public String getIntent() { return intent; }
    public String getState() { return state; }
    public String getReason() { return reason; }
    public Instant getSubmitted() { return submitted; }
    public Instant getReviewBy() { return reviewBy; }
    public Instant getEffectiveAt() { return effectiveAt; }
    public Timing getProposal() { return proposal; }
    public Long getPendingFor() { return pendingFor; }
}
