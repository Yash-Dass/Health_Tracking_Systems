package com.group15.health_tracking_system.medication.plan;

import java.time.Instant;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * In-app only. No medicine or patient data leaves the database.
 * Each attempt owns its own transaction. An interrupted attempt stays queued.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "healthtrack.medication.worker", havingValue = "true", matchIfMissing = true)
public class MedicationJobs {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(MedicationJobs.class);
    private final RxStore db;
    private final TransactionTemplate tx;

    MedicationJobs(RxStore db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${healthtrack.medication.scan-ms:30000}", initialDelay = 5000)
    public void scan() {
        var ids = db.list(Long.class, """
                select c.id from RxOrder c where c.confirmed>0
                or exists (select q.id from RxRequest q where q.pendingFor=c.id)
                or exists (select m.id from RxReminder m where m.course=c and m.delivery='QUEUED')
                order by c.id""");
        for (Long id : ids) {
            try {
                tx.executeWithoutResult(s -> queue(db,id,db.now()));
                tx.executeWithoutResult(s -> deliver(db,id,db.now()));
            } catch (RuntimeException e) {
                log.warn("Medication scan failed. The next scan will retry. Error type {}",e.getClass().getSimpleName());
            }
        }
    }

    static void queue(RxStore db, long id, Instant now) {
        var c = db.lock(RxOrder.class,id);
        var revisions = db.versions(c);
        if (Schedule.closed(Schedule.phase(c,revisions,now))) {
            db.close(db.pending(c),"SUPERSEDED");
            c.confirmed = 0;
            db.cancelQueued(c,now.minusSeconds(120));
            return;
        }
        var effective = Schedule.at(revisions, now);
        if (effective != null && c.confirmed != effective.number) c.confirmed = 0;
        if (c.confirmed == 0 || c.stopReported || !c.patient.isEnabled()) return;
        var window = db.window(c,revisions,now.minusSeconds(59),now.plusSeconds(121),now);
        for (var slot : window.slots()) {
            if (slot.version() != c.confirmed || slot.report() != null) continue;
            var m = db.one(RxReminder.class,
                    "from RxReminder where course=?1 and dueAt=?2",c,slot.due());
            if (m == null) {
                m = new RxReminder();
                m.course = c;
                m.revision = slot.version();
                m.dueAt = slot.due();
                m.delivery = "QUEUED";
                db.em.persist(m);
            } else if (m.delivery.equals("CANCELLED") && m.deliveredAt == null && slot.due().isAfter(now)) {
                m.revision = slot.version();
                m.delivery = "QUEUED";
            }
        }
    }

    static void deliver(RxStore db, long id, Instant now) {
        var c = db.lock(RxOrder.class,id);
        var history = db.versions(c);
        var v = Schedule.at(history,now);
        for (var m : db.list(RxReminder.class, """
                from RxReminder where course=?1 and delivery='QUEUED' and dueAt<=?2""",c,now)) {
            m.attempts++;
            boolean active = c.patient.isEnabled() && !c.stopReported && c.confirmed == m.revision
                    && v != null && v.number == m.revision && "ACTIVE".equals(Schedule.phase(c,history,now))
                    && now.isBefore(m.dueAt.plusSeconds(60));
            if (active && db.window(c,history,m.dueAt,m.dueAt.plusSeconds(1),now).slots().stream()
                    .anyMatch(s -> s.version()==m.revision && s.report()==null)) {
                m.delivery = "DELIVERED";
                m.deliveredAt = now;
            } else m.delivery = "CANCELLED";
        }
    }
}
