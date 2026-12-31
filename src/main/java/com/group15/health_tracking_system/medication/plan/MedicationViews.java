package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.consent.entity.ConsentStatus;
import com.group15.health_tracking_system.medication.entity.*;
import com.group15.health_tracking_system.user.entity.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.group15.health_tracking_system.medication.plan.MedicationAccess.allow;
import static com.group15.health_tracking_system.medication.plan.PlanInput.require;

@Service
@Transactional(readOnly = true)
public class MedicationViews {
    private final RxStore db;
    private final MedicationAccess access;

    MedicationViews(RxStore db, MedicationAccess access) {
        this.db = db;
        this.access = access;
    }

    public record Card(RxOrder course, RxRevision version, RxRevision queued, String phase,
                       int effective, RxRequest pending, int flags, boolean overdue, boolean connected,
                       int unread, List<RxReminder> reminders) {
        public boolean isClosed() { return Schedule.closed(phase); }
        public boolean isTracking() {
            return !course.stopReported && course.confirmed == version.number
                    && ("ACTIVE".equals(phase) || "SCHEDULED".equals(phase));
        }
    }
    public record Dashboard(List<Card> cards, boolean permitted, List<User> patients,
                            List<RxDraft> drafts, User selectedPatient, boolean hasIssuance) {}
    public record Chart(Card card, List<RxRevision> history, List<RxRequest> requests, List<RxConcern> events,
                        List<RxEntry> updates, List<User> choices, List<RxDose> logs, Schedule.Window window,
                        Schedule.Counts counts, LocalDate from, LocalDate to, LocalDate today,
                        Instant now, Schedule.Slot next, Schedule.Slot last) {
        public boolean isProposalExpired() {
            var q = card.pending();
            return q != null && "TIMES".equals(q.intent) && q.effectiveAt.isBefore(now);
        }
        public boolean isConditionOnly() {
            return card.version().timing != null && "CONDITION".equals(card.version().timing.ruleKind);
        }
        public boolean hasConditionPlan() {
            return history.stream().anyMatch(r -> r.timing != null && "CONDITION".equals(r.timing.ruleKind));
        }
        public boolean outside(Schedule.Slot slot) {
            var date = slot.day(card.course().zone);
            return date.isBefore(from) || date.isAfter(to);
        }
    }
    public record Archive(List<Medication> medicines, List<MedicationSchedule> schedules, List<DoseRecord> doses) {}
    public record Editor(User patient, RxDraft draft, Map<String,String> fields, List<RxOrder> prior) {}

    public Dashboard dashboard(boolean provider) { return dashboard(provider,null); }

    public Dashboard dashboard(boolean provider, Long patientId) {
        User user = access.actor(provider ? Role.PROVIDER : Role.PATIENT,false);
        var now = db.now();
        List<RxOrder> orders;
        List<User> patients = List.of();
        List<RxDraft> drafts = List.of();
        User selected = null;
        boolean hasIssuance = false;
        if (provider) {
            if (!access.permitted(user)) return new Dashboard(List.of(),false,List.of(),List.of(),null,false);
            if (patientId != null) selected = access.checkPatient(user,patientId);
            patients = db.list(User.class, """
                    select c.patient from Consent c where c.provider=?1 and c.status=?2
                    and c.patient.enabled=true and c.patient.role=?3 order by c.patient.lastName""",
                    user,ConsentStatus.ACTIVE,Role.PATIENT);
            drafts = db.list(RxDraft.class, """
                    from RxDraft d where d.author=?1 and d.closed=false order by d.updatedAt desc,d.id desc""",user)
                    .stream().filter(d -> patientId == null || d.patient.getId().equals(patientId))
                    .filter(d -> access.canTreat(user,d.patient)).toList();
            // Read the committed orders on every dashboard visit, independently of tracking and dose history.
            orders = db.list(RxOrder.class, """
                    select c from RxOrder c where c.prescriber.id=?1 or c.cover.id=?1 order by c.id desc""",user.getId())
                    .stream().filter(c -> patientId == null || c.patient.getId().equals(patientId))
                    .filter(c -> access.assigned(c,user,now)).toList();
            // A generic hint about the actor's own activity. Never expose an inaccessible chart.
            if (orders.isEmpty()) {
                hasIssuance = patientId == null
                        ? db.one(Long.class,"select count(e) from RxEntry e where e.actor=?1 and e.operation='ISSUED'",user)>0
                        : db.one(Long.class,"""
                                select count(e) from RxEntry e where e.actor=?1 and e.operation='ISSUED'
                                and e.course.patient.id=?2""",user,patientId)>0;
            }
        } else {
            orders = db.list(RxOrder.class,"from RxOrder where patient=?1 order by id desc",user);
        }
        var cards = orders.stream().map(c -> card(c,db.versions(c),now,provider))
                .sorted(Comparator.comparingInt(x -> x.flags > 0 ? 0 : x.overdue ? 1 :
                        x.pending != null ? 2 : x.isClosed() ? 4 : 3)).toList();
        return new Dashboard(cards,true,patients,drafts,selected,hasIssuance);
    }

