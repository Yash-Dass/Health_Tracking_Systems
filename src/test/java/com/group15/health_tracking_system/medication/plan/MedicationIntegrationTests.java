package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.*;
import com.group15.health_tracking_system.consent.entity.Consent;
import com.group15.health_tracking_system.consent.service.ConsentService;
import com.group15.health_tracking_system.medication.entity.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

@SpringBootTest
@Transactional
class MedicationIntegrationTests {
    @Autowired RxStore db;
    @Autowired MedicationAccess access;
    @Autowired PatientPlans patients;
    @Autowired ProviderPlans doctors;
    @Autowired MedicationViews views;
    @Autowired ConsentService consent;
    @Autowired WebApplicationContext web;
    User admin, patient, other, provider, cover;
    MockMvc mvc;
    long id;

    User person(String name, Role role) {
        var u = new User(name,"Example",name+"@example.test","disabled-test-login",role);
        db.em.persist(u);
        return u;
    }

    User reviewer(String name) {
        var u = person(name,Role.PROVIDER);
        var v = new ProviderVerification();
        v.setProvider(u);
        v.setOriginalFileName("test.pdf");
        v.setFileType("application/pdf");
        v.setFilePath("mock");
        v.setStatus(VerificationStatus.VERIFIED);
        db.em.persist(v);
        db.em.persist(new Consent(patient,u));
        db.em.flush();
        as(admin);
        access.permission(u.getId(),true);
        return u;
    }

