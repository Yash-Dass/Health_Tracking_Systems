package com.group15.health_tracking_system.medication.plan;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Check every listed outcome against both the rendered form and the write service. */
class MedicationWorkflowTests extends MedicationTestSupport {
    static Stream<Arguments> decisions() {
        var out = new ArrayList<Arguments>();
        for (String phase : List.of("ACTIVE","SCHEDULED","HELD","QUEUED","RESUMING","STOPPED","ENDED")) {
            var requests = new ArrayList<>(List.of("NONE"));
            if (!Set.of("STOPPED","ENDED").contains(phase)) requests.add("ASK_STOP");
            if (phase.equals("ACTIVE")) requests.addAll(List.of("TIMES","EXPIRED"));
            for (String request : requests)
                for (boolean concern : List.of(false,true))
                    for (String action : List.of("KEEP","ACCEPT","REPLACE","HOLD","RESUME","STOP","FOLLOW_UP"))
                        out.add(Arguments.of(phase,request,concern,action));
        }
        return out.stream();
    }

    void setupPhase(String phase) {
        as(provider);
        var c=order();
        var r=db.versions(c).getFirst();
        r.effectiveAt=db.now().minusSeconds(3660);
        if (phase.equals("SCHEDULED")) r.effectiveAt=db.now().plusSeconds(7200);
        if (phase.equals("ENDED")) c.endAt=db.now().minusSeconds(120);
        if (phase.equals("HELD") || phase.equals("RESUMING")) doctors.decide(id,decision("HOLD",0,1));
        if (phase.equals("STOPPED")) doctors.decide(id,decision("STOP",0,1));
        if (phase.equals("RESUMING") || phase.equals("QUEUED")) {
            boolean resume=phase.equals("RESUMING");
            var cmd=newPlan();
            cmd.putAll(decision(resume ? "RESUME" : "REPLACE",resume?1:0,resume?2:1));
            cmd.put("from",LocalDate.now(ZoneOffset.UTC).plusDays(1)+"T13:45");
            doctors.decide(id,cmd);
        }
        as(patient);
    }

    @ParameterizedTest(name="{0}, {1}, priority={2}, outcome={3}")
    @MethodSource("decisions")
    void providerDecisionMatrix(String phase, String request, boolean concern, String action) throws Exception {
        setupPhase(phase);
        if (request.equals("ASK_STOP"))
            patients.submit(id,form("action","ASK_STOP","serial",""+order().serialNo,"reason","Example question"));
        if (request.equals("TIMES") || request.equals("EXPIRED")) {
            patients.submit(id,ask());
            if (request.equals("EXPIRED")) db.pending(order()).effectiveAt=db.now().minusSeconds(90);
        }
        if (concern) patients.submit(id,form("action","EVENT","event","SYMPTOMS"));
        as(provider);
        var before=views.chart(id,true,null,null);
        var allowed = switch (phase) {
            case "STOPPED","ENDED" -> concern ? Set.of("FOLLOW_UP") : Set.<String>of();
            default -> {
                var choices = new HashSet<>(List.of("STOP"));
                if (!request.equals("NONE") || concern) choices.add("KEEP");
                if (phase.equals("ACTIVE") || phase.equals("QUEUED")) choices.add("HOLD");
                if (phase.equals("ACTIVE")) choices.add("REPLACE");
                if (phase.equals("HELD") && request.equals("NONE")) choices.add("RESUME");
                if (request.equals("TIMES")) choices.add("ACCEPT");
                yield choices;
            }
        };
        var html=mvc.perform(get("/provider/medications/"+id).with(login(provider)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var options=Pattern.compile("<option[^>]*value=\""+action+"\"").matcher(html);
        assertEquals(allowed.contains(action),options.find(),"Rendered decision differs from allowed action");
        as(provider);
        var cmd=newPlan();
        cmd.putAll(decision(action,(int)order().serialNo,before.card().effective()));
        if (concern) cmd.put("reviewed","yes");
        if (before.card().pending()!=null) cmd.put("request",""+before.card().pending().getId());
        if (!allowed.contains(action)) {
            assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,cmd));
            assertEquals(before.updates().size(),views.chart(id,true,null,null).updates().size());
            return;
        }
        doctors.decide(id,cmd);
        as(patient);
        var after=views.chart(id,false,null,null);
        assertEquals(before.updates().size()+1,after.updates().size());
        assertEquals(action,after.updates().getFirst().getOperation());
        assertEquals(0,after.card().flags());
        assertNull(after.card().pending());
        if (action.equals("STOP")) assertEquals("STOPPED",after.card().phase());
        if (action.equals("HOLD")) assertEquals("HELD",after.card().phase());
        if (action.equals("RESUME")) assertEquals("ACTIVE",after.card().phase());
        if (action.equals("ACCEPT")) assertEquals("09:00,21:00",after.card().queued().timing.wallTimes);
        if (action.equals("KEEP") || action.equals("FOLLOW_UP")) assertEquals(before.history().size(),after.history().size());
    }

