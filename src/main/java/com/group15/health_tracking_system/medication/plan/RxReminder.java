package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;

/** Transactional queue for in-app reminders, with one delivery per course and due instant. */
@Entity
@Table(name = "rx_reminders", uniqueConstraints = @UniqueConstraint(columnNames = {"course_id", "due_at"}))
public class RxReminder extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "course_id") RxOrder course;
    int revision;
    @Column(name = "due_at", nullable = false) Instant dueAt;
    @Column(length = 12) String delivery;
    int attempts;
    Instant deliveredAt;

    protected RxReminder() {}
    public RxOrder getCourse() { return course; }
    public int getRevision() { return revision; }
    public Instant getDueAt() { return dueAt; }
    public String getDelivery() { return delivery; }
    public int getAttempts() { return attempts; }
    public Instant getDeliveredAt() { return deliveredAt; }
}
