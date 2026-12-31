package com.group15.health_tracking_system.medication.plan;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Generate only the requested half-open window. Revisions are in signing order.
 * A later hold or stop can retire a queued revision before it ever takes effect.
 */
final class Schedule {
    private Schedule() {}

    static String show(Instant at, String zone) {
        return at == null ? "—" : DateTimeFormatter.ofPattern("dd MMM uuuu HH:mm:ss xxx", Locale.ENGLISH)
                .format(at.atZone(ZoneId.of(zone)));
    }

    static RxRevision at(List<RxRevision> history, Instant t) {
        return history.reversed().stream().filter(r -> !t.isBefore(r.effectiveAt)).findFirst().orElse(null);
    }

    static String phase(RxOrder order, List<RxRevision> history, Instant t) {
        RxRevision r = at(history, t);
        if (r != null && "STOPPED".equals(r.phase)) return "STOPPED";
        if (order.endAt != null && !t.isBefore(order.endAt)) return "ENDED";
        return r == null ? "SCHEDULED" : r.phase;
    }

    static boolean closed(String phase) {
        return phase.equals("STOPPED") || phase.equals("ENDED");
    }

    record Slot(Instant due, int version, String localTime, RxDose report, boolean future) {
        public LocalDate day(String zone) { return due.atZone(ZoneId.of(zone)).toLocalDate(); }
    }
    record Window(List<Slot> slots, Set<String> exceptions) {}
    record Counts(int due, int taken, int skipped, int missed, int unknown) {
        public String takenRate() { return percent(taken); }
        public String coverage() { return percent(due - unknown); }
        private String percent(int x) { return due == 0 ? "N/A" : Math.round(100.0 * x / due) + "%"; }
    }

    static Counts counts(List<Slot> slots) {
        int due = 0, taken = 0, skipped = 0, missed = 0;
        for (var s : slots) {
            if (s.future) continue;
            due++;
            if (s.report == null) continue;
            switch (s.report.outcome) {
                case "TAKEN" -> taken++;
                case "SKIPPED" -> skipped++;
                case "MISSED" -> missed++;
                default -> throw new IllegalStateException("Unknown outcome");
            }
        }
        return new Counts(due, taken, skipped, missed, due - taken - skipped - missed);
    }

    static Window between(RxOrder order, List<RxRevision> history, List<RxDose> reports,
                          Instant lo, Instant hi, Instant now) {
        ZoneId zone = ZoneId.of(order.zone);
        TreeMap<Instant,Slot> slots = new TreeMap<>();
        Set<String> exceptions = new LinkedHashSet<>();
        Instant cap = order.endAt != null && order.endAt.isBefore(hi) ? order.endAt : hi;
        for (RxRevision r : history.reversed()) {
            Instant from = r.effectiveAt.isAfter(lo) ? r.effectiveAt : lo;
            Instant until = cap;
            if (r.effectiveAt.isBefore(cap)) cap = r.effectiveAt;
            if (!"ACTIVE".equals(r.phase) || !from.isBefore(until)) continue;
            Timing rule = r.timing;
            if ("INTERVAL".equals(rule.ruleKind)) {
                long step = 60L * rule.everyMinutes;
                long delta = from.getEpochSecond() - r.effectiveAt.getEpochSecond();
                Instant t = r.effectiveAt.plusSeconds((delta / step) * step);
                if (t.isBefore(from)) t = t.plusSeconds(step);
                for (; t.isBefore(until); t = t.plusSeconds(step)) put(slots, order, r, t, now);
            } else if ("FIXED".equals(rule.ruleKind)) {
                LocalDate last = until.minusNanos(1).atZone(zone).toLocalDate();
                for (var day = from.atZone(zone).toLocalDate(); !day.isAfter(last); day = day.plusDays(1)) {
                    for (String value : rule.wallTimes.split(",")) {
                        var local = day.atTime(LocalTime.parse(value));
                        var offsets = zone.getRules().getValidOffsets(local);
                        if (offsets.size() != 1) {
                            if (!local.isBefore(from.atZone(zone).toLocalDateTime())
                                    && local.isBefore(until.atZone(zone).toLocalDateTime()))
                                exceptions.add(local + " needs time-zone review. No reminder generated.");
                            continue;
                        }
                        var t = local.toInstant(offsets.getFirst());
                        if (!t.isBefore(from) && t.isBefore(until)) put(slots, order, r, t, now);
                    }
                }
            }
        }
        // The original owner of an already reported occurrence wins an exact cutover tie.
        for (RxDose d : reports) {
            if (d.dueAt.isBefore(lo) || !d.dueAt.isBefore(hi)) continue;
            Slot old = slots.get(d.dueAt);
            if (old == null || old.report == null || old.report.sequence < d.sequence)
                slots.put(d.dueAt, new Slot(d.dueAt, d.revision, d.localDue, d, false));
        }
        return new Window(List.copyOf(slots.values()), exceptions);
    }

    /**
     * Find the nearest scheduled time either strictly after now or at/before it.
     * Walk effective segments in signing order, including a stop that superseded
     * an earlier queued change. Never expand a long course one minute at a time.
     */
    static Slot nearest(RxOrder c, List<RxRevision> history, Instant now, boolean forward) {
        Instant cap = c.endAt;
        Slot best = null;
        for (var r : history.reversed()) {
            var end = cap;
            if (cap == null || cap.isAfter(r.effectiveAt)) cap = r.effectiveAt;
            if (!"ACTIVE".equals(r.phase) || "CONDITION".equals(r.timing.ruleKind)) continue;
            var lo = r.effectiveAt;
            if (forward) {
                if (!lo.isAfter(now)) lo = now.plusNanos(1);
            } else if (end == null || end.isAfter(now)) end = now.plusNanos(1);
            if (end != null && !lo.isBefore(end)) continue;
            Instant candidate;
            if ("INTERVAL".equals(r.timing.ruleKind)) {
                long seconds = 60L * r.timing.everyMinutes;
                var pivot = forward ? lo : end.minusNanos(1);
                long steps = Duration.between(r.effectiveAt,pivot).getSeconds() / seconds;
                candidate = r.effectiveAt.plusSeconds(steps * seconds);
                if (candidate.isBefore(lo)) candidate = candidate.plusSeconds(seconds);
                if (end != null && !candidate.isBefore(end)) continue;
            } else {
                // Daily local times may skip a day at a civil time-zone transition.
                if (forward) {
                    var limit = lo.plus(Duration.ofDays(4));
                    if (end == null || end.isAfter(limit)) end = limit;
                } else {
                    var limit = end.minus(Duration.ofDays(4));
                    if (lo.isBefore(limit)) lo = limit;
                }
                var window = between(c,List.of(r),List.of(),lo,end,now).slots;
                if (window.isEmpty()) continue;
                candidate = (forward ? window.getFirst() : window.getLast()).due;
            }
            if (best == null || (forward ? candidate.isBefore(best.due) : candidate.isAfter(best.due)))
                best = new Slot(candidate,r.number,show(candidate,c.zone),null,forward);
        }
        return best;
    }

    static void requireOccurrence(RxOrder c, RxRevision r) {
        if (!"CONDITION".equals(r.timing.ruleKind)) {
            PlanInput.require(nearest(c,List.of(r),r.effectiveAt.minusSeconds(1),true)!=null,
                    "No scheduled time falls between the start and end. Check the local times and end date.");
        }
    }

    private static void put(Map<Instant,Slot> slots, RxOrder c, RxRevision r, Instant at, Instant now) {
        slots.put(at, new Slot(at, r.number, show(at, c.zone), null, at.isAfter(now)));
    }
}
