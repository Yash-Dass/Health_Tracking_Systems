package com.group15.health_tracking_system.medication.plan;

import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component("rx")
public class MedicationDisplay {
    private final String emergency;
    public MedicationDisplay(@Value("${healthtrack.medication.emergency-phone:}") String number) {
        if (!number.matches("\\+?[0-9]{2,15}|")) throw new IllegalArgumentException("Invalid emergency phone number");
        emergency = number;
    }
    public String emergency() { return emergency; }
    public String token() { return UUID.randomUUID().toString(); }
    public String show(Instant at, String zone) { return Schedule.show(at,zone); }
    public String utc(Instant t) { return t.toString().replace("Z",""); }
}
