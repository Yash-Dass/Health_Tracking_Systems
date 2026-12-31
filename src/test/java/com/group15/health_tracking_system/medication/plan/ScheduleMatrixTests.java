package com.group15.health_tracking_system.medication.plan;

import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.junit.jupiter.api.Assertions.*;

class ScheduleMatrixTests {
    static final List<String> RULES = List.of("FIXED","INTERVAL","CONDITION");
    static Stream<Arguments> scenarios() {
        var samples = new ArrayList<Arguments>();
        for (String zone : List.of("Pacific/Fiji","UTC","Asia/Kathmandu","America/New_York","Australia/Lord_Howe"))
            for (String day : List.of("2026-12-31","2027-03-14","2027-11-07","2027-04-04","2028-02-29"))
                for (String original : RULES)
                    for (String change : List.of("FIXED","INTERVAL","CONDITION","HELD","STOPPED","RESUME","CANCEL"))
                        samples.add(Arguments.of(zone,LocalDate.parse(day),original,change));
        return samples.stream();
    }

    private RxRevision version(int number, Instant at, String kind) {
        var v=new RxRevision();
        v.number=number;
        v.effectiveAt=at;
        v.phase=RULES.contains(kind) ? "ACTIVE" : kind;
        if (RULES.contains(kind)) v.timing=Timing.read(new PlanInput(Map.of(
                "kind",kind,"times","01:30, 02:30, 09:00, 21:00","minutes","7","unit","HOURS",
                "trigger","Test description","match","ANY")));
        return v;
    }

    @ParameterizedTest(name="{0} {1} {2} → {3}")
    @MethodSource("scenarios")
    void nearestAgreesWithWholeCourseAndSplitDayWindows(String name,LocalDate date,String first,String change) {
        var zone=ZoneId.of(name);
        var order=new RxOrder();
        order.zone=name;
        var anchor=date.minusDays(2).atTime(16,29).atZone(zone).toInstant();
        var split=date.atTime(9,0).atZone(zone).toInstant();
        order.endAt=date.plusDays(3).atStartOfDay(zone).toInstant();
        var history=new ArrayList<RxRevision>();
        history.add(version(1,anchor,first));
        if ("RESUME".equals(change)) {
            history.add(version(2,split,"HELD"));
            history.add(version(3,split.plusSeconds(18000),"INTERVAL"));
        } else if ("CANCEL".equals(change)) {
            history.add(version(2,split.plusSeconds(14400),"INTERVAL"));
            history.add(version(3,split,"STOPPED"));
        } else history.add(version(2,split,change));
        var all=Schedule.between(order,history,List.of(),anchor,order.endAt,split).slots();
        var left=Schedule.between(order,history,List.of(),anchor,split,split).slots();
        var right=Schedule.between(order,history,List.of(),split,order.endAt,split).slots();
        assertEquals(all,Stream.concat(left.stream(),right.stream()).toList());
        assertEquals(all.size(),all.stream().map(Schedule.Slot::due).distinct().count());
        for (var slot : all) {
            var v=Schedule.at(history,slot.due());
            assertEquals("ACTIVE",v.phase);
            assertEquals(v.number,slot.version());
            assertTrue(slot.due().isBefore(order.endAt));
            if (v.timing.ruleKind.equals("INTERVAL"))
                assertEquals(0,Duration.between(v.effectiveAt,slot.due()).getSeconds()%(7*3600));
            else {
                var time=slot.due().atZone(zone).toLocalDateTime();
                assertEquals(1,zone.getRules().getValidOffsets(time).size());
                assertTrue(v.timing.wallTimes.contains(time.toLocalTime().toString()));
            }
        }
        for (Instant now : List.of(anchor.minusSeconds(1),anchor,split.minusSeconds(1),split,split.plusSeconds(1),
                split.plusSeconds(18000),order.endAt.minusSeconds(1),order.endAt,order.endAt.plusSeconds(1))) {
            var prev=all.stream().filter(s->!s.due().isAfter(now)).reduce((a,b)->b);
            var next=all.stream().filter(s->s.due().isAfter(now)).findFirst();
            assertEquals(prev.map(Schedule.Slot::due),Optional.ofNullable(Schedule.nearest(order,history,now,false)).map(Schedule.Slot::due));
            assertEquals(next.map(Schedule.Slot::due),Optional.ofNullable(Schedule.nearest(order,history,now,true)).map(Schedule.Slot::due));
        }
    }