    private Card card(RxOrder c, List<RxRevision> history, Instant now, boolean provider) {
        var current = Schedule.at(history,now);
        var phase = Schedule.phase(c,history,now);
        var v = current == null ? history.getFirst() : current;
        var last = history.getLast();
        var queued = last.number > v.number && last.effectiveAt.isAfter(now) ? last : null;
        boolean connected = !c.detached && access.canTreat(c.prescriber,c.patient);
        var pending = Schedule.closed(phase) ? null : db.pending(c);
        int unread = provider ? 0 : db.one(Long.class, """
                select count(e) from RxEntry e where e.course=?1 and e.patientUpdate=true
                and e.seenAt is null""",c).intValue();
        List<RxReminder> reminders = List.of();
        if (!provider && c.confirmed==v.number && !c.stopReported && phase.equals("ACTIVE")) {
            reminders = db.list(RxReminder.class, """
                    from RxReminder where course=?1 and delivery='DELIVERED' and revision=?2
                    and dueAt>?3 and dueAt<=?4 order by dueAt""", c,v.number,now.minusSeconds(120),now);
        }
        return new Card(c,v,queued,phase,current == null ? 0 : current.number,pending,
                db.openEvents(c).size(),access.overdue(c,now),connected,unread,reminders);
    }

    public Chart chart(long id, boolean provider, LocalDate start, LocalDate end) {
        var user = access.actor(provider ? Role.PROVIDER : Role.PATIENT,false);
        var c = db.em.find(RxOrder.class,id);
        Instant now = db.now();
        allow(c != null && (provider ? access.assigned(c,user,now) : c.patient.getId().equals(user.getId())));
        var zone = ZoneId.of(c.zone);
        LocalDate today = now.atZone(zone).toLocalDate();
        if (start == null) start = today;
        if (end == null) end = start;
        require(start.getYear() >= 1900 && end.getYear() <= 9998 && !end.isBefore(start)
                && ChronoUnit.DAYS.between(start,end)<31, "Choose a period of 1 to 31 days.");
        var lo = start.atStartOfDay(zone).toInstant();
        var hi = end.plusDays(1).atStartOfDay(zone).toInstant();
        var versions = db.versions(c);
        var logs = db.reports(c,lo,hi);
        var win = Schedule.between(c,versions,logs,lo,hi,now);
        return new Chart(card(c,versions,now,provider),versions.reversed(),
                db.list(RxRequest.class,"from RxRequest where course=?1 order by id desc",c),
                db.list(RxConcern.class,"from RxConcern where course=?1 order by id desc",c),
                db.list(RxEntry.class,"from RxEntry where course=?1 and patientUpdate=true order by id desc",c),
                provider ? List.of() : access.alternatives(c.patient),logs,win,Schedule.counts(win.slots()),
                start,end,today,now,Schedule.nearest(c,versions,now,true),Schedule.nearest(c,versions,now,false));
    }

    public Editor editor(long id, Long draftId) {
        var who = access.actor(Role.PROVIDER,false);
        var patient = access.checkPatient(who,id);
        var draft = draftId == null ? null : db.em.find(RxDraft.class,draftId);
        allow(draftId==null || draft!=null && !draft.closed && draft.patient.getId().equals(id)
                && draft.author.getId().equals(who.getId()));
        var fields = draft == null ? Map.of("zone","Pacific/Fiji","kind","FIXED") : draft.getFields();
        var previous = db.list(RxOrder.class,"from RxOrder where patient=?1 and prescriber=?2 and detached=false",
                        patient,who).stream()
                .filter(c -> Schedule.closed(Schedule.phase(c,db.versions(c),db.now()))).toList();
        return new Editor(patient,draft,fields,previous);
    }

    /** Recheck ownership, latest version, tracking and age on each in-app poll. */
    public List<String> reminders() {
        User p = access.actor(Role.PATIENT,false);
        Instant now = db.now();
        List<String> messages = new ArrayList<>();
        for (var m : db.list(RxReminder.class, """
                from RxReminder m where m.course.patient=?1 and m.delivery='DELIVERED'
                and m.dueAt>?2 and m.dueAt<=?3 order by m.dueAt""",p,now.minusSeconds(120),now)) {
            RxOrder c = m.course;
            var h = db.versions(c);
            var revision = Schedule.at(h,now);
            if (revision != null && revision.number==m.revision && c.confirmed==m.revision
                    && !c.stopReported && "ACTIVE".equals(Schedule.phase(c,h,now))) {
                messages.add(c.medicine + " · Scheduled slot at " + Schedule.show(m.dueAt,c.zone)
                        + ". Check your current instructions.");
            }
        }
        return List.copyOf(messages);
    }

    public Archive archive() {
        User p = access.actor(Role.PATIENT,false);
        return new Archive(db.list(Medication.class,"from Medication where user=?1 order by id desc",p),
                db.list(MedicationSchedule.class,"from MedicationSchedule where medication.user=?1 order by id desc",p),
                db.list(DoseRecord.class,"from DoseRecord where medication.user=?1 order by doseDate desc,id desc",p));
    }
}
