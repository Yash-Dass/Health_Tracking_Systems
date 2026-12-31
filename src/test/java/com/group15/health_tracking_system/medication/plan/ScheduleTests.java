package com.group15.health_tracking_system.medication.plan;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScheduleTests {
    final RxOrder course = new RxOrder();
    final Instant start = Instant.parse("2027-01-10T12:00:00Z");

    ScheduleTests() { course.zone = "Pacific/Fiji"; }

    RxRevision version(int seq, String phase, Instant at, String times) {
        var r = new RxRevision();
        r.phase = phase;
        r.number = seq;
        r.effectiveAt = at;
        if (times != null) r.timing = Timing.read(new PlanInput(Map.of("kind","FIXED","times",times)));
        return r;
    }

    Schedule.Window run(List<RxRevision> h, List<RxDose> reports) {
        return Schedule.between(course,h,reports,start,start.plusSeconds(172800),start.plusSeconds(100000));
    }

    @Test void boundaryKeepsMondayAndReplacesTuesday() {
        var a = version(1,"ACTIVE",start,"08:00,20:00");
        var b = version(2,"ACTIVE",start.plusSeconds(86400),"09:00,21:00");
        var slots = run(List.of(a,b),List.of()).slots();
        assertEquals(List.of(1,1,2,2),slots.stream().map(Schedule.Slot::version).toList());
        assertEquals(start.plusSeconds(33*3600),slots.get(2).due());
        var counts = Schedule.counts(slots);
        assertEquals(2,counts.unknown());
        assertEquals(0,counts.missed());
        assertEquals("0%",counts.coverage());
    }

    @Test void intervalDoesNotResetAtMidnight() {
        var r = version(1,"ACTIVE",start.plusSeconds(22*3600),null);
        r.timing = Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","420","from","specified")));
        assertEquals(List.of(22L,29L,36L,43L),run(List.of(r),List.of()).slots().stream()
                .map(s -> Duration.between(start,s.due()).toHours()).toList());
    }

    @Test void heldGapAndExclusiveEnd() {
        var a = version(1,"ACTIVE",start,"08:00,20:00");
        var b = version(2,"HELD",start.plusSeconds(9*3600),null);
        var c = version(3,"ACTIVE",start.plusSeconds(30*3600),"08:00,20:00");
        course.endAt = start.plusSeconds(44*3600);
        assertEquals(List.of(1,3),run(List.of(a,b,c),List.of()).slots().stream().map(Schedule.Slot::version).toList());
        assertEquals("ENDED",Schedule.phase(course,List.of(a,b),course.endAt));
    }

    @Test void stopCancelsQueuedRevisionButPreservesCommittedSlot() {
        var a = version(1,"ACTIVE",start,"08:00,20:00");
        var b = version(2,"ACTIVE",start.plusSeconds(86400),"09:00,21:00");
        var stop = version(3,"STOPPED",start.plusSeconds(8*3600),null);
        var d = new RxDose();
        d.revision = 1;
        d.dueAt = stop.effectiveAt;
        d.outcome = "TAKEN";
        var slots = run(List.of(a,b,stop),List.of(d)).slots();
        assertEquals(1,slots.size());
        assertEquals(1,slots.getFirst().version());
        assertEquals("100%",Schedule.counts(slots).takenRate());
        assertEquals("STOPPED",Schedule.phase(course,List.of(a,b,stop),b.effectiveAt));
    }

    @Test void ambiguousAndMissingTimesNeedReview() {
        course.zone = "America/New_York";
        for (var value : List.of("2027-03-14T02:30","2027-11-07T01:30")) {
            var in = new PlanInput(Map.of("from",value));
            assertThrows(PlanInput.Invalid.class, () -> in.time("from",ZoneId.of(course.zone)));
            var at = LocalDateTime.parse(value).toLocalDate().atStartOfDay(ZoneId.of(course.zone)).toInstant();
            var version = version(1,"ACTIVE",at,value.substring(11));
            var win = Schedule.between(course,List.of(version),List.of(),at,at.plusSeconds(72000),at);
            assertEquals(1,win.exceptions().size());
            assertTrue(win.slots().isEmpty());
        }
    }

    @Test void conditionOnlyAndInvalidTimes() {
        var a = version(1,"ACTIVE",start,null);
        a.timing = Timing.read(new PlanInput(Map.of("kind","CONDITION","trigger","example","match","ANY")));
        assertEquals("N/A",Schedule.counts(run(List.of(a),List.of()).slots()).coverage());
        assertThrows(PlanInput.Invalid.class,() -> version(2,"ACTIVE",start,"09:00,09:00"));
        assertThrows(PlanInput.Invalid.class,() -> version(2,"ACTIVE",start,"25:61"));
        assertThrows(PlanInput.Invalid.class,() -> Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","0"))));
    }
}
