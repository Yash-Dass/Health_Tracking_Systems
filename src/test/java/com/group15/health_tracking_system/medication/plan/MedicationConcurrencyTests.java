package com.group15.health_tracking_system.medication.plan;

import com.group15.health_tracking_system.user.entity.Role;
import com.group15.health_tracking_system.user.entity.User;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Uses separate committed transactions and a private H2 database, never the development schema. */
@SpringBootTest(properties = {
    "healthtrack.medication.worker=false",
    "spring.datasource.url=jdbc:h2:mem:medication_race;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@DirtiesContext
class MedicationConcurrencyTests {
    @Autowired TransactionTemplate tx;
    @Autowired RxStore db;
    @Autowired PatientPlans patients;

    @Test void twoTabsCanCreateOnlyOneInitialReport() throws Exception {
        var due = db.now().minusSeconds(30);
        long id = tx.execute(s -> seed(due));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> save(id,due,barrier,"TAKEN"));
            var second = pool.submit(() -> save(id,due,barrier,"SKIPPED"));
            assertNotEquals(first.get(20,TimeUnit.SECONDS),second.get(20,TimeUnit.SECONDS));
        }
        tx.executeWithoutResult(s -> {
            var c = db.em.find(RxOrder.class,id);
            assertEquals(1,db.reports(c,due,due.plusSeconds(1)).size());
            assertEquals(1L,db.one(Long.class,"select count(e) from RxEntry e where e.course=?1",c));
        });
    }

    private long seed(Instant due) {
        var p = new User("Test","Patient","two-tabs@example.test","disabled",Role.PATIENT);
        var provider = new User("Test","Reviewer","reviewer@example.test","disabled",Role.PROVIDER);
        db.em.persist(p);
        db.em.persist(provider);
        var c = new RxOrder();
        c.patient = p;
        c.prescriber = provider;
        c.zone = "UTC";
        c.medicine = "Test course";
        c.revision = 1;
        db.em.persist(c);
        var v = new RxRevision();
        v.course = c;
        v.author = provider;
        v.phase = "ACTIVE";
        v.effectiveAt = due;
        v.number = 1;
        v.timing = Timing.read(new PlanInput(Map.of("kind","INTERVAL","minutes","120","from","set")));
        db.em.persist(v);
        return c.getId();
    }

    private boolean save(long id, Instant due, CyclicBarrier barrier, String outcome) throws Exception {
        try {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    "two-tabs@example.test","unused",List.of(new SimpleGrantedAuthority("ROLE_PATIENT"))));
            barrier.await(10,TimeUnit.SECONDS);
            patients.submit(id,Map.of("action","DOSE","version","1","due",due.toString().replace("Z",""),
                    "outcome",outcome,"token",UUID.randomUUID().toString()));
            return true;
        } catch (PlanInput.Invalid stale) {
            assertTrue(stale.getMessage().contains("already been updated"));
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
