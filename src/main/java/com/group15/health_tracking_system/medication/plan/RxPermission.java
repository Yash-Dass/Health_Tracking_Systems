package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.common.model.BaseEntity;
import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.Instant;

/** Independent administrative permission to issue and review plans. Defaults to denied. */
@Entity
@Table(name = "rx_permissions")
public class RxPermission extends BaseEntity {
    @OneToOne(optional = false) @JoinColumn(name = "provider_id", unique = true) User provider;
    boolean allowed;
    @ManyToOne(optional = false) @JoinColumn(name = "grantedBy_id") User grantedBy;
    Instant changed;

    protected RxPermission() {}
    public User getProvider() { return provider; }
    public boolean getAllowed() { return allowed; }
    public User getGrantedBy() { return grantedBy; }
    public Instant getChanged() { return changed; }
}
