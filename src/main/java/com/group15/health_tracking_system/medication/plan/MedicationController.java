package com.group15.health_tracking_system.medication.plan;

import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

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
                               @RequestParam(required=false) LocalDate to, @RequestParam(defaultValue="1") int page, Model model) {
        return chart(id,false,from,to,page,model);
    }

    @GetMapping("/provider/medications/{id}")
    public String providerChart(@PathVariable long id, @RequestParam(required=false) LocalDate from,
                                @RequestParam(required=false) LocalDate to, @RequestParam(defaultValue="1") int page, Model model) {
        return chart(id,true,from,to,page,model);
    }

    private String chart(long id, boolean provider, LocalDate from, LocalDate to, int page, Model model) {
        model.addAttribute("provider",provider);
        model.addAttribute("fieldDefaults", Map.of("kind","FIXED"));
        var chart = views.chart(id,provider,from,to);
        var slots = chart.window().slots();
        int perPage = 24;
        int pages = Math.max(1,Math.ceilDiv(slots.size(),perPage));
        int index = Math.clamp(page,1,pages);
        model.addAttribute("visibleSlots",slots.subList((index-1)*perPage,Math.min(slots.size(),index*perPage)));
        model.addAttribute("page",index);
        model.addAttribute("pages",pages);
        model.addAttribute("chart",chart);
        return "medicine/chart";
    }

    @PostMapping("/medications/{id}")
    public String submit(@PathVariable long id, @RequestParam Map<String,String> fields, RedirectAttributes flash) {
        patients.submit(id,fields);
        flash.addFlashAttribute("saved","EVENT".equals(fields.get("action"))
                ? "Report saved. Provider review is not guaranteed. Contact your clinic directly if needed."
                : "Saved. Your chart is up to date.");
        if ("DOSE".equals(fields.get("action"))) {
            if (fields.getOrDefault("page","").matches("[0-9]{1,6}")) flash.addAttribute("page",fields.get("page"));
            for (String k : List.of("from","to"))
                if (fields.containsKey(k) && fields.get(k).matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
                    flash.addAttribute(k,fields.get(k));
        }
        return "redirect:/medications/" + id;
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
        long id = providers.issue(patient,fields);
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

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String forbidden(Model model) {
        model.addAttribute("problem","You do not have access to this medication record.");
        return "medicine/problem";
    }
}
