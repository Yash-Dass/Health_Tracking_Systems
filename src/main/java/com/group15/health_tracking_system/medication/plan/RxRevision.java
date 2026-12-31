package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** Append-only authorization. A higher version wins at and after its effective instant. */
@Entity
@Table(name = "rx_revisions", uniqueConstraints = @UniqueConstraint(columnNames = {"course_id", "revision_number"}))
public class RxRevision extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    @ManyToOne(optional = false) @JoinColumn(name = "author_id") User author;
    @Column(name = "revision_number") int number;
    @Column(nullable = false) Instant effectiveAt;
    @Column(nullable = false, length = 12) String phase;
    @Column(length = 120) String dose;
    @Column(length = 100) String route;
    @Column(length = 1000) String instructions;
    @Embedded Timing timing;

    protected RxRevision() {}
    public RxOrder getCourse() { return course; }
    public User getAuthor() { return author; }
    public int getNumber() { return number; }
    public Instant getEffectiveAt() { return effectiveAt; }
    public String getPhase() { return phase; }
    public String getDose() { return dose; }
    public String getRoute() { return route; }
    public String getInstructions() { return instructions; }
    public Timing getTiming() { return timing; }
}