    /** Collect hidden controls from the actual Thymeleaf dose form, not a hand-built action. */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder doseFromChart(String path, String expected)
            throws Exception {
        var html=mvc.perform(get(path).with(login(patient))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var forms=Pattern.compile("(?s)<form\\b[^>]*>.*?</form>").matcher(html);
        while (forms.find()) {
            String tag=forms.group();
            if (!tag.contains("name=\"outcome\"")) continue;
            assertTrue(tag.contains(expected));
            assertTrue(tag.contains("action=\""+path+"\""));
            var req=post(path).with(login(patient)).with(csrf());
            var controls=Pattern.compile("<input[^>]*type=\"hidden\"[^>]*>").matcher(tag);
            while (controls.find()) {
                var attrs=Pattern.compile("(name|value)=\"([^\"]*)\"").matcher(controls.group());
                var values = new HashMap<String,String>();
                while (attrs.find()) values.put(attrs.group(1),attrs.group(2));
                if (!"_csrf".equals(values.get("name"))) req.param(values.get("name"),values.get("value"));
            }
            return req;
        }
        throw new AssertionError("No report form rendered");
    }

    static Stream<Arguments> corrections() {
        return Stream.of("FIXED","INTERVAL").flatMap(rule ->
                Stream.of("TAKEN","MISSED","SKIPPED").flatMap(first ->
                        Stream.of("TAKEN","MISSED","SKIPPED").map(second->Arguments.of(rule,first,second))));
    }

    @ParameterizedTest
    @MethodSource("corrections")
    void submitRenderedReportAndCorrection(String kind,String initial,String corrected) throws Exception {
        var c=order();
        var r=db.versions(c).getFirst();
        c.zone="Pacific/Fiji";
        var time=db.now().atZone(ZoneId.of(c.zone)).withSecond(0);
        r.effectiveAt=time.toInstant();
        r.timing=Timing.read(new PlanInput(Map.of("kind",kind,"times",time.toLocalTime().toString(),
                "minutes","2","unit","HOURS")));
        as(patient);
        String path="/medications/"+id;
        var req=doseFromChart(path,"Save report").param("outcome",initial);
        if (initial.equals("TAKEN")) req.param("actual",time.toLocalDateTime().toString());
        var result=mvc.perform(req).andExpect(status().is3xxRedirection()).andReturn();
        assertTrue(result.getResponse().getRedirectedUrl().endsWith("#schedule"));
        assertNotNull(result.getFlashMap().get("doseSaved"));
        var revised=doseFromChart(path,"Save correction").param("outcome",corrected).param("reason","Confirmed correction");
        mvc.perform(revised).andExpect(status().is3xxRedirection());
        as(patient);
        var view=views.chart(id,false,time.toLocalDate(),time.toLocalDate());
        assertEquals(2,view.logs().size());
        var report=view.logs().getFirst();
        assertEquals(corrected,report.getOutcome());
        assertEquals(initial,view.logs().getLast().getOutcome());
        assertEquals(view.logs().getLast().getId(),report.getReplacesId());
        assertEquals("Confirmed correction",report.getReason());
        assertEquals(2,report.getSequence());
        assertEquals(patient.getId(),report.getReporter().getId());
        assertEquals(1,report.getRevision());
        assertEquals(time.toInstant(),report.getDueAt());
        assertEquals(1,view.counts().due());
        assertEquals(0,view.counts().unknown());
        assertEquals(0,order().confirmed);
        assertTrue(view.card().reminders().isEmpty());
    }

    static Stream<Arguments> patientStates() {
        var rows=new ArrayList<Arguments>();
        for (String phase : List.of("ACTIVE","SCHEDULED","HELD","QUEUED","RESUMING","STOPPED","ENDED"))
            for (String rule : List.of("FIXED","INTERVAL","CONDITION"))
                for (String condition : List.of("NORMAL","STOP_REPORTED","DETACHED"))
                    for (String action : List.of("ASK_STOP","TIMES","TRACK","EVENT"))
                        rows.add(Arguments.of(phase,rule,condition,action));
        return rows.stream();
    }

    @ParameterizedTest(name="{0}, {1}, {2}, {3}")
    @MethodSource("patientStates")
    void patientActionMatrix(String phase,String rule,String condition,String action) throws Exception {
        setupPhase(phase);
        var r=db.versions(order()).getFirst();
        r.timing=Timing.read(new PlanInput(Map.of("kind",rule,"times","10:15","minutes","120",
                "trigger","Example","match","ALL")));
        as(patient);
        if (condition.equals("STOP_REPORTED")) patients.submit(id,form("action","EVENT","event","STOPPED"));
        if (condition.equals("DETACHED")) consent.revokeConsent(patient.getId(),provider.getId());
        as(patient);
        var card=views.chart(id,false,null,null).card();
        boolean open=!List.of("STOPPED","ENDED").contains(phase);
        boolean asking=condition.equals("NORMAL") && open;
        boolean timed=!rule.equals("CONDITION");
        boolean valid=switch(action) {
            case "ASK_STOP" -> asking;
            case "TIMES" -> asking && timed && phase.equals("ACTIVE");
            case "TRACK" -> !condition.equals("STOP_REPORTED") && timed
                    && List.of("SCHEDULED","ACTIVE","QUEUED").contains(phase);
            case "EVENT" -> true;
            default -> false;
        };
        String path="/medications/"+id;
        String html=mvc.perform(get(path).with(login(patient))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(valid,html.contains("value=\""+action+"\""),"Action visibility");
        var cmd=action.equals("TIMES") ? ask() : form("action",action,"event","EXTRA","reason","Example");
        cmd.put("serial",""+card.course().serialNo);
        cmd.put("version",""+card.version().number);
        var req=post(path).with(login(patient)).with(csrf());
        cmd.forEach(req::param);
        mvc.perform(req).andExpect(valid ? status().is3xxRedirection() : status().isConflict());
        as(patient);
        var after=views.chart(id,false,null,null);
        if (action.equals("TRACK")) assertEquals(valid,after.card().isTracking());
        if (action.equals("EVENT")) assertEquals("Extra dose",after.events().getFirst().getLabel());
        if (action.equals("ASK_STOP") || action.equals("TIMES")) assertEquals(valid,after.card().pending()!=null);
        assertEquals(0,after.logs().size());
    }
}
