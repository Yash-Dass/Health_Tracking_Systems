package com.group15.health_tracking_system.medication.plan;

import java.time.LocalDate;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Role-specific URLs are protected by the existing SecurityConfig plus per-record service checks. */
@Controller
public class MedicationController {
    private final MedicationViews views;
    private final PatientPlans patients;
    private final ProviderPlans providers;
    private final MedicationAccess access;

    public MedicationController(MedicationViews views, PatientPlans patients,
                                ProviderPlans providers, MedicationAccess access) {
        this.views = views;
        this.patients = patients;
        this.providers = providers;
        this.access = access;
    }

    @GetMapping({"/medication-dashboard","/medications"})
    public String patient(@RequestParam(defaultValue="all") String view, Model model) {
        return dashboard(model,false,null,view);
    }

    @GetMapping({"/schedules","/dose-records","/adherence"})
    public String oldLinks() { return "redirect:/medications"; }

    @GetMapping("/medications/reminders")
    @ResponseBody
    public List<String> reminders() { return views.reminders(); }

    @GetMapping("/medications/archive")
    public String archive(Model model) {
        model.addAttribute("archive",views.archive());
        return "medicine/archive";
    }

    @GetMapping("/provider/medications")
    public String provider(@RequestParam(required=false) Long patient,
                           @RequestParam(defaultValue="all") String view, Model model) {
        return dashboard(model,true,patient,view);
    }

    // These links always re-query the database, including when All plans is already selected.
    private String dashboard(Model model, boolean provider, Long patient, String view) {
        var desk = views.dashboard(provider,patient);
        var filters = new LinkedHashMap<String,String>();
        filters.put("all","All plans");
        filters.put("active","Active");
        filters.put("scheduled","Scheduled");
        filters.put("held","On hold");
        filters.put("review","Requests & follow-up");
        if (!provider) filters.put("unread","Unread");
        filters.put("closed","History");
        String selected = filters.containsKey(view) ? view : "all";
        var visible = desk.cards().stream().filter(c -> switch (selected) {
            case "all" -> true;
            case "review" -> c.pending()!=null || c.flags()>0;
            case "unread" -> c.unread()>0;
            case "closed" -> c.isClosed();
            default -> selected.equalsIgnoreCase(c.phase());
        }).toList();
        model.addAttribute("provider",provider);
        model.addAttribute("desk",desk);
        model.addAttribute("filters",filters);
        model.addAttribute("view",selected);
        model.addAttribute("visible",visible);
        model.addAttribute("patientId",patient);
        if (model.getAttribute("issuedId") instanceof Long id) {
            desk.cards().stream().filter(c -> c.course().getId().equals(id)).findFirst()
                    .ifPresent(c -> model.addAttribute("issued",c.course()));
        }
        return "medicine/dashboard";
    }

    @GetMapping("/medications/{id}")
    public String patientChart(@PathVariable long id, @RequestParam(required=false) LocalDate from,
                               @RequestParam(required=false) LocalDate to, @RequestParam(defaultValue="0") int page, Model model) {
        return chart(id,false,from,to,page,model);
    }

    @GetMapping("/provider/medications/{id}")
    public String providerChart(@PathVariable long id, @RequestParam(required=false) LocalDate from,
                                @RequestParam(required=false) LocalDate to, @RequestParam(defaultValue="0") int page, Model model) {
        return chart(id,true,from,to,page,model);
    }

    private String chart(long id, boolean provider, LocalDate from, LocalDate to, int page, Model model) {
        model.addAttribute("provider",provider);
        model.addAttribute("fieldDefaults", Map.of("kind","FIXED"));
        var chart = views.chart(id,provider,from,to);
        var slots = chart.window().slots();
        int perPage = 24;
        int pages = Math.max(1,Math.ceilDiv(slots.size(),perPage));
        // When a day contains many occurrences, land on the most recent due one.
        int recent = Math.max(1, Math.ceilDiv(chart.counts().due(),perPage));
        int index = page == 0 ? recent : Math.clamp(page,1,pages);
        model.addAttribute("recentPage",recent);
        if (chart.next()!=null)
            model.addAttribute("nextIn",Duration.between(chart.now(),chart.next().due()).getSeconds());
        var visibleSlots = slots.subList((index-1)*perPage,Math.min(slots.size(),index*perPage));
        model.addAttribute("visibleSlots",visibleSlots);
        model.addAttribute("focusDue",visibleSlots.reversed().stream()
                .filter(slot -> !slot.future() && slot.report()==null)
                .map(Schedule.Slot::due).findFirst().orElse(null));
        model.addAttribute("page",index);
        model.addAttribute("pages",pages);
        model.addAttribute("chart",chart);
        return "medicine/chart";
    }

