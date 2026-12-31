package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MedicationRouteTests extends MedicationTestSupport {
    private org.springframework.test.web.servlet.ResultActions send(User actor,String path,Map<String,String> cmd) throws Exception {
        var req=post(path).with(login(actor)).with(csrf());
        cmd.forEach(req::param);
        return mvc.perform(req);
    }

    @Test void allRoleBoundariesAndWriteProtection() throws Exception {
        as(provider);
        var values=newPlan();
        values.put("medicine","Private example");
        long draft=doctors.saveDraft(patient.getId(),values);
        String fresh="/provider/medications/new/"+patient.getId();
        String review=fresh+"/review?draft="+draft;
        var read=Map.of(
            patient,List.of("/medication-dashboard","/medications","/medications/"+id,
                     "/medications/reminders","/medications/archive","/schedules","/dose-records","/adherence"),
            provider,List.of("/provider/medications","/provider/medications/"+id,fresh,review),
            admin,List.of("/admin/medication-permissions"));
        var write=Map.of(
            patient,List.of("/medications/"+id),
            provider,List.of(fresh,"/provider/medications/issue/"+patient.getId(),"/provider/medications/"+id),
            admin,List.of("/admin/medication-permissions/"+provider.getId()));
        for (var actor : List.of(patient,provider,admin)) {
            for (String path : read.get(actor)) {
                boolean legacy=List.of("/schedules","/dose-records","/adherence").contains(path);
                mvc.perform(get(path).with(login(actor))).andExpect(legacy ? status().is3xxRedirection() : status().isOk());
                mvc.perform(get(path).with(anonymous())).andExpect(status().is3xxRedirection());
                for (var stranger : read.keySet()) if (actor!=stranger)
                    mvc.perform(get(path).with(login(stranger))).andExpect(status().isForbidden());
            }
            for (String path : write.get(actor)) {
                mvc.perform(post(path).with(login(actor))).andExpect(status().isForbidden());
                mvc.perform(post(path).with(anonymous()).with(csrf())).andExpect(status().is3xxRedirection());
                for (var stranger : write.keySet()) if (actor!=stranger)
                    mvc.perform(post(path).with(csrf()).with(login(stranger))).andExpect(status().isForbidden());
            }
        }
        mvc.perform(get(review).with(login(cover))).andExpect(status().isForbidden());
        mvc.perform(get(fresh+"?draft="+draft).with(login(cover))).andExpect(status().isForbidden());
        mvc.perform(get("/medications/"+id+"?from=invalid").with(login(patient))).andExpect(status().isBadRequest());
        mvc.perform(get("/medications/"+id+"?page=abc").with(login(patient))).andExpect(status().isBadRequest());
        mvc.perform(get(fresh+"/review").with(login(provider))).andExpect(status().isBadRequest());
        mvc.perform(get("/medications/"+id+"?from=2026-04-01&to=2026-05-02").with(login(patient)))
            .andExpect(status().isConflict());
        mvc.perform(get("/medications/"+id+"?from=2026-04-02&to=2026-04-01").with(login(patient)))
            .andExpect(status().isConflict());
        mvc.perform(get("/medications/"+id+"?from=2026-12-01&to=2026-12-31").with(login(patient)))
            .andExpect(status().isOk());
        mvc.perform(get("/provider/medications/99999999").with(login(provider))).andExpect(status().isForbidden());
    }

    @Test void eachFilterIncludesOnlyAuthorizedOrders() throws Exception {
        for (String filter:List.of("all","active","scheduled","held","review","closed","unread","unknown")) {
            boolean visible=Set.of("all","active","unknown","unread").contains(filter);
            mvc.perform(get("/medications").param("view",filter).with(login(patient)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(visible ? containsString("Test medicine"):not(containsString("Test medicine"))));
        }
        as(patient);
        patients.submit(id,ask());
        mvc.perform(get("/provider/medications?view=review").with(login(provider))).andExpect(status().isOk())
            .andExpect(content().string(containsString("Test medicine")));
        mvc.perform(get("/provider/medications?view=review").with(login(cover))).andExpect(status().isOk())
            .andExpect(content().string(not(containsString("Test medicine"))));
    }

    @Test void savedDraftExpiredStartAndNewTimeMustBeReviewed() throws Exception {
        String fresh="/provider/medications/new/"+patient.getId();
        String sign="/provider/medications/issue/"+patient.getId();
        var fields=newPlan();
        fields.put("medicine","Distinct item");
        fields.put("mode","draft");
        fields.put("from",LocalDate.now(ZoneOffset.UTC).minusDays(1)+"T09:00");
        send(provider,fresh,fields).andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("saved"));
        as(provider);
        var draft=views.dashboard(true).drafts().getFirst();
        assertEquals(provider.getId(),draft.getAuthor().getId());
        assertFalse(draft.getClosed());
        long key=draft.getId();
        mvc.perform(get(fresh+"/review?draft="+key).with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("selected start has passed")))
                .andExpect(content().string(containsString("Clear date and start when signed")));
        var cmd=form("draft",""+key,"draftVersion",""+draft.getLockVersion());
        send(provider,sign,cmd).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(fresh+"?draft="+key+"#timing")).andExpect(flash().attributeExists("validation"));
        as(provider);
        assertEquals(1,views.dashboard(true).cards().size());
        assertFalse(views.dashboard(true).drafts().getFirst().getClosed());
        send(provider,sign,newPlan()).andExpect(status().isConflict());
    }

    @Test void overlapGuardAndPriorCourseLink() {
        as(provider);
        var cmd=newPlan();
        assertTrue(doctors.preview(patient.getId(),cmd).overlap());
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),cmd));
        cmd.put("previous",""+id);
        cmd.put("overlap","yes");
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),cmd));
        doctors.decide(id,decision("STOP",0,1));
        assertFalse(doctors.preview(patient.getId(),cmd).overlap());
        long later=doctors.issue(patient.getId(),cmd);
        assertEquals(id,views.chart(later,true,null,null).card().course().getPrevious().getId());
        assertEquals(2,views.dashboard(true).cards().size());
        assertTrue(views.chart(id,true,null,null).card().isClosed());
        assertEquals(1,views.editor(patient.getId(),null).prior().size());
    }

    @Test void allPatientReportTypesAndFollowUp() throws Exception {
        String path="/medications/"+id;
        for (String event : List.of("SYMPTOMS","EXTRA","PRIOR","AS_NEEDED","MISSED","STOPPED")) {
            var cmd=form("action","EVENT","event",event,"detail","Synthetic event","occurred","2020-02-29T10:01");
            send(patient,path,cmd).andExpect(redirectedUrl(path+"#reports")).andExpect(flash().attributeExists("eventSaved"));
            send(patient,path,cmd).andExpect(status().is3xxRedirection());
        }
        as(patient);
        var view=views.chart(id,false,null,null);
        assertEquals(6,view.events().size());
        assertEquals(3,view.card().flags());
        assertEquals(0,view.logs().size());
        for (var e:view.events()) {
            assertNotNull(e.getLabel());
            assertEquals(id,e.getCourse().getId());
            assertNotNull(e.getKind());
        }
        var decision=decision("KEEP",6,1);
        decision.put("reviewed","yes");
        send(provider,"/provider/medications/"+id,decision).andExpect(redirectedUrl("/provider/medications"));
        mvc.perform(get(path).with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Reviewed by")));
        as(patient);
        assertTrue(views.chart(id,false,null,null).events().getFirst().getDecisionId()>0);
        send(patient,path,form("action","EVENT","event","SYMPTOMS","occurred","2099-02-14T10:01"))
                .andExpect(status().isConflict());
        send(patient,path,form("action","EVENT","event","UNKNOWN")).andExpect(status().isConflict());
        send(patient,path,form("action","BAD")).andExpect(status().isConflict());
    }

    @Test void backupRemovalAndReassignmentWithConcurrentOpenRequest() throws Exception {
        String path="/medications/"+id;
        send(patient,path,form("action","COVER","serial","0","provider",""+cover.getId())).andExpect(status().is3xxRedirection());
        send(patient,path,form("action","COVER","serial","1","provider","")).andExpect(status().is3xxRedirection());
        as(patient);
        assertNull(order().getCover());
        patients.submit(id,form("action","COVER","serial","2","provider",""+cover.getId()));
        var input=ask();
        input.put("serial","3");
        send(patient,path,input).andExpect(status().is3xxRedirection());
        as(patient);
        var pending=db.pending(order());
        assertEquals(id,pending.getCourse().getId());
        assertEquals(id,pending.getPendingFor());
        send(patient,path,form("action","REASSIGN","serial","4","provider",""+cover.getId()))
            .andExpect(status().is3xxRedirection());
        as(patient);
        assertNull(order().getCover());
        assertEquals(cover.getId(),order().getPrescriber().getId());
        assertNull(db.pending(order()));
        assertEquals("SUPERSEDED",views.chart(id,false,null,null).requests().getFirst().state);
        as(provider);
        assertThrows(AccessDeniedException.class,()->views.chart(id,true,null,null));
        as(cover);
        assertEquals(1,views.dashboard(true,patient.getId()).cards().size());
    }

    @Test void roleRecheckAndAdminPermissionRemoval() throws Exception {
        as(patient);
        patients.submit(id,form("action","COVER","serial","0","provider",""+cover.getId()));
        access.providerSuspended(cover);
        as(patient);
        assertNull(order().getCover());
        access.providerSuspended(provider);
        as(provider);
        assertFalse(views.dashboard(true).permitted());
        assertTrue(order().getDetached());
        mvc.perform(get("/provider/medications").with(login(provider))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Prescribing permission required")));
        send(admin,"/admin/medication-permissions/"+provider.getId(),Map.of("grant","true"))
                .andExpect(redirectedUrl("/admin/medication-permissions"));
        as(provider);
        var permission=db.one(RxPermission.class,"from RxPermission where provider=?1",provider);
        assertTrue(permission.getAllowed());
        assertEquals(admin.getId(),permission.getGrantedBy().getId());
        assertEquals(provider.getId(),permission.getProvider().getId());
        assertNotNull(permission.getChanged());
        assertTrue(views.dashboard(true).cards().isEmpty());
        as(patient);
        patients.submit(id,form("action","REASSIGN","serial",""+order().serialNo,"provider",""+provider.getId()));
        as(provider);
        assertEquals(1,views.dashboard(true).cards().size());
    }

    @Autowired MedicationJobs jobs;

    private RxReminder reminder() {
        return db.one(RxReminder.class,"from RxReminder where course=?1 order by dueAt",order());
    }

    private Instant intervalAt(long offset) {
        var due=db.now().plusSeconds(offset);
        var r=db.versions(order()).getFirst();
        r.effectiveAt=due;
        r.timing=Timing.read(new PlanInput(Map.of("kind","INTERVAL","unit","HOURS","minutes","2")));
        as(patient);
        patients.submit(id,form("action","TRACK","version","1","serial","0"));
        return due;
    }

    @Test void deliveryRetriesAndReadEndpointsUseOneReminderUntilDoseRecorded() throws Exception {
        var due=intervalAt(-2);
        jobs.scan();
        jobs.scan();
        as(patient);
        var r=reminder();
        assertNotNull(r);
        assertEquals(due,r.getDueAt());
        assertEquals(1,r.getRevision());
        assertEquals(1,r.getAttempts());
        assertEquals("DELIVERED",r.getDelivery());
        assertNotNull(r.getDeliveredAt());
        assertEquals(id,r.getCourse().getId());
        assertEquals(1,views.reminders().size());
        mvc.perform(get("/medications/reminders").with(login(patient)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Test medicine")));
        as(patient);
        patients.submit(id,form("action","DOSE","version","1","due",due.toString().replace("Z",""),"outcome","SKIPPED"));
        as(patient);
        jobs.scan();
        assertTrue(views.reminders().isEmpty());
        assertEquals("CANCELLED",reminder().getDelivery());
    }

    @Test void upcomingMuteAndReconfirmCannotSendTwice() {
        var due=intervalAt(90);
        MedicationJobs.queue(db,id,db.now());
        as(patient);
        assertEquals("QUEUED",reminder().getDelivery());
        patients.submit(id,form("action","MUTE"));
        as(patient);
        assertEquals("CANCELLED",reminder().getDelivery());
        patients.submit(id,form("action","TRACK","serial","0","version","1"));
        MedicationJobs.queue(db,id,db.now());
        as(patient);
        assertEquals("QUEUED",reminder().getDelivery());
        MedicationJobs.deliver(db,id,due);
        MedicationJobs.deliver(db,id,due.plusSeconds(1));
        assertEquals(1,reminder().getAttempts());
    }

    @ParameterizedTest
    @ValueSource(strings={"STOPPED","STALE","LATE","DISABLED","ENDED","UNCONFIRMED","SHIFTED"})
    void reminderWorkerRechecksTheCourseBeforeDelivery(String change) {
        var due=intervalAt(60);
        MedicationJobs.queue(db,id,db.now());
        as(patient);
        switch (change) {
            case "STOPPED" -> order().stopReported=true;
            case "STALE" -> order().confirmed=2;
            case "DISABLED" -> order().patient.setEnabled(false);
            case "ENDED" -> order().endAt=due;
            case "UNCONFIRMED" -> order().confirmed=0;
            case "SHIFTED" -> db.versions(order()).getFirst().effectiveAt=due.plusSeconds(30);
        }
        MedicationJobs.deliver(db,id,change.equals("LATE")?due.plusSeconds(60):due);
        as(patient);
        assertEquals("CANCELLED",reminder().getDelivery());
        assertNull(reminder().getDeliveredAt());
    }

    @Test void pendingQuestionIsClosedOnAutomaticEnd() {
        patients.submit(id,ask());
        var end=db.now().plusSeconds(10);
        order().endAt=end;
        MedicationJobs.queue(db,id,end);
        assertNull(db.pending(order()));
        assertEquals(0,order().confirmed);
    }

    @Test void doubleClickOnNewFormCannotCreateAnotherDraftOrReopenAnIssuedOne() {
        as(provider);
        var input=newPlan();
        input.put("medicine","Only one draft");
        var key=doctors.saveDraft(patient.getId(),input);
        as(provider);
        assertEquals(key,doctors.saveDraft(patient.getId(),input));
        assertEquals(1,views.dashboard(true).drafts().size());
        var draft=views.editor(patient.getId(),key).draft();
        var issue=form("draft",""+key,"draftVersion",""+draft.getLockVersion());
        var orderId=doctors.issue(patient.getId(),issue);
        as(provider);
        assertEquals(orderId,doctors.issue(patient.getId(),issue));
        assertThrows(PlanInput.Invalid.class,()->doctors.saveDraft(patient.getId(),input));
        assertTrue(views.dashboard(true).drafts().isEmpty());
        assertEquals(2,views.dashboard(true).cards().size());
    }

    @ParameterizedTest
    @ValueSource(strings={"future","wrong version","wrong due","future actual","skipped actual","bad outcome","foreign correction","missing token"})
    void noRecordOnInvalidDose(String issue) {
        var due=intervalAt(-60);
        var cmd=form("action","DOSE","version","1","outcome","TAKEN","due",due.toString().replace("Z",""));
        switch (issue) {
            case "future" -> cmd.put("due",due.plusSeconds(7200).toString().replace("Z",""));
            case "wrong version" -> cmd.put("version","2");
            case "wrong due" -> cmd.put("due",due.plusSeconds(2).toString().replace("Z",""));
            case "future actual" -> cmd.put("actual","2099-01-10T09:00");
            case "skipped actual" -> { cmd.put("outcome","SKIPPED"); cmd.put("actual","2020-01-10T09:00"); }
            case "bad outcome" -> cmd.put("outcome","UNKNOWN");
            case "foreign correction" -> cmd.put("replaces","123456");
            case "missing token" -> cmd.remove("token");
        }
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,cmd));
        assertEquals(0,db.reports(order(),due.minusSeconds(1),due.plusSeconds(8000)).size());
    }

    @Test void expiredOrderSupersedesPendingRequestWhilePatientRetainsHistory() {
        patients.submit(id,ask());
        order().endAt=db.now();
        as(patient);
        patients.submit(id,form("action","EVENT","event","PRIOR"));
        as(patient);
        assertNull(db.pending(order()));
        var chart=views.chart(id,false,null,null);
        assertEquals("SUPERSEDED",chart.requests().getFirst().getState());
        assertEquals(1,chart.events().size());
    }

    @Test void staleTrackingAndForeignReviewersCannotWrite() {
        for (var bad:List.of(
                form("action","TRACK","version","2","serial","0"),
                form("action","TRACK","version","1","serial","8"),
                form("action","WITHDRAW","request","1"),
                form("action","DOSE","version","1","outcome","TAKEN"),
                form("action","REASSIGN","serial","0","provider",""),
                form("action","REASSIGN","serial","0","provider",""+provider.getId()),
                form("action","COVER","serial","0","provider",""+provider.getId()),
                form("action","COVER","serial","44","provider",""+cover.getId()),
                form("action","ASK_STOP","serial","77","reason","Stale"))) {
            assertThrows(PlanInput.Invalid.class,()->patients.submit(id,bad));
        }
        for (String key:List.of("99999999",""+other.getId()))
            assertThrows(AccessDeniedException.class,()->patients.submit(id,form("action","REASSIGN","serial","0","provider",key)));
        assertThrows(AccessDeniedException.class,()->patients.submit(-1,form("action","MUTE")));
        assertThrows(AccessDeniedException.class,()->views.dashboard(true));
        assertThrows(IllegalArgumentException.class,()->new PatientPlans(db,access,0));
        assertThrows(IllegalArgumentException.class,()->new PatientPlans(db,access,721));
        assertNull(order().getCover());
        assertEquals(provider.getId(),order().getPrescriber().getId());
        assertEquals(0,order().getConfirmed());
    }

    @Test void proposalBoundariesAndWithdrawalLink() throws Exception {
        var missing=ask();
        missing.remove("from");
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,missing));
        var conditional=ask();
        conditional.putAll(Map.of("kind","CONDITION","match","ALL","trigger","Test"));
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,conditional));
        patients.submit(id,ask());
        var q=db.pending(order());
        var duplicate=ask();
        duplicate.put("serial","1");
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,duplicate));
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,form("action","WITHDRAW","request","99999999")));
        var withdraw=form("action","WITHDRAW","request",""+q.getId());
        send(patient,"/medications/"+id,withdraw).andExpect(status().is3xxRedirection());
        as(patient);
        patients.submit(id,form("action","ASK_STOP","reason","Test","serial","2"));
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,form("action","ASK_STOP","reason","Again","serial","3")));
        as(provider);
        var wrong=decision("ACCEPT",3,1);
        wrong.put("request",""+q.getId());
        assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,wrong));
        assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,decision("STOP",3,0)));
        assertThrows(PlanInput.Invalid.class,()->doctors.decide(id,decision("INVALID",3,1)));
        assertThrows(AccessDeniedException.class,()->doctors.decide(-1,decision("STOP",0,1)));
        assertEquals(1,order().getRevision());
    }

    @Test void readMarksOnlyThePatientsSelectedUpdate() throws Exception {
        var entry=views.chart(id,false,null,null).updates().getFirst();
        assertTrue(entry.getPatientUpdate());
        assertEquals(id,entry.getCourse().getId());
        assertNotNull(entry.getCommandKey());
        assertNotNull(entry.getFingerprint());
        var path="/medications/"+id;
        for(int i=0;i<2;i++)
            send(patient,path,form("action","MARK_READ","entry",""+entry.getId())).andExpect(status().is3xxRedirection());
        mvc.perform(get("/medications?view=unread").with(login(patient))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Test medicine"))));
        as(patient);
        var own=db.one(RxEntry.class,"from RxEntry where actor=?1 and course=?2",patient,order());
        assertThrows(AccessDeniedException.class,()->patients.submit(id,form("action","MARK_READ","entry",""+own.getId())));
        assertThrows(AccessDeniedException.class,()->patients.submit(id,form("action","MARK_READ","entry","-1")));
        as(provider);
        var cmd=newPlan();
        cmd.put("medicine","Another product");
        long second=doctors.issue(patient.getId(),cmd);
        as(patient);
        assertThrows(AccessDeniedException.class,()->patients.submit(second,form("action","MARK_READ","entry",""+entry.getId())));
        assertEquals(1,views.chart(second,false,null,null).card().unread());
    }

    @Test void permissionsAndDraftIsolationForTwoPatients() {
        as(admin);
        var unverified=person("unverifiedrx",Role.PROVIDER);
        assertThrows(PlanInput.Invalid.class,()->access.permission(unverified.getId(),true));
        assertThrows(AccessDeniedException.class,()->access.permission(-1,true));
        assertThrows(AccessDeniedException.class,()->access.permission(other.getId(),true));
        assertFalse(access.permitted(unverified));
        access.providerSuspended(null);
        access.providerSuspended(other);
        access.providerSuspended(unverified);
        db.em.persist(new com.group15.health_tracking_system.consent.entity.Consent(other,provider));
        as(provider);
        var input=newPlan();
        long draft=doctors.saveDraft(patient.getId(),input);
        assertThrows(PlanInput.Invalid.class,()->doctors.saveDraft(other.getId(),input));
        input.put("medicine","Different");
        assertThrows(PlanInput.Invalid.class,()->doctors.saveDraft(patient.getId(),input));
        assertEquals(1,views.dashboard(true,patient.getId()).drafts().size());
        assertTrue(views.dashboard(true,other.getId()).drafts().isEmpty());
        assertTrue(views.dashboard(true,other.getId()).cards().isEmpty());
        assertFalse(views.dashboard(true,other.getId()).hasIssuance());
        assertThrows(AccessDeniedException.class,()->views.editor(other.getId(),draft));
        assertThrows(AccessDeniedException.class,()->views.editor(patient.getId(),-1L));
        assertThrows(AccessDeniedException.class,()->views.editor(-1,null));
        assertThrows(AccessDeniedException.class,()->doctors.saveDraft(other.getId(),form("draft",""+draft,"draftVersion","0")));
        assertThrows(AccessDeniedException.class,()->doctors.saveDraft(patient.getId(),form("draft","-1","draftVersion","0")));
        as(cover);
        assertThrows(AccessDeniedException.class,()->doctors.saveDraft(patient.getId(),form("draft",""+draft,"draftVersion","0")));
        assertThrows(AccessDeniedException.class,()->doctors.issue(patient.getId(),form("draft",""+draft,"draftVersion","0")));
    }

    @Test void overlappingCoursesRespectBothExclusiveEndsAndPreviousIdentity() {
        var now=LocalDate.now(ZoneOffset.UTC);
        db.versions(order()).getFirst().effectiveAt=now.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant();
        as(provider);
        var input=newPlan();
        input.put("end",now.plusDays(2)+"T00:00");
        assertFalse(doctors.preview(patient.getId(),input).overlap());
        input.put("end",now.plusDays(3)+"T00:00");
        assertTrue(doctors.preview(patient.getId(),input).overlap());
        input.put("from",now.plusDays(3)+"T00:00");
        assertThrows(PlanInput.Invalid.class,()->doctors.preview(patient.getId(),input));
        input.remove("from");
        input.put("overlap","yes");
        input.put("previous","-1");
        assertThrows(AccessDeniedException.class,()->doctors.issue(patient.getId(),input));
        doctors.decide(id,decision("STOP",0,0));
        input.put("previous",""+id);
        input.put("medicine","Different item");
        assertThrows(PlanInput.Invalid.class,()->doctors.issue(patient.getId(),input));
        as(cover);
        assertThrows(AccessDeniedException.class,()->doctors.issue(patient.getId(),input));
    }

    @Test void overdueQuestionOnlyEnablesTheSelectedBackup() {
        patients.submit(id,form("action","COVER","provider",""+cover.getId(),"serial","0"));
        var cmd=ask();
        cmd.put("serial","1");
        patients.submit(id,cmd);
        as(cover);
        assertTrue(views.dashboard(true).cards().isEmpty());
        db.pending(order()).reviewBy=db.now().minusSeconds(2);
        as(cover);
        assertTrue(views.dashboard(true).cards().getFirst().overdue());
        assertTrue(views.chart(id,true,null,null).card().overdue());
        as(patient);
        patients.submit(id,form("action","COVER","provider","","serial","2"));
        as(cover);
        assertThrows(AccessDeniedException.class,()->views.chart(id,true,null,null));
    }

    @Test void scheduledDoseBeforeStartAndAfterCloseNeverReminds() {
        var when=intervalAt(90);
        assertTrue(views.chart(id,false,null,null).card().isTracking());
        MedicationJobs.queue(db,id,db.now());
        as(patient);
        var r=reminder();
        assertEquals("QUEUED",r.getDelivery());
        order().confirmed=0;
        MedicationJobs.queue(db,id,when);
        MedicationJobs.deliver(db,id,when);
        as(patient);
        assertEquals("CANCELLED",reminder().getDelivery());
        assertTrue(views.reminders().isEmpty());
        assertEquals(0,order().getConfirmed());
    }

    @Test void patientCanAcknowledgeReviewedStopOnConditionOnlyWithoutTimedReminders() {
        var version=db.versions(order()).getFirst();
        version.timing=Timing.read(new PlanInput(Map.of("kind","CONDITION","match","ANY","trigger","Example")));
        patients.submit(id,form("action","EVENT","event","STOPPED"));
        as(provider);
        var command=decision("KEEP",1,1);
        command.put("reviewed","yes");
        doctors.decide(id,command);
        as(patient);
        patients.submit(id,form("action","TRACK","version","1","serial","2"));
        assertFalse(order().getStopReported());
        assertEquals(0,order().getConfirmed());
        assertNull(views.chart(id,false,null,null).next());
        assertEquals(id,views.chart(id,false,null,null).history().getFirst().getCourse().getId());
    }

    @Test void activeAndHeldHistoryNeverMaskOpenConcerns() {
        as(provider);
        List<Long> ids=new ArrayList<>(List.of(id));
        for (String name:List.of("B","C","D","E")) {
            var cmd=newPlan();
            cmd.put("medicine",name);
            ids.add(doctors.issue(patient.getId(),cmd));
        }
        doctors.decide(ids.get(4),decision("STOP",0,1));
        as(patient);
        patients.submit(ids.get(0),form("action","EVENT","event","EXTRA"));
        patients.submit(ids.get(1),ask());
        db.pending(db.em.find(RxOrder.class,ids.get(1))).reviewBy=db.now().minusSeconds(1);
        patients.submit(ids.get(2),ask());
        as(provider);
        var sorted=views.dashboard(true).cards().stream().map(c->c.course().getId()).toList();
        assertEquals(ids,sorted);
    }

    @Test void lateCorrectionAndUnknownOutcomesCannotReplaceRecordedDose() {
        var when=intervalAt(-15);
        var cmd=form("action","DOSE","due",when.toString().replace("Z",""),"version","1","outcome","TAKEN");
        patients.submit(id,cmd);
        as(patient);
        var original=db.reports(order(),when,when.plusSeconds(1)).getFirst();
        assertEquals(id,original.getCourse().getId());
        cmd.putAll(form("replaces",""+original.getId(),"outcome","MISSED"));
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,cmd));
        cmd.put("reason","Original entry corrected");
        patients.submit(id,cmd);
        as(patient);
        cmd.putAll(form("outcome","TAKEN","reason","Stale correction"));
        assertThrows(PlanInput.Invalid.class,()->patients.submit(id,cmd));
        assertEquals(2,db.reports(order(),when,when.plusSeconds(1)).size());
        assertEquals(1,Schedule.counts(db.window(order(),db.versions(order()),when,when.plusSeconds(1),db.now()).slots()).missed());
    }
}
