package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** The patient and medicine are permanent. The reviewer may change with explicit handover. */
@Entity
@Table(name = "rx_orders", indexes = {@Index(columnList = "patient_id"), @Index(columnList = "prescriber_id")})
public class RxOrder extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "patient_id") User patient;
    @ManyToOne(optional = false) @JoinColumn(name = "prescriber_id") User prescriber;
    @ManyToOne(optional = true) @JoinColumn(name = "cover_id") User cover;
    @ManyToOne(optional = true) @JoinColumn(name = "previous_id") RxOrder previous;
    @Column(nullable = false, length = 150) String medicine;
    @Column(nullable = false, length = 64) String zone;
    Instant endAt;
    int revision;
    int confirmed;
    boolean stopReported;
    boolean detached;
    @Version long lockVersion;
    long serialNo;

    protected RxOrder() {}
    public User getPatient() { return patient; }
    public User getPrescriber() { return prescriber; }
    public User getCover() { return cover; }
    public RxOrder getPrevious() { return previous; }
    public String getMedicine() { return medicine; }
    public String getZone() { return zone; }
    public Instant getEndAt() { return endAt; }
    public int getRevision() { return revision; }
    public int getConfirmed() { return confirmed; }
    public boolean getStopReported() { return stopReported; }
    public boolean getDetached() { return detached; }
    public long getLockVersion() { return lockVersion; }
    public long getSerialNo() { return serialNo; }
}
