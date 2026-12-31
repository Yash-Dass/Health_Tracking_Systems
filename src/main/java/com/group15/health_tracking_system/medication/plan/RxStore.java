package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.User;
import jakarta.persistence.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Component;

/** Shared JPA queries. The order is the transaction and locking boundary for every child write. */
@Component
class RxStore {
    final EntityManager em;

    RxStore(EntityManager em) { this.em = em; }

    Instant now() { return Instant.now().truncatedTo(ChronoUnit.SECONDS); }

    <T> List<T> list(Class<T> type, String hql, Object... args) {
        var q = em.createQuery(hql, type);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        return q.getResultList();
    }

    <T> T one(Class<T> type, String hql, Object... args) {
        return list(type, hql, args).stream().findFirst().orElse(null);
    }

    <T> T lock(Class<T> type, long id) {
        em.flush(); // preserve earlier writes if the caller already has an open transaction
        T value = em.find(type, id, LockModeType.PESSIMISTIC_WRITE);
        if (value != null) em.refresh(value, LockModeType.PESSIMISTIC_WRITE);
        return value;
    }

    List<RxRevision> versions(RxOrder c) {
        return list(RxRevision.class, "from RxRevision where course=?1 order by number", c);
    }

    RxRequest pending(RxOrder c) {
        return one(RxRequest.class, "from RxRequest where pendingFor=?1", c.getId());
    }

    void close(RxRequest q, String state) {
        if (q == null) return;
        q.pendingFor = null;
        q.state = state;
        em.flush(); // release the unique pending slot before a replacement insert
    }

    List<RxConcern> openEvents(RxOrder c) {
        return list(RxConcern.class, """
                from RxConcern where course=?1 and reviewBy is not null
                and reviewedAt is null order by reviewBy, id""", c);
    }

    List<RxDose> reports(RxOrder c, Instant from, Instant until) {
        return list(RxDose.class, """
                from RxDose where course=?1 and dueAt>=?2 and dueAt<?3
                order by dueAt desc, sequence desc""", c, from, until);
    }

    Schedule.Window window(RxOrder c, List<RxRevision> history, Instant lo, Instant hi, Instant now) {
        return Schedule.between(c, history, reports(c, lo, hi), lo, hi, now);
    }

    RxEntry receipt(User actor, PlanInput in, String scope) {
        var old = one(RxEntry.class, "from RxEntry where actor=?1 and commandKey=?2", actor, in.token());
        if (old != null) PlanInput.require(old.fingerprint.equals(in.fingerprint(scope)),
                "That form was already submitted with different details. Reload the chart.");
        return old;
    }

    RxEntry record(RxOrder c, User who, String operation, int before, Instant at, PlanInput input,
                   String scope, boolean notify, String reason, String message) {
        var e = new RxEntry();
        e.course = c;
        e.actor = who;
        e.commandKey = input == null ? UUID.randomUUID().toString() : input.token();
        e.fingerprint = input == null ? null : input.fingerprint(scope);
        e.operation = operation;
        e.beforeRevision = before;
        e.afterRevision = c.revision;
        e.recorded = at;
        e.reason = reason;
        e.instructions = message;
        e.patientUpdate = notify;
        em.persist(e);
        return e;
    }

    void cancelQueued(RxOrder c, Instant since) {
        em.createQuery("""
                update RxReminder set delivery='CANCELLED'
                where course=?1 and dueAt>=?2 and delivery in ('QUEUED','DELIVERED')""")
                .setParameter(1,c).setParameter(2,since).executeUpdate();
    }
}