    @PostMapping("/medications/{id}")
    public String submit(@PathVariable long id, @RequestParam Map<String,String> fields, RedirectAttributes flash) {
        patients.submit(id,fields);
        String action = fields.get("action");
        String target = "redirect:/medications/" + id;
        if ("DOSE".equals(action)) {
            flash.addFlashAttribute("doseSaved",fields.containsKey("replaces")
                    ? "Correction saved. The previous report is in the history below."
                    : "Dose report saved. The counts below include your report.");
            if (fields.getOrDefault("page","").matches("[0-9]{1,6}")) flash.addAttribute("page",fields.get("page"));
            // Display parameters never select or modify an occurrence.
            try {
                var start = LocalDate.parse(fields.getOrDefault("from",""));
                var end = LocalDate.parse(fields.getOrDefault("to",""));
                if (start.getYear()>=1900 && end.getYear()<=9998 && !end.isBefore(start)
                        && end.isBefore(start.plusDays(31))) {
                    flash.addAttribute("from",start);
                    flash.addAttribute("to",end);
                }
            } catch (DateTimeParseException ignored) { /* Fall back to today. */ }
            return target + "#schedule";
        }
        if ("EVENT".equals(action)) {
            flash.addFlashAttribute("eventSaved","Separate report saved. Scheduled counts are unchanged. "
                    + "Provider review is not guaranteed. Contact your clinic directly if needed.");
            return target + "#reports";
        }
        flash.addFlashAttribute("saved",switch (action) {
            case "TRACK" -> "Tracking confirmed. This does not record a dose.";
            case "MUTE" -> "Reminders muted. Your dose log remains available.";
            case "MARK_READ" -> "Update marked as read.";
            case "TIMES", "ASK_STOP" -> "Request sent. Your signed plan stays in effect during review.";
            case "WITHDRAW" -> "Request withdrawn.";
            case "REASSIGN" -> "Primary reviewer updated.";
            case "COVER" -> "Backup reviewer updated.";
            default -> "Your chart is up to date.";
        });
        return target;
    }

    @GetMapping("/provider/medications/new/{patient}")
    public String editor(@PathVariable long patient,@RequestParam(required=false) Long draft, Model model) {
        model.addAttribute("edit",views.editor(patient,draft));
        return "medicine/editor";
    }

    @PostMapping("/provider/medications/new/{patient}")
    public String prepare(@PathVariable long patient, @RequestParam Map<String,String> fields,
                          RedirectAttributes flash) {
        // Persist before preview. Leaving the page now keeps a resumable private draft.
        long id = providers.saveDraft(patient,fields);
        String path = "redirect:/provider/medications/new/" + patient;
        if ("draft".equals(fields.get("mode"))) {
            flash.addFlashAttribute("saved","Private draft saved. The patient cannot see it until you issue it.");
            return path+"?draft="+id;
        }
        return path+"/review?draft="+id;
    }

    @GetMapping("/provider/medications/new/{patient}/review")
    public String review(@PathVariable long patient, @RequestParam long draft, Model model) {
        var edit = views.editor(patient,draft);
        model.addAttribute("edit",edit);
        try {
            model.addAttribute("review",providers.preview(patient,edit.fields()));
            return "medicine/preview";
        } catch (PlanInput.Invalid invalid) {
            model.addAttribute("validation",invalid.getMessage());
            return "medicine/editor";
        }
    }

    @PostMapping("/provider/medications/issue/{patient}")
    public String issue(@PathVariable long patient, @RequestParam Map<String,String> fields,
                        RedirectAttributes flash) {
        PlanInput.require(new PlanInput(fields).optional("draft") != null,
                "This page predates the update. Check your issued plans and reopen your draft.");
        // The service returns only after committing the order, revision, inbox entry and draft closure.
        long id;
        try {
            id = providers.issue(patient,fields);
        } catch (PlanInput.StartExpired expired) {
            flash.addFlashAttribute("validation", expired.getMessage());
            return "redirect:/provider/medications/new/" + patient + "?draft="
                    + new PlanInput(fields).number("draft") + "#timing";
        }
        flash.addFlashAttribute("issuedId",id);
        return "redirect:/provider/medications";
    }

    @PostMapping("/provider/medications/{id}")
    public String decision(@PathVariable long id,@RequestParam Map<String,String> fields,RedirectAttributes flash) {
        providers.decide(id,fields);
        flash.addFlashAttribute("saved","Decision recorded and added to the patient's updates.");
        return "redirect:/provider/medications";
    }

    @GetMapping("/admin/medication-permissions")
    public String permissions(Model model) {
        model.addAttribute("people",access.permissions());
        return "medicine/permissions";
    }

    @PostMapping("/admin/medication-permissions/{id}")
    public String change(@PathVariable long id,@RequestParam boolean grant) {
        access.permission(id,grant);
        return "redirect:/admin/medication-permissions";
    }

    @ExceptionHandler(PlanInput.Invalid.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String conflict(PlanInput.Invalid error, Model model) {
        model.addAttribute("problem",error.getMessage());
        return "medicine/problem";
    }

    @ExceptionHandler({ConcurrencyFailureException.class,DataIntegrityViolationException.class})
    @ResponseStatus(HttpStatus.CONFLICT)
    public String retry(Model model) {
        model.addAttribute("problem","The change could not be saved. Reload the latest chart before trying again.");
        return "medicine/problem";
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String badParameter(Model model) {
        model.addAttribute("problem","Check the date, page number or medication link and try again.");
        return "medicine/problem";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String forbidden(Model model) {
        model.addAttribute("problem","You do not have access to this medication record.");
        return "medicine/problem";
    }
}
