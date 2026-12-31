package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.*;
import com.group15.health_tracking_system.user.service.CurrentUserService;
import com.group15.health_tracking_system.consent.entity.*;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verification, prescribing permission, active consent and assignment are distinct checks. */
@Service
public class MedicationAccess {
    private final RxStore db;
    private final CurrentUserService current;

    public MedicationAccess(RxStore db, CurrentUserService current) {
        this.db = db;
        this.current = current;
    }

    static void allow(boolean authorized) {
        if (!authorized) throw new AccessDeniedException("Medication access is unavailable.");
    }

    User actor(Role role, boolean writing) {
        User user = current.getCurrentUser();
        if (writing) db.em.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        allow(user.isEnabled() && user.getRole() == role);
        return user;
    }

    boolean verified(User provider) {
        return provider != null && db.one(Long.class, """
                select v.id from ProviderVerification v where v.provider=?1 and v.status=?2
                and v.provider.enabled=true and v.provider.role=?3""",
                provider, VerificationStatus.VERIFIED, Role.PROVIDER) != null;
    }

    boolean permitted(User provider) {
        return verified(provider) && db.one(Long.class,
                "select id from RxPermission where provider=?1 and allowed=true", provider) != null;
    }

    boolean canTreat(User provider, User patient) {
        return permitted(provider) && db.one(Long.class, """
                select c.id from Consent c where c.patient=?1 and c.provider=?2 and c.status=?3
                and c.patient.enabled=true and c.patient.role=?4""",
                patient, provider, ConsentStatus.ACTIVE, Role.PATIENT) != null;
    }

    User checkPatient(User provider, long patientId) {
        User patient = db.em.find(User.class, patientId);
        allow(patient != null && canTreat(provider, patient));
        return patient;
    }

    /** Serialize an initial issue against revocation, even before a course exists. */
    void lockConsent(User provider, User patient) {
        var rows = db.em.createQuery("""
                select c from Consent c where c.provider=?1 and c.patient=?2 and c.status=?3""", Consent.class)
                .setParameter(1,provider).setParameter(2,patient).setParameter(3,ConsentStatus.ACTIVE)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
        allow(!rows.isEmpty() && canTreat(provider,patient));
    }

    boolean assigned(RxOrder c, User doctor, Instant now) {
        if (!canTreat(doctor, c.patient)) return false;
        if (!c.detached && c.prescriber.getId().equals(doctor.getId())) return true;
        return c.cover != null && c.cover.getId().equals(doctor.getId()) && overdue(c, now);
    }

    boolean overdue(RxOrder c, Instant now) {
        var q = db.pending(c);
        return (q != null && !q.reviewBy.isAfter(now) && !Schedule.closed(Schedule.phase(c, db.versions(c), now)))
                || db.openEvents(c).stream().anyMatch(e -> !e.reviewBy.isAfter(now));
    }

    List<User> alternatives(User patient) {
        return db.list(User.class, """
                select c.provider from Consent c where c.patient=?1 and c.status=?2
                order by c.provider.lastName""", patient, ConsentStatus.ACTIVE)
                .stream().filter(this::permitted).toList();
    }

    public record PermissionView(User provider, boolean verified, boolean allowed) {}

    @Transactional(readOnly = true)
    public List<PermissionView> permissions() {
        actor(Role.ADMIN, false);
        return db.list(User.class, "from User where role=?1 order by lastName", Role.PROVIDER)
                .stream().map(p -> new PermissionView(p, verified(p), permitted(p))).toList();
    }

    @Transactional
    public void permission(long id, boolean grant) {
        User admin = actor(Role.ADMIN, true);
        var p = db.lock(User.class, id);
        allow(p != null && p.getRole() == Role.PROVIDER);
        PlanInput.require(!grant || verified(p), "Verify the provider's licence first.");
        var right = db.one(RxPermission.class, "from RxPermission where provider=?1", p);
        if (right == null) {
            right = new RxPermission();
            right.provider = p;
        }
        right.allowed = grant;
        right.grantedBy = admin;
        right.changed = db.now();
        if (right.getId() == null) db.em.persist(right);
        if (!grant) detach(null, p);
    }

    /** Called inside the existing consent revocation transaction. */
    @Transactional
    public void consentLost(Long patientId, Long providerId) {
        detach(patientId, db.em.find(User.class, providerId));
    }

    /** A new licence must be verified and explicitly authorized again. */
    @Transactional
    public void providerSuspended(User provider) {
        if (provider == null || provider.getRole() != Role.PROVIDER) return;
        var right = db.one(RxPermission.class, "from RxPermission where provider=?1", provider);
        if (right != null) {
            right.allowed = false;
            right.changed = db.now();
        }
        detach(null, provider);
    }

    private void detach(Long patientId, User who) {
        if (who == null) return;
        var q = db.em.createQuery("""
                select c.id from RxOrder c where (c.prescriber=:p or c.cover=:p)
                """ + (patientId == null ? "" : " and c.patient.id=:patient ") + " order by c.id", Long.class);
        q.setParameter("p", who);
        if (patientId != null) q.setParameter("patient", patientId);
        for (long id : q.getResultList()) {
            var c = db.lock(RxOrder.class, id);
            if (c.cover != null && c.cover.getId().equals(who.getId())) {
                c.cover = null;
                c.serialNo++;
            }
            if (c.detached || !c.prescriber.getId().equals(who.getId())) continue;
            c.detached = true;
            c.serialNo++;
            db.close(db.pending(c), "SUPERSEDED");
            db.record(c, null, "ACCESS_ENDED", c.revision, db.now(), null, "", true,
                    "The assigned provider no longer has access.",
                    "Choose an authorized reviewer or contact your clinic directly. Your signed plan is unchanged.");
        }
    }
}
