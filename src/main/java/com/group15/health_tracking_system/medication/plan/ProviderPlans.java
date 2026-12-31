package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.*;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.group15.health_tracking_system.medication.plan.PlanInput.require;
import static com.group15.health_tracking_system.medication.plan.MedicationAccess.allow;

/** Initial signing, request decisions and provider-initiated revisions. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class ProviderPlans {
    private final RxStore db;
    private final MedicationAccess access;

    ProviderPlans(RxStore db, MedicationAccess access) {
        this.db = db;
        this.access = access;
    }

    public long saveDraft(long patientId, Map<String,String> values) {
        var in = new PlanInput(values);
        User who = access.actor(Role.PROVIDER, true);
        User patient = access.checkPatient(who, patientId);
        var draft = draft(in, who, patient);
        var fields = in.draft();
        // The provider row is locked. A double click on a new form must not
        // create a second draft, even after the first one has been signed.
        String creationKey = draft == null ? null : draft.fields.get("_createdWith");
        if (draft == null && values.containsKey("token")) {
            creationKey = in.token();
            var existing = db.one(RxDraft.class, """
                    select d from RxDraft d join d.fields f
                    where d.author=?1 and key(f)='_createdWith' and value(f)=?2""",who,creationKey);
            if (existing != null) {
                require(!existing.closed && existing.patient.getId().equals(patientId)
                        && fields.entrySet().stream().allMatch(e -> e.getValue().equals(existing.fields.get(e.getKey()))),
                        "This form was already used. Check the issued plans and saved drafts first.");
                return existing.getId();
            }
        }
        if (draft == null) {
            draft = new RxDraft();
            draft.patient = patient;
            draft.author = who;
            db.em.persist(draft);
        }
        draft.fields.clear();
        draft.fields.putAll(fields);
        if (creationKey != null) draft.fields.put("_createdWith",creationKey);
        db.em.flush();
        return draft.getId();
    }

    private RxDraft draft(PlanInput in, User who, User patient) {
        Long id = in.optional("draft");
        if (id == null) return null;
        var d = db.lock(RxDraft.class, id);
        allow(d != null && d.author.getId().equals(who.getId()) && d.patient.getId().equals(patient.getId()));
        require(!d.closed && d.lockVersion == in.number("draftVersion"), "This draft has changed or was issued.");
        return d;
    }

    public record Preview(RxOrder course, RxRevision version, List<Schedule.Slot> upcoming,
                          Set<String> exceptions, boolean overlap) {}

    private RxOrder newCourse(PlanInput in, User provider, User patient) {
        RxOrder c = new RxOrder();
        c.patient = patient;
        c.prescriber = provider;
        c.zone = in.zone().getId();
        c.medicine = in.need("medicine", 150);
        c.endAt = in.time("end", in.zone());
        return c;
    }

    private static Instant start(PlanInput in, RxOrder c, Instant now) {
        var t = in.time("from", ZoneId.of(c.zone));
        if (t == null) t = now;
        validateTime(c, t, now);
        return t;
    }

    static void validateTime(RxOrder c, Instant t, Instant now) {
        require(t != null, "Choose a start time.");
        if (t.isBefore(now)) throw new PlanInput.StartExpired();
        require(c.endAt == null || t.isBefore(c.endAt), "The start must be before the end of the course.");
    }

    private static RxRevision revision(RxOrder c, User author, Instant t, String phase,
                                       Timing rule, String dose, String route, String instructions) {
        var v = new RxRevision();
        v.course = c;
        v.author = author;
        v.effectiveAt = t;
        v.phase = phase;
        v.number = c.revision + 1;
        v.timing = rule;
        v.dose = dose;
        v.route = route;
        v.instructions = instructions;
        return v;
    }

    private RxRevision first(PlanInput in, RxOrder c, Instant now) {
        var initial = revision(c, c.prescriber, start(in,c,now), "ACTIVE", Timing.read(in),
                in.need("dose",120), in.need("route",100), in.need("instructions",1000));
        Schedule.requireOccurrence(c,initial);
        return initial;
    }

    private boolean overlap(RxOrder c, Instant start) {
        // Warn without exposing a different provider's plan details.
        var others = db.list(RxOrder.class, """
                from RxOrder where patient=?1 and lower(medicine)=lower(?2)
                and (endAt is null or endAt>?3)""", c.patient,c.medicine,start);
        for (var other : others) {
            var h = db.versions(other);
            if (!Schedule.closed(Schedule.phase(other,h,start))
                    && (c.endAt == null || h.getFirst().effectiveAt.isBefore(c.endAt))) return true;
        }
        return false;
    }

    @Transactional(readOnly = true)
    public Preview preview(long patientId, Map<String,String> values) {
        var in = new PlanInput(values);
        var who = access.actor(Role.PROVIDER,false);
        var c = newCourse(in,who,access.checkPatient(who,patientId));
        Instant now = db.now();
        var v = first(in,c,now);
        var win = Schedule.between(c, List.of(v), List.of(), v.effectiveAt,
                v.effectiveAt.plus(Duration.ofDays(4)), now);
        return new Preview(c,v,win.slots().stream().limit(5).toList(),win.exceptions(),overlap(c,v.effectiveAt));
    }

    public long issue(long patientId, Map<String,String> values) {
        var in = new PlanInput(values);
        User who = access.actor(Role.PROVIDER,true);
        User patient = access.checkPatient(who,patientId);
        db.em.refresh(patient, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        access.lockConsent(who, patient);
        String scope = "issue/" + patientId;
        var old = db.receipt(who,in,scope);
        if (old != null) return old.course.getId();
        var d = draft(in,who,patient);
        // The form only identifies the reviewed draft. Reload its locked contents when signing.
        var plan = d == null ? in : new PlanInput(d.getFields());
        var c = newCourse(plan,who,patient);
        var now = db.now();
        var v = first(plan,c,now);
        require(!overlap(c,v.effectiveAt) || "yes".equals(in.text("overlap",3)),
                "Another course with this name overlaps. Review the plan again before signing.");
        Long previous = plan.optional("previous");
        if (previous != null) {
            var prior = db.lock(RxOrder.class,previous);
            allow(prior != null && prior.patient.getId().equals(patientId) && access.assigned(prior,who,now));
            require(Schedule.closed(Schedule.phase(prior,db.versions(prior),now))
                    && prior.medicine.equalsIgnoreCase(c.medicine), "Choose a closed course for this medication.");
            c.previous = prior;
        }
        if (d != null) d.closed = true;
        c.revision = 1;
        db.em.persist(c);
        db.em.persist(v);
        db.record(c,who,"ISSUED",0,now,in,scope,true,"New medication plan",v.instructions);
        return c.getId();
    }

    public void decide(long id, Map<String,String> values) {
        var in = new PlanInput(values);
        var who = access.actor(Role.PROVIDER,true);
        var c = db.lock(RxOrder.class,id);
        Instant now = db.now();
        allow(c != null && access.assigned(c,who,now));
        String scope = "decide/" + id;
        if (db.receipt(who,in,scope) != null) return;
        var h = db.versions(c);
        var current = Schedule.at(h, now);
        String phase = Schedule.phase(c,h,now);
        long currentNo = current == null ? 0 : current.number;
        require(c.serialNo == in.number("serial") && currentNo == in.number("effectiveVersion"),
                "The chart has changed. Review the latest plan and patient reports.");
        var pending = db.pending(c);
        Long request = in.optional("request");
        if (request != null) {
            require(pending != null && pending.getId().equals(request) && pending.baseRevision == c.revision
                    && !Schedule.closed(phase), "This request is closed or its plan has changed.");
        }
        var flags = db.openEvents(c);
        require(flags.isEmpty() || "yes".equals(in.text("reviewed",3)),
                "Review all outstanding safety reports before responding.");
        String action = in.need("action",20);
        boolean terminal = Schedule.closed(phase);
        require(!terminal || ("FOLLOW_UP".equals(action) && !flags.isEmpty()),
                "A completed course cannot be changed.");
        String why = in.need("reason",1000);
        String instructions = in.need("instructions",1000);
        int before = c.revision;
        RxRevision next = null;
        boolean queued = h.getLast().effectiveAt.isAfter(now);
        require(!"RESUME".equals(action) || pending == null,
                "Respond to the pending stop request before resuming.");
        switch (action) {
            case "KEEP" -> require(request != null || !flags.isEmpty(), "Select the review you are resolving.");
            case "FOLLOW_UP" -> require(terminal && !flags.isEmpty(), "No closed-course follow-up is pending.");
            case "ACCEPT" -> {
                require("ACTIVE".equals(phase) && !queued && request != null && pending.intent.equals("TIMES"),
                        "Only a pending time proposal can be accepted.");
                require(!pending.effectiveAt.isBefore(now),
                        "The proposed start has passed. Choose a different schedule or keep the current plan.");
                validateTime(c,pending.effectiveAt,now);
                next = revision(c,who,pending.effectiveAt,"ACTIVE",pending.proposal,current.dose,current.route,instructions);
            }
            case "REPLACE", "RESUME" -> {
                require(!queued && phase.equals("RESUME".equals(action) ? "HELD" : "ACTIVE"),
                        "Review the effective plan before replacing or resuming it.");
                next = revision(c,who,start(in,c,now),"ACTIVE",Timing.read(in),
                        in.need("dose",120),in.need("route",100),instructions);
            }
            case "HOLD", "STOP" -> {
                boolean hold = "HOLD".equals(action);
                require(!hold || "ACTIVE".equals(phase), "Only an active plan can be held.");
                var base = current == null ? h.getFirst() : current;
                next = revision(c,who,now,hold ? "HELD" : "STOPPED",null,base.dose,base.route,instructions);
                c.confirmed = 0;
            }
            default -> throw new PlanInput.Invalid("Choose a decision.");
        }
        if (next != null) {
            if ("ACTIVE".equals(next.phase)) Schedule.requireOccurrence(c,next);
            c.revision = next.number;
            db.em.persist(next);
            db.cancelQueued(c,next.effectiveAt);
        }
        c.serialNo++;
        db.close(pending,request == null ? "SUPERSEDED" : "RESOLVED");
        var entry = db.record(c,who,action,before,now,in,scope,true,why,instructions);
        entry.requestId = request;
        for (var event : flags) {
            event.reviewedAt = now;
            event.reviewedBy = who;
            event.decisionId = entry.getId();
        }
        // A provider review never enables notifications. The patient must confirm.
    }
}
