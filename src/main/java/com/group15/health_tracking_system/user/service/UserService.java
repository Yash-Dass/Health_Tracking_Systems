package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.common.exception.DuplicateResourceException;
import com.group15.health_tracking_system.user.dto.RegistrationRequest;
import com.group15.health_tracking_system.user.entity.Role;
import com.group15.health_tracking_system.user.entity.User;
import com.group15.health_tracking_system.user.repository.UserRepository;

import org.springframework.web.multipart.MultipartFile;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Handles user account tasks.

@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private final RegistrationRules rules;
    private final RegistrationMail mail;
    private final ProviderVerificationService licences;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder,
                       RegistrationRules rules, RegistrationMail mail, ProviderVerificationService licences) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rules = rules;
        this.mail = mail;
        this.licences = licences;
    }

    @Transactional
    public User register(RegistrationRequest request) {
        return register(request, null);
    }

    @Transactional
    public User register(RegistrationRequest request, MultipartFile licence) {
        rules.validate(request);
        String email = request.getEmail();
        if (!mail.matches(email)) throw new RegistrationMail.VerificationRequired();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new DuplicateResourceException("This email is already registered. Please sign in.");
        }
        LicenceUpload upload = LicenceUpload.check(request.getRole(), licence);
        mail.consume(email);
        User user = userRepository.saveAndFlush(new User(
                request.getFirstName().strip(), request.getLastName().strip(),
                email, passwordEncoder.encode(request.getPassword()), request.getRole()));
        if (upload != null) licences.storeLicence(user, upload);
        return user;
    }

    /*
     * Creates an Administrator account through a trusted application path.
     *
     * This method is intended for administrator bootstrap and is not exposed
     * through public registration.
     */
    @Transactional
    public User createAdministrator(
            String firstName,
            String lastName,
            String email,
            String rawPassword) {

        if (firstName == null
                || firstName.isBlank()) {

            throw new IllegalArgumentException(
                    "Administrator first name is required"
            );
        }

        if (lastName == null
                || lastName.isBlank()) {

            throw new IllegalArgumentException(
                    "Administrator last name is required"
            );
        }

        String normalizedEmail = rules.validEmail(email);
        if (normalizedEmail == null) throw new IllegalArgumentException("Enter a valid administrator email.");
        String error = RegistrationRules.passwordError(rawPassword, normalizedEmail);
        if (error != null) throw new IllegalArgumentException(error);

        if (userRepository
                .existsByEmailIgnoreCase(
                        normalizedEmail)) {

            throw new DuplicateResourceException(
                    "An account with this email already exists"
            );
        }

        User administrator =
                new User(
                        firstName.trim(),
                        lastName.trim(),
                        normalizedEmail,
                        passwordEncoder.encode(
                                rawPassword),
                        Role.ADMIN
                );

        administrator.setEnabled(true);

        return userRepository.save(
                administrator);
    }
}
