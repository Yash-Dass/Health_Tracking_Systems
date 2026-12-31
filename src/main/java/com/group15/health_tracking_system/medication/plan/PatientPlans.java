package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.group15.health_tracking_system.medication.plan.PlanInput.require;
import static com.group15.health_tracking_system.medication.plan.MedicationAccess.allow;

@Service
public class PatientPlans {
    private final RxStore db;
    private final MedicationAccess access;
    private final Duration reviewWindow;

    PatientPlans(RxStore db, MedicationAccess access,
                 @Value("${healthtrack.medication.review-hours:24}") int hours) {
        this.db = db;
        this.access = access;
        if (hours < 1 || hours > 720) throw new IllegalArgumentException("Invalid medication review window");
        this.reviewWindow = Duration.ofHours(hours);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void submit(long id, Map<String,String> values) {
        var in = new PlanInput(values);
        var patient = access.actor(Role.PATIENT,true);
        var c = db.lock(RxOrder.class,id);
        allow(c != null && c.patient.getId().equals(patient.getId()));
        String scope = "patient/" + id;
        if (db.receipt(patient,in,scope) != null) return;
        Instant now = db.now();
        var history = db.versions(c);
        var phase = Schedule.phase(c,history,now);
        var current = Schedule.at(history,now);
        var pending = db.pending(c);
        if (pending != null && Schedule.closed(phase)) {
            db.close(pending,"SUPERSEDED");
            pending = null;
        }
        String op = in.need("action",24);
        Long requestId = null;
        String note = null;
        switch (op) {
            case "TRACK" -> {
                require(Set.of("ACTIVE","SCHEDULED").contains(phase), "This plan cannot be tracked now.");
                require(db.openEvents(c).stream().noneMatch(e -> "STOPPED".equals(e.kind)),
                        "A reported stop is still awaiting review.");
                var trackingPlan = current == null ? history.getFirst() : current;
                boolean condition = "CONDITION".equals(trackingPlan.timing.ruleKind);
                require(!condition || c.stopReported, "Condition-only plans have no timed reminders.");
                int revision = trackingPlan.number;
                require(in.number("version") == revision && in.number("serial") == c.serialNo,
                        "Check the current instructions before confirming.");
                c.confirmed = condition ? 0 : revision;
                c.stopReported = false;
            }
            case "MUTE" -> {
                c.confirmed = 0;
                db.cancelQueued(c,now.minusSeconds(120));
            }
            case "MARK_READ" -> {
                var item = db.em.find(RxEntry.class,in.number("entry"));
                allow(item != null && item.patientUpdate && item.course.getId().equals(id));
                if (item.seenAt == null) item.seenAt = now;
            }
            case "TIMES", "ASK_STOP" -> {
                require(!c.detached && access.canTreat(c.prescriber,patient), "Choose an authorized reviewer first.");
                require(!Schedule.closed(phase) && !c.stopReported && in.number("serial") == c.serialNo,
                        "Review the current status before asking for a change.");
                var q = new RxRequest();
                q.course = c;
                q.recipient = c.prescriber;
                q.baseRevision = c.revision;
                q.intent = op;
                q.submitted = now;
                q.reviewBy = now.plus(reviewWindow);
                q.reason = in.need("reason",700);
                q.state = "PENDING";
                q.pendingFor = id;
                if (op.equals("TIMES")) {
                    require(pending == null && "ACTIVE".equals(phase) && history.getLast() == current,
                            "A time proposal requires one active plan with no pending change.");
                    q.effectiveAt = in.time("from",ZoneId.of(c.zone));
                    require(q.effectiveAt != null && q.effectiveAt.isAfter(now),
                            "Choose a future start for your proposed schedule.");
                    ProviderPlans.validateTime(c,q.effectiveAt,now);
                    q.proposal = Timing.read(in);
                    require(!"CONDITION".equals(q.proposal.ruleKind) && !"CONDITION".equals(current.timing.ruleKind),
                            "Ask your provider directly about a condition-only plan.");
                    var proposed = new RxRevision();
                    proposed.phase = "ACTIVE";
                    proposed.timing = q.proposal;
                    proposed.effectiveAt = q.effectiveAt;
                    Schedule.requireOccurrence(c,proposed);
                } else if (pending != null) {
                    require("TIMES".equals(pending.intent) && pending.getId().equals(in.optional("replace")),
                            "Confirm replacement of the pending time proposal.");
                    db.close(pending,"SUPERSEDED");
                }
                db.em.persist(q);
                requestId = q.getId();
                c.serialNo++;
            }
            case "WITHDRAW" -> {
                require(pending != null && pending.getId().equals(in.optional("request")), "This request is closed.");
                requestId = pending.getId();
                db.close(pending,"WITHDRAWN");
                c.serialNo++;
            }
            case "EVENT" -> {
                var e = new RxConcern();
                e.course = c;
                e.kind = in.need("event",24);
                require(Set.of("STOPPED","EXTRA","SYMPTOMS","MISSED","PRIOR","AS_NEEDED").contains(e.kind),
                        "Choose an event type.");
                e.detail = in.text("detail",700);
                e.occurred = in.past("occurred",ZoneId.of(c.zone),now);
                e.recorded = now;
                if (Set.of("STOPPED","EXTRA","SYMPTOMS").contains(e.kind)) e.reviewBy = now;
                if (e.kind.equals("STOPPED")) {
                    db.close(pending,"SUPERSEDED");
                    c.stopReported = true;
                    c.confirmed = 0;
                    db.cancelQueued(c,now.minusSeconds(120));
                }
                db.em.persist(e);
                note = e.kind;
                c.serialNo++;
            }
            case "DOSE" -> {
                logDose(in,c,history,now);
                c.serialNo++;
            }
            case "REASSIGN", "COVER" -> {
                require(c.serialNo == in.number("serial"), "Reload the chart to check its reviewer.");
                Long providerId = in.optional("provider");
                User to = providerId == null ? null : db.em.find(User.class,providerId);
                if (providerId != null) allow(to != null && access.canTreat(to,patient));
                if ("COVER".equals(op)) {
                    require(providerId == null || !providerId.equals(c.prescriber.getId()),
                            "Choose someone other than the main provider.");
                    c.cover = to;
                } else {
                    require(to != null, "Select a new reviewer.");
                    require(c.detached || !providerId.equals(c.prescriber.getId()), "This provider is already assigned.");
                    db.close(pending,"SUPERSEDED");
                    c.prescriber = to;
                    c.detached = false;
                    if (c.cover != null && c.cover.getId().equals(providerId)) c.cover = null;
                }
                note = to == null ? "Removed cover" : "Provider ID " + providerId;
                c.serialNo++;
            }
            default -> throw new PlanInput.Invalid("Unknown patient action.");
        }
        var entry = db.record(c,patient,op,c.revision,now,in,scope,false,note,null);
        entry.requestId = requestId;
    }

    private void logDose(PlanInput in, RxOrder c, List<RxRevision> history, Instant now) {
        Instant due = in.time("due", ZoneId.of("UTC"));
        require(due != null && !due.isAfter(now), "Only due occurrences can be reported.");
        var slots = db.window(c,history,due,due.plusSeconds(1),now).slots();
        require(slots.size() == 1 && slots.getFirst().due().equals(due)
                        && slots.getFirst().version() == in.number("version"),
                "That slot does not belong to this plan version.");
        var slot = slots.getFirst();
        var old = slot.report();
        require(Objects.equals(old == null ? null : old.getId(),in.optional("replaces")),
                "This occurrence has already been updated. Open the latest report.");
        var d = new RxDose();
        d.course = c;
        d.revision = slot.version();
        d.localDue = slot.localTime();
        d.dueAt = due;
        d.reporter = c.patient;
        d.outcome = in.need("outcome",12);
        require(Set.of("TAKEN","MISSED","SKIPPED").contains(d.outcome), "Choose a valid outcome.");
        d.actualAt = in.past("actual",ZoneId.of(c.zone),now);
        require(d.actualAt == null || "TAKEN".equals(d.outcome), "Only taken doses have an actual time.");
        d.recorded = now;
        d.sequence = old == null ? 1 : old.sequence + 1;
        if (old != null) {
            d.replacesId = old.getId();
            d.reason = in.need("reason",700);
        }
        db.em.persist(d);
        db.em.createQuery("update RxReminder set delivery='CANCELLED' where course=?1 and dueAt=?2")
                .setParameter(1,c).setParameter(2,due).executeUpdate();
    }
}