    void as(User who) {
        db.em.flush();
        db.em.clear();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                who.getEmail(),"unused",List.of(new SimpleGrantedAuthority("ROLE_"+who.getRole()))));
    }

    Map<String,String> form(String... fields) {
        var m = new HashMap<String,String>();
        m.put("token",UUID.randomUUID().toString());
        for (int i=0;i<fields.length;i+=2) m.put(fields[i],fields[i+1]);
        return m;
    }

    Map<String,String> newPlan() {
        return form("medicine","Test medicine","dose","1 unit","route","Example",
                "instructions","Synthetic test only","kind","FIXED","times","08:00,20:00","zone","UTC");
    }

    Map<String,String> ask() {
        return form("action","TIMES","serial","0","reason","Timing",
                "from",LocalDate.now(ZoneOffset.UTC).plusDays(2)+"T00:00","kind","FIXED","times","09:00,21:00");
    }

    Map<String,String> decision(String action, int serial, int version) {
        return form("action",action,"reason","Reviewed","instructions","Example only",
                "serial",""+serial,"effectiveVersion",""+version);
    }

    RxOrder order() { return db.em.find(RxOrder.class,id); }

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(web).apply(springSecurity()).build();
        admin = person("adminrx",Role.ADMIN);
        patient = person("patientrx",Role.PATIENT);
        other = person("otherrx",Role.PATIENT);
        provider = reviewer("primaryrx");
        cover = reviewer("coverrx");
        as(provider);
        id = doctors.issue(patient.getId(),newPlan());
        as(patient);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void acceptedProposalIsFutureAndRetryIsIdempotent() {
        var input = ask();
        patients.submit(id,input);
        patients.submit(id,input);
        var request = db.pending(order());
        assertEquals(1,order().revision);
        as(provider);
        var d = decision("ACCEPT",1,1);
        d.put("request",request.getId().toString());
        doctors.decide(id,d);
        doctors.decide(id,d);
        as(patient);
        var chart = views.chart(id,false,null,null);
        assertEquals(1,chart.card().effective());
        assertEquals("09:00,21:00",chart.card().queued().timing.wallTimes);
        assertEquals(2,chart.updates().size());
        assertNull(chart.card().pending());
        assertEquals("RESOLVED",chart.requests().getFirst().state);
        assertEquals(2,chart.card().unread());
    }

    @Test void reportStopBlocksStaleApprovalAndRequiresIndependentReconfirmation() {
        patients.submit(id,ask());
        var q = db.pending(order());
        patients.submit(id,form("action","EVENT","event","STOPPED"));
        as(provider);
        assertNull(db.pending(order()));
        var stale = decision("ACCEPT",1,1);
        stale.put("request",q.getId().toString());
        assertThrows(PlanInput.Invalid.class,()-> doctors.decide(id,stale));
        var keep = decision("KEEP",2,1);
        keep.put("reviewed","yes");
        doctors.decide(id,keep);
        as(patient);
        assertTrue(order().stopReported);
        assertEquals(0,order().confirmed);
        patients.submit(id,form("action","TRACK","version","1","serial","3"));
        assertFalse(order().stopReported);
        assertEquals(1,order().confirmed);
    }

    @Test void revocationCancelsRequestsAndPreservesSafetyReports() {
        patients.submit(id,ask());
        consent.revokeConsent(patient.getId(),provider.getId());
        as(provider);
        assertThrows(AccessDeniedException.class,()-> views.chart(id,true,null,null));
        as(patient);
        assertNull(db.pending(order()));
        assertTrue(order().detached);
        patients.submit(id,form("action","EVENT","event","EXTRA"));
        patients.submit(id,form("action","REASSIGN","provider",cover.getId().toString(),"serial","3"));
        as(cover);
        assertEquals(1,views.chart(id,true,null,null).card().flags());
    }

    @Test void overlappingReviewerOnlySeesEscalatedFollowUp() {
        patients.submit(id,form("action","COVER","provider",cover.getId().toString(),"serial","0"));
        as(cover);
        assertThrows(AccessDeniedException.class,()->views.chart(id,true,null,null));
        as(patient);
        patients.submit(id,form("action","EVENT","event","SYMPTOMS"));
        as(cover);
        assertEquals(1,views.dashboard(true).cards().size());
        var keep = decision("KEEP",2,1);
        keep.put("reviewed","yes");
        doctors.decide(id,keep);
        assertEquals(0,views.dashboard(true).cards().size());
    }

    @Test void replaceThenWithdrawAndKeepSignedPlan() {
        patients.submit(id,ask());
        long requestId = db.pending(order()).getId();
        var stop = form("action","ASK_STOP","serial","1","reason","Question");
        assertThrows(PlanInput.Invalid.class,()-> patients.submit(id,stop));
        stop.put("replace",""+requestId);
        patients.submit(id,stop);
        patients.submit(id,form("action","WITHDRAW","request",db.pending(order()).getId().toString()));
        assertNull(db.pending(order()));
        assertEquals(1,order().revision);
    }

    @Test void logCorrectionAndReminderAreBoundToTheSameOccurrence() {
        var first = db.versions(order()).getFirst();
        var due = db.now().minusSeconds(20);
        first.timing = Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","420","from","set")));
        first.effectiveAt = due;
        as(patient);
        patients.submit(id,form("action","TRACK","version","1","serial","0"));
        db.em.flush();
        MedicationJobs.queue(db,id,db.now());
        MedicationJobs.deliver(db,id,db.now());
        assertEquals(1,views.dashboard(false).cards().getFirst().reminders().size());
        var cmd = form("action","DOSE","due",due.toString().replace("Z",""),"version","1","outcome","MISSED");
        patients.submit(id,cmd);
        var date = due.atZone(ZoneOffset.UTC).toLocalDate();
        var initial = views.chart(id,false,date,date);
        assertEquals(1,initial.counts().missed());
        assertTrue(initial.card().reminders().isEmpty());
        cmd.put("token",UUID.randomUUID().toString());
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,cmd));
        cmd.put("replaces",initial.logs().getFirst().getId().toString());
        cmd.put("outcome","TAKEN");
        cmd.put("reason","Corrected entry");
        patients.submit(id,cmd);
        var chart = views.chart(id,false,date,date);
        assertEquals(2,chart.logs().size());
        assertEquals(1,chart.counts().taken());
        assertEquals(0,chart.counts().missed());
        assertNull(chart.logs().getFirst().actualAt);
    }

    @Test void providerCannotIssueAfterPermissionRemoved() {
        as(admin);
        access.permission(provider.getId(),false);
        as(provider);
        assertThrows(AccessDeniedException.class,()-> doctors.issue(patient.getId(),newPlan()));
        assertFalse(views.dashboard(true).permitted());
    }

    @Test void holdResumeStopIsTerminal() {
        as(provider);
        doctors.decide(id,decision("HOLD",0,1));
        assertEquals("HELD",views.chart(id,true,null,null).card().phase());
        var resume = newPlan();
        resume.putAll(decision("RESUME",1,2));
        doctors.decide(id,resume);
        doctors.decide(id,decision("STOP",2,3));
        assertEquals("STOPPED",views.chart(id,true,null,null).card().phase());
        assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,decision("RESUME",3,4)));
    }

    @Test void draftNeverCreatesAnOrder() {
        as(provider);
        long draft = doctors.saveDraft(patient.getId(),Map.of("medicine","Draft item"));
        as(patient);
        assertEquals(1,views.dashboard(false).cards().size());
        as(provider);
        var e = views.editor(patient.getId(),draft);
        assertEquals("Draft item",e.fields().get("medicine"));
        var values = newPlan();
        values.put("draft",""+draft);
        values.put("draftVersion",""+e.draft().lockVersion);
        values.put("overlap","yes");
        // A browser cannot supply missing fields at signing time. Save the edited draft first.
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),values));
        assertEquals(draft,doctors.saveDraft(patient.getId(),values));
        as(provider);
        var revised = views.editor(patient.getId(),draft);
        values.put("draftVersion",""+revised.draft().getLockVersion());
        values.put("medicine","Tampered name");
        long second = doctors.issue(patient.getId(),values);
        assertEquals("Test medicine",views.chart(second,true,null,null).card().course().medicine);
        assertEquals(second,doctors.issue(patient.getId(),values));
        assertTrue(views.dashboard(true).drafts().isEmpty());
    }

    @Test void patientCannotTouchOtherUsersPlans() {
        as(other);
        assertThrows(AccessDeniedException.class,()-> patients.submit(id,form("action","MUTE")));
        assertThrows(AccessDeniedException.class,()-> views.chart(id,false,null,null));
        as(cover);
        assertThrows(AccessDeniedException.class,()-> doctors.decide(id,decision("STOP",0,1)));
    }

    private org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.UserRequestPostProcessor login(User u) {
        return user(u.getEmail()).roles(u.getRole().name());
    }

    @Test void rendersAllRolesAndEnforcesRouteAndCsrfChecks() throws Exception {
        mvc.perform(get("/medication-dashboard").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Test medicine")));
        mvc.perform(get("/medications/"+id).with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Confirm tracking")));
        mvc.perform(get("/medications/"+id).with(login(other))).andExpect(status().isForbidden());
        mvc.perform(get("/provider/medications").with(login(patient))).andExpect(status().isForbidden());
        mvc.perform(get("/provider/medications").with(login(provider))).andExpect(status().isOk());
        mvc.perform(get("/provider/medications/"+id).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Sign decision")));
        mvc.perform(get("/provider/medications/new/"+patient.getId()).with(login(provider))).andExpect(status().isOk());
        mvc.perform(get("/admin/medication-permissions").with(login(admin))).andExpect(status().isOk());
        mvc.perform(post("/medications/"+id).with(login(patient)).param("action","MUTE")).andExpect(status().isForbidden());
        mvc.perform(post("/medications/"+id).with(login(patient)).with(csrf()).param("action","MUTE")
                .param("token",UUID.randomUUID().toString())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/provider/medications/"+id).with(login(provider)).with(csrf())
                .param("action","KEEP")).andExpect(status().isConflict());
        var req = post("/provider/medications/new/"+patient.getId()).with(login(provider)).with(csrf());
        newPlan().forEach(req::param);
        String reviewUrl = mvc.perform(req).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertNotNull(reviewUrl);
        mvc.perform(get(reviewUrl).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Review plan")));
    }

    @Test void rendersRequestsEventsDoseFormsAndLegacyWithoutCrossPatientData() throws Exception {
        var a = new Medication("Legacy example","1 unit","Historic",db.em.find(User.class,patient.getId()));
        db.em.persist(a);
        var b = new Medication("Private example","1 unit","Historic",db.em.find(User.class,other.getId()));
        db.em.persist(b);
        var s = new MedicationSchedule(LocalTime.NOON,24,LocalDate.now(),null,a);
        db.em.persist(s);
        var d = new DoseRecord();
        d.setMedication(a);
        d.setDoseDate(LocalDate.now());
        d.setScheduledTime(LocalTime.NOON);
        d.setStatus(DoseStatus.TAKEN);
        db.em.persist(d);
        db.versions(order()).getFirst().effectiveAt = db.now().minus(Duration.ofDays(2));
        as(patient);
        patients.submit(id,ask());
        patients.submit(id,form("action","EVENT","event","SYMPTOMS","detail","<em>Example</em>"));
        mvc.perform(get("/medications/archive").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Legacy example")))
                .andExpect(content().string(not(containsString("Private example"))))
                .andExpect(content().string(containsString("Unlinked report")));
        String date = LocalDate.now(ZoneOffset.UTC).minusDays(1).toString();
        mvc.perform(get("/medications/"+id).param("from",date).with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Withdraw request")))
                .andExpect(content().string(containsString("Log dose")))
                .andExpect(content().string(containsString("&lt;em&gt;Example&lt;/em&gt;")));
        mvc.perform(get("/provider/medications/"+id).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Accept exact proposed times")));
    }

    @Test void readReceiptDoesNotTurnTrackingOnOrLogADose() {
        var entry = views.chart(id,false,null,null).updates().getFirst();
        patients.submit(id,form("action","MARK_READ","entry",entry.getId().toString()));
        var chart = views.chart(id,false,null,null);
        assertEquals(0,chart.card().unread());
        assertFalse(chart.card().isTracking());
        assertTrue(chart.logs().isEmpty());
    }

    @Test void queuedRemindersAreCancelledWhenPatientReportsStopping() {
        var first = db.versions(order()).getFirst();
        var due = db.now().plusSeconds(80);
        first.timing = Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","60","from","set")));
        first.effectiveAt = due;
        as(patient);
        patients.submit(id,form("action","TRACK","version","1","serial","0"));
        MedicationJobs.queue(db,id,db.now());
        assertEquals(1L,db.one(Long.class,"select count(r) from RxReminder r where r.course=?1",order()));
        patients.submit(id,form("action","EVENT","event","STOPPED"));
        as(patient);
        MedicationJobs.deliver(db,id,due);
        assertTrue(views.reminders().isEmpty());
        assertEquals("CANCELLED",db.one(RxReminder.class,"from RxReminder where course=?1",order()).delivery);
    }

    @Test void retryWithNewPayloadIsRejectedAndChangesNothing() {
        var cmd = form("action","EVENT","event","PRIOR");
        patients.submit(id,cmd);
        cmd.put("event","STOPPED");
        assertThrows(PlanInput.Invalid.class,()-> patients.submit(id,cmd));
        assertFalse(order().stopReported);
        assertEquals(1,views.chart(id,false,null,null).events().size());
    }

    @Test void alreadyPassedProposalAndFutureDoseCannotBeApplied() {
        var input = ask();
        input.put("from",LocalDate.now(ZoneOffset.UTC).minusDays(1)+"T00:00");
        assertThrows(PlanInput.Invalid.class,()-> patients.submit(id,input));
        assertNull(db.pending(order()));
        var tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1)+"T08:00";
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,form("action","DOSE","version","1",
                "outcome","TAKEN","due",tomorrow)));
    }

    @Test void paginationAndUpdatedViewsRender() throws Exception {
        var r = db.versions(order()).getFirst();
        r.effectiveAt = db.now().minus(Duration.ofDays(1));
        r.timing = Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","30","from","set")));
        as(patient);
        var date = LocalDate.now(ZoneOffset.UTC).toString();
        mvc.perform(get("/medications/"+id).param("from",date).param("page","2").with(login(patient)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Page 2 of 2")));
        mvc.perform(get("/medications/reminders").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string("[]"));
        mvc.perform(get("/medications/reminders").with(login(provider))).andExpect(status().isForbidden());
        as(patient);
        consent.revokeConsent(patient.getId(),provider.getId());
        mvc.perform(get("/medications/"+id).with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("ACCESS_ENDED")));
    }

    @Test void providerCannotDecideWithoutReviewingOutstandingConcern() {
        patients.submit(id,form("action","EVENT","event","EXTRA","detail","Example"));
        as(provider);
        assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,decision("HOLD",1,1)));
        assertEquals(1,db.versions(order()).size());
        assertEquals(1,db.openEvents(order()).size());
    }

    @Test void reviewKeepsPrivateDraftAndIssueRedirectsToVisibleOrder() throws Exception {
        String base = "/provider/medications";
        var postReview = post(base+"/new/"+patient.getId()).with(login(provider)).with(csrf());
        var fields = newPlan();
        fields.put("medicine","Scheduled example");
        fields.put("from",LocalDate.now(ZoneOffset.UTC).plusDays(2)+"T08:00");
        fields.forEach(postReview::param);
        var url = mvc.perform(postReview).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertNotNull(url);
        mvc.perform(get(url).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Private draft saved")));
        mvc.perform(get(base).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Private drafts (1)")))
                .andExpect(content().string(containsString("Scheduled example")));
        mvc.perform(get("/medications").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Scheduled example"))));
        as(provider);
        var draft = views.dashboard(true).drafts().getFirst();
        var input = form("draft",""+draft.getId(),"draftVersion",""+draft.getLockVersion());
        var issue = post(base+"/issue/"+patient.getId()).with(login(provider)).with(csrf());
        input.forEach(issue::param);
        var result = mvc.perform(issue).andExpect(redirectedUrl(base)).andReturn();
        var issued = (Long) result.getFlashMap().get("issuedId");
        assertNotNull(issued);
        assertNotEquals(id,issued.longValue());
        mvc.perform(get(base).with(login(provider)).flashAttrs(result.getFlashMap()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("View issued plan")))
                .andExpect(content().string(containsString("Plan #"+issued+" issued")))
                .andExpect(content().string(containsString("Issued plans (2)")))
                .andExpect(content().string(not(containsString("Private drafts"))));
        mvc.perform(get(base).with(login(provider)).param("view","scheduled").param("patient",""+patient.getId()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Scheduled example")))
                .andExpect(content().string(not(containsString("Test medicine"))));
        mvc.perform(get("/medications").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Scheduled example")));
        as(provider);
        assertEquals(issued.longValue(),doctors.issue(patient.getId(),input));
        assertEquals(2,views.dashboard(true).cards().size());
    }

    @Test void providerListDistinguishesNoOrdersFromEmptyFiltersAndChecksPatientAccess() throws Exception {
        String base = "/provider/medications";
        mvc.perform(get(base).with(login(cover))).andExpect(status().isOk())
                .andExpect(content().string(containsString("No issued plans here")))
                .andExpect(content().string(not(containsString("No plans match"))))
                .andExpect(content().string(not(containsString("Test medicine"))));
        mvc.perform(get(base).with(login(provider)).param("view","held")).andExpect(status().isOk())
                .andExpect(content().string(containsString("No plans match this filter")))
                .andExpect(content().string(not(containsString("No issued plans here"))));
        mvc.perform(get(base).with(login(provider)).param("view","all")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Test medicine")));
        mvc.perform(get(base).with(login(provider)).param("patient",""+other.getId()))
                .andExpect(status().isForbidden());
    }

    @Test void outdatedReviewCannotIssueAnEditedOrClosedDraft() {
        as(provider);
        var fields = newPlan();
        fields.put("medicine","Original draft");
        long draft = doctors.saveDraft(patient.getId(),fields);
        as(provider);
        var original = views.editor(patient.getId(),draft).draft();
        var oldForm = form("draft",""+draft,"draftVersion",""+original.getLockVersion());
        fields.putAll(oldForm);
        fields.put("medicine","Revised draft");
        doctors.saveDraft(patient.getId(),fields);
        as(provider);
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),oldForm));
        assertEquals(1,views.dashboard(true).cards().size());
        var revised = views.editor(patient.getId(),draft).draft();
        var newForm = form("draft",""+draft,"draftVersion",""+revised.getLockVersion());
        doctors.issue(patient.getId(),newForm);
        as(provider);
        newForm.put("token",UUID.randomUUID().toString());
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),newForm));
        assertEquals(2,views.dashboard(true).cards().size());
    }

    @Test void revokedConsentShowsGenericAccessHintWithoutChartOrDraftDetails() throws Exception {
        as(provider);
        doctors.saveDraft(patient.getId(),Map.of("medicine","Confidential draft"));
        as(patient);
        consent.revokeConsent(patient.getId(),provider.getId());
        as(provider);
        mvc.perform(get("/provider/medications").with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Previous plans are outside your current access")))
                .andExpect(content().string(not(containsString("Confidential draft"))))
                .andExpect(content().string(not(containsString("Test medicine"))))
                .andExpect(content().string(not(containsString(patient.getFullName()))));
        mvc.perform(get("/provider/medications").param("patient",""+patient.getId()).with(login(provider)))
                .andExpect(status().isForbidden());
    }
}
