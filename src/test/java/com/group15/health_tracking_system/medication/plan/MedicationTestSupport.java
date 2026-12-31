package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.consent.entity.Consent;
import com.group15.health_tracking_system.consent.service.ConsentService;
import com.group15.health_tracking_system.user.entity.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

@SpringBootTest
@Transactional
abstract class MedicationTestSupport {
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

    org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.UserRequestPostProcessor login(User u) {
        return user(u.getEmail()).roles(u.getRole().name());
    }

}