    @Test void fijiAfternoonStartDoesNotInventAMorningSlot() {
        var c=new RxOrder();
        c.zone="Pacific/Fiji";
        var now=Instant.parse("2026-12-31T04:29:00Z");
        var first=version(1,now,"FIXED");
        first.timing=Timing.read(new PlanInput(Map.of("kind","FIXED","times","09:00, 21:00")));
        assertEquals("09:00,21:00",first.timing.wallTimes);
        var history=List.of(first);
        var firstDue=Instant.parse("2026-12-31T09:00:00Z");
        assertEquals(firstDue,Schedule.nearest(c,history,now,true).due());
        assertNull(Schedule.nearest(c,history,now,false));
        assertEquals(Instant.parse("2026-12-31T21:00:00Z"),Schedule.nearest(c,history,firstDue,true).due());
        c.endAt=firstDue;
        assertThrows(PlanInput.Invalid.class,()->Schedule.requireOccurrence(c,first));
        c.endAt=firstDue.plusSeconds(1);
        assertDoesNotThrow(()->Schedule.requireOccurrence(c,first));
    }

    @Test void inputBoundaries() {
        for (String text:List.of("09:00,",",","24:00","08:60","9:00","09:00, 09:00","20:61","10:00 am"))
            assertThrows(PlanInput.Invalid.class,()->Timing.read(new PlanInput(Map.of("kind","FIXED","times",text))));
        for (String text:List.of("-1","0","-5","8761","2.5","9223372036854775807","1e20"))
            assertThrows(PlanInput.Invalid.class,()->Timing.read(new PlanInput(Map.of("kind","INTERVAL","unit","HOURS","minutes",text))));
        for (var map:List.of(Map.of("kind","INTERVAL","unit","DAYS","minutes","1"),
                Map.of("kind","INTERVAL","minutes","525601"), Map.of("kind","UNKNOWN"),
                Map.of("kind","CONDITION","trigger","demo","match","OTHER"), Map.of("kind","CONDITION","trigger","  ")))
            assertThrows(PlanInput.Invalid.class,()->Timing.read(new PlanInput(map)));
        for (var text:List.of("invalid","2026-12-31T09:01:42.001","1899-12-31T23:59","9999-01-01T00:00"))
            assertThrows(PlanInput.Invalid.class,()->new PlanInput(Map.of("t",text)).time("t",ZoneOffset.UTC));
        assertEquals(525600,Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","8760","unit","HOURS"))).everyMinutes);
        assertThrows(PlanInput.Invalid.class,()->new PlanInput(Map.of("zone","+12:00")).zone());
        assertThrows(IllegalArgumentException.class,()->new MedicationDisplay("invalid"));
    }

    @Test void intervalUnitsAndInvalidLengthBoundaries() {
        assertEquals("Every 1 minute from the start time",Timing.read(new PlanInput(Map.of("kind","INTERVAL",
                "minutes","1","unit","MINUTES"))).getDescription());
        assertTrue(Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","1","unit","HOURS")))
                .getDescription().contains("1 hour (60 minutes)"));
        assertTrue(Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","2","unit","HOURS")))
                .getDescription().contains("2 hours (120 minutes)"));
        String times=java.util.stream.IntStream.rangeClosed(0,20).mapToObj(i->LocalTime.of(i,0).toString())
                .collect(java.util.stream.Collectors.joining(","));
        assertThrows(PlanInput.Invalid.class,()->Timing.read(new PlanInput(Map.of("kind","FIXED","times",times))));
        assertThrows(PlanInput.Invalid.class,()->new PlanInput(Map.of("medicine","x".repeat(151))).need("medicine",150));
    }

    @Test void historyRespectsReportBoundariesAndLatestCorrectionInEitherOrder() {
        var order=new RxOrder();
        order.zone="UTC";
        var start=Instant.parse("2026-12-31T09:00:00Z");
        var v=version(1,start,"INTERVAL");
        var items=new ArrayList<RxDose>();
        for (int n : List.of(-1,0,1,2)) {
            var dose=new RxDose();
            dose.dueAt=n<0 || n>1 ? start.plusSeconds(n) : start;
            dose.revision=1;
            dose.sequence=n;
            dose.outcome=n==1?"MISSED":"TAKEN";
            items.add(dose);
        }
        for (var list:List.of(items,items.reversed())) {
            var win=Schedule.between(order,List.of(v),list,start,start.plusSeconds(2),start);
            assertEquals(1,win.slots().size());
            assertEquals(1,Schedule.counts(win.slots()).missed());
        }
        items.get(2).outcome="BAD";
        var invalid=Schedule.between(order,List.of(v),items,start,start.plusSeconds(2),start);
        assertThrows(IllegalStateException.class,()->Schedule.counts(invalid.slots()));
    }
}
