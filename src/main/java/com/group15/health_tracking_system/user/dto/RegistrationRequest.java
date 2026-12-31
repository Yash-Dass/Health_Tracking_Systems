package com.group15.health_tracking_system.user.dto;

import com.group15.health_tracking_system.user.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Locale;
import jakarta.validation.constraints.Size;

/**
 * Form object for public patient/provider registration.
 * ADMIN accounts are intentionally not self-registrable.
 */
public class RegistrationRequest {

    @NotBlank(message = "First name is required")
    @Size(max = 80, message = "First name must be 80 characters or fewer")
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = 80, message = "Last name must be 80 characters or fewer")
    private String lastName;

    @NotBlank(message = "Email is required")
    // Public internet addresses. Jakarta validates local-part rules and domain lengths.
    @Email(regexp = "[A-Za-z0-9.!#$%&'*+/=?^_{}|~-]+@(?:[a-z0-9-]+\\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]+)",
           message = "Enter an email address like name@example.com.")
    @Size(max = 150, message = "Email must be 150 characters or fewer")
    private String email;

    @NotBlank(message = "Password is required")
    private String password;

    @NotBlank(message = "Please confirm your password")
    private String confirmPassword;

    @NotNull(message = "Select an account type")
    private Role role;

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }
}