package com.group15.health_tracking_system.user.controller;

import com.group15.health_tracking_system.common.exception.DuplicateResourceException;
import com.group15.health_tracking_system.user.dto.RegistrationRequest;
import com.group15.health_tracking_system.user.entity.Role;
import com.group15.health_tracking_system.user.service.RegistrationMail;
import com.group15.health_tracking_system.user.service.RegistrationRules;
import com.group15.health_tracking_system.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AuthController {
    private final UserService users;
    private final RegistrationMail mail;

    public AuthController(UserService users, RegistrationMail mail) {
        this.users = users;
        this.mail = mail;
    }

    @InitBinder("registrationRequest")
    void registrationFields(WebDataBinder binder) {
        binder.setAllowedFields("role", "firstName", "lastName", "email", "password", "confirmPassword");
    }

    @GetMapping("/login")
    public String login() {
        return "auth/login";
    }

    @GetMapping("/register")
    public String showRegistrationForm(Model model) {
        var request = new RegistrationRequest();
        if (!mail.local()) {
            String email = mail.verified();
            if (email == null) {
                model.addAttribute("ready", mail.ready());
                model.addAttribute("pending", mail.pending());
                return "auth/verify-email";
            }
            request.setEmail(email);
        }
        model.addAttribute("registrationRequest", request);
        return details(request, model);
    }

    @PostMapping("/register/email")
    public String sendCode(@RequestParam(defaultValue = "") String email, HttpServletRequest request,
                           RedirectAttributes flash) {
        if (!mail.local() && mail.verified() == null) {
            String error = mail.request(email, request.getRemoteAddr());
            if (error != null) flash.addFlashAttribute("problem", error);
        }
        return "redirect:/register";
    }

    @PostMapping("/register/verify")
    public String confirmCode(@RequestParam(defaultValue = "") String code, RedirectAttributes flash) {
        if (!mail.local() && !mail.confirm(code.strip())) {
            flash.addFlashAttribute("problem", "The code is invalid or expired. Try again or request a new code.");
        }
        return "redirect:/register";
    }

    @PostMapping("/register/reset")
    public String resetAddress() {
        mail.reset();
        return "redirect:/register";
    }

    @PostMapping("/register")
    public String register(@ModelAttribute("registrationRequest") RegistrationRequest request,
                           BindingResult result,
                           @RequestParam(name = "licenceFile", required = false) List<MultipartFile> files,
                           @RequestParam(defaultValue = "false") boolean chooseRole,
                           Model model, RedirectAttributes flash) {
        if (!mail.matches(request.getEmail())) return verifyAgain(flash);
        if (result.hasFieldErrors("role")) model.addAttribute("badRole", true);
        if (chooseRole || result.hasErrors()) return details(request, model);
        if (files != null && files.size() > 1) {
            result.rejectValue("role", "licence.count", "Only providers may attach one licence file.");
            return details(request, model);
        }
        try {
            users.register(request, files == null || files.isEmpty() ? null : files.getFirst());
            return request.getRole() == Role.PROVIDER
                    ? "redirect:/login?verificationPending" : "redirect:/login?registered";
        } catch (RegistrationRules.Invalid invalid) {
            invalid.fields().forEach((field, message) -> {
                if (field.equals("licenceFile")) model.addAttribute("licenceError", message);
                else result.rejectValue(field, "registration." + field, message);
            });
        } catch (DuplicateResourceException duplicate) {
            result.rejectValue("email", "registration.taken", duplicate.getMessage());
        } catch (RegistrationMail.VerificationRequired expired) {
            return verifyAgain(flash);
        } catch (DataIntegrityViolationException | IllegalStateException failure) {
            String message = "We couldn't save your account. Please try again or sign in if you already registered.";
            if (!mail.local()) {
                flash.addFlashAttribute("problem", message);
                return "redirect:/register";
            }
            model.addAttribute("problem", message);
        }
        return details(request, model);
    }

    private String verifyAgain(RedirectAttributes flash) {
        mail.reset();
        flash.addFlashAttribute("problem", "Verify your email in this browser before creating your account.");
        return "redirect:/register";
    }

    private String details(RegistrationRequest request, Model model) {
        model.addAttribute("localMode", mail.local());
        model.addAttribute("providerSelected", request.getRole() == Role.PROVIDER);
        model.addAttribute("registrationRoles", List.of(Role.PATIENT, Role.PROVIDER));
        return "auth/register";
    }
}
