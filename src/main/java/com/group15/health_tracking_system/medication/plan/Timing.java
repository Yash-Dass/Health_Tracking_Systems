package com.group15.health_tracking_system.medication.plan;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.*;
import java.util.*;
import static com.group15.health_tracking_system.medication.plan.PlanInput.require;

/** One timing rule. An interval's anchor is its revision's effective instant. */
@Embeddable
public class Timing {
    @Column(length = 16) String ruleKind;
    @Column(length = 128) String wallTimes;
    Integer everyMinutes;
    @Column(length = 500) String conditionText;
    @Column(length = 8) String matchMode;

    protected Timing() {}

    static Timing read(PlanInput in) {
        Timing t = new Timing();
        t.ruleKind = in.need("kind", 16);
        switch (t.ruleKind) {
            case "FIXED" -> {
                var unique = new TreeSet<LocalTime>();
                for (String part : in.need("times", 160).split(",", -1)) {
                    try {
                        require(part.strip().matches("[0-9]{2}:[0-9]{2}"), "Use 24-hour times separated by commas.");
                        require(unique.add(LocalTime.parse(part.strip())), "Each time must be different.");
                    } catch (DateTimeException ex) { throw new PlanInput.Invalid("Invalid clock time."); }
                }
                require(unique.size() <= 20, "Use at most 20 times per day.");
                t.wallTimes = String.join(",", unique.stream().map(LocalTime::toString).toList());
            }
            case "INTERVAL" -> {
                long n = in.number("minutes");
                String unit = in.text("unit",8);
                require(unit.isEmpty() || "MINUTES".equals(unit) || "HOURS".equals(unit), "Select hours or minutes.");
                boolean hours = "HOURS".equals(unit);
                require(n > 0 && n <= (hours ? 8760 : 525600),
                        hours ? "Enter an interval of 1 to 8760 whole hours." : "Enter an interval of 1 to 525600 minutes.");
                t.everyMinutes = (int)(hours ? n*60 : n);
                // For an immediate issue the signed effective instant is the anchor.
            }
            case "CONDITION" -> {
                t.conditionText = in.need("trigger", 500);
                t.matchMode = in.need("match", 8);
                require(Set.of("ANY", "ALL").contains(t.matchMode), "Choose any or all conditions.");
            }
            default -> throw new PlanInput.Invalid("Choose a timing rule.");
        }
        return t;
    }

    public String getRuleKind() { return ruleKind; }

    public String getDescription() {
        return switch (ruleKind) {
            case "INTERVAL" -> everyMinutes % 60 == 0
                    ? "Every " + (everyMinutes / 60) + (everyMinutes == 60 ? " hour" : " hours")
                            + " (" + everyMinutes + " minutes) from the start time"
                    : "Every " + everyMinutes + (everyMinutes == 1 ? " minute" : " minutes") + " from the start time";
            case "FIXED" -> "Daily at " + wallTimes.replace(",", ", ");
            default -> "Only when " + matchMode.toLowerCase(Locale.ROOT) + " apply · " + conditionText;
        };
    }
}
