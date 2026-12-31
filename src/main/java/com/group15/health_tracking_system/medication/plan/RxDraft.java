package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;

/** Unissued work. Never consulted by the schedule engine or sent to the patient. */
@Entity
@Table(name = "rx_drafts")
public class RxDraft extends BaseEntity {
    @ManyToOne(optional = false) @JoinColumn(name = "author_id") User author;
    @ManyToOne(optional = false) @JoinColumn(name = "patient_id") User patient;
    @Version long lockVersion;
    boolean closed;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "rx_draft_fields", joinColumns = @JoinColumn(name = "draft_id"))
    @MapKeyColumn(name = "field_name", length = 50)
    @Column(name = "field_value", length = 1000)
    java.util.Map<String, String> fields = new java.util.HashMap<>();

    public java.util.Map<String, String> getFields() { return java.util.Map.copyOf(fields); }
    protected RxDraft() {}
    public User getAuthor() { return author; }
    public User getPatient() { return patient; }
    public long getLockVersion() { return lockVersion; }
    public boolean getClosed() { return closed; }
}
