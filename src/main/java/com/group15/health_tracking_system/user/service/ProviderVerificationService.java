package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.medication.plan.MedicationAccess;
import com.group15.health_tracking_system.user.entity.ProviderVerification;
import com.group15.health_tracking_system.user.entity.VerificationStatus;
import com.group15.health_tracking_system.user.repository.ProviderVerificationRepository;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import com.group15.health_tracking_system.user.entity.User;
import com.group15.health_tracking_system.user.entity.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.core.io.Resource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ProviderVerificationService {

    private final MedicationAccess medicationAccess;

    private final ProviderVerificationRepository repository;

    private final Path uploadDirectory;
    private final boolean databaseStorage;

    public ProviderVerificationService(
            MedicationAccess medicationAccess,
            ProviderVerificationRepository repository,
            @Value("${app.licence.database:false}") boolean databaseStorage,
            @Value("${app.licence.directory:uploads/provider-licenses}") String directory) {
        this.medicationAccess = medicationAccess;
        this.repository = repository;
        this.databaseStorage = databaseStorage;
        this.uploadDirectory = Path.of(directory).toAbsolutePath().normalize();
    }

    @Transactional
    public ProviderVerification uploadLicence(User provider, MultipartFile file) {
        return storeLicence(provider, LicenceUpload.check(Role.PROVIDER, file));
    }

    @Transactional
    ProviderVerification storeLicence(User provider, LicenceUpload upload) {
        if (provider == null || provider.getId() == null || provider.getRole() != Role.PROVIDER) {
            throw new IllegalArgumentException("A valid provider account is required.");
        }
        ProviderVerification verification = repository.findByProvider_Id(provider.getId())
                .orElseGet(ProviderVerification::new);
        // Stay on the database for documents already stored there. A release
        // with a fresh filesystem can still read and replace the full document.
        if (databaseStorage || verification.hasStoredDocument()) {
            try {
                verification.storeDocument(upload.file().getBytes());
            } catch (IOException failure) {
                throw new IllegalStateException("The licence file could not be read.", failure);
            }
        } else {
            storeOnDisk(verification, provider, upload);
        }
        verification.setProvider(provider);
        verification.setOriginalFileName(upload.originalName());
        verification.setFileType(upload.contentType());
        verification.setStatus(VerificationStatus.PENDING);
        verification.setAdminNote(null);
        verification.setVerifiedAt(null);
        medicationAccess.providerSuspended(provider);
        return repository.save(verification);
    }

    private void storeOnDisk(ProviderVerification verification, User provider, LicenceUpload upload) {
        String previous = verification.getFilePath();
        Path file = uploadDirectory.resolve("provider_" + provider.getId() + "_" + UUID.randomUUID()
                + upload.extension());

        // The filesystem is outside the database transaction. Keep the old file until commit.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) deleteOldFile(file.toString());
                if (status == STATUS_COMMITTED && previous != null && !previous.isBlank()) deleteOldFile(previous);
            }
        });
        try (var in = upload.file().getInputStream()) {
            Files.createDirectories(uploadDirectory);
            Files.copy(in, file);
        } catch (IOException failure) {
            throw new IllegalStateException("The licence file could not be saved.", failure);
        }
        verification.setFilePath(file.toString());
    }

    /*
     * Get one provider's verification.
     */
    public Optional<ProviderVerification>
            getByProviderId(
                    Long providerId) {

        return repository
                .findByProvider_Id(
                        providerId);
    }

    /*
     * Get one verification by its ID.
     */
    public ProviderVerification getById(
            Long id) {

        return repository
                .findById(id)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Provider verification record not found."));
    }

    /*
     * Get all provider verification records.
     */
    public List<ProviderVerification> getAll() {

        return repository
                .findAllByOrderByCreatedAtDesc();
    }

    /*
     * Get pending verification records.
     */
    public List<ProviderVerification> getPending() {

        return repository
                .findByStatusOrderByCreatedAtDesc(
                        VerificationStatus.PENDING);
    }

    /*
     * Load the uploaded licence file.
     */
    @Transactional(readOnly = true)
    public Resource loadLicenceFile(
            Long verificationId) {

        ProviderVerification verification =
                getById(
                        verificationId);

        if (verification.hasStoredDocument()) {
            return new ByteArrayResource(verification.readDocument());
        }
        if (databaseStorage) {
            throw new IllegalStateException("This document belongs to the previous local installation.");
        }
        try {

            Path filePath =
                    Paths.get(
                            verification.getFilePath());

            Resource resource =
                    new UrlResource(
                            filePath.toUri());

            if (!resource.exists()
                    || !resource.isReadable()) {

                throw new IllegalStateException(
                        "Licence file could not be found.");
            }

            return resource;

        } catch (MalformedURLException exception) {

            throw new IllegalStateException(
                    "Licence file could not be opened.",
                    exception);
        }
    }

    /*
     * Admin verifies a provider.
     */
    @Transactional
    public ProviderVerification verifyProvider(
            Long verificationId,
            String adminNote) {

        ProviderVerification verification =
                getById(
                        verificationId);

        verification.setStatus(
                VerificationStatus.VERIFIED);

        verification.setAdminNote(
                cleanNote(
                        adminNote));

        verification.setVerifiedAt(
                LocalDateTime.now());

        return repository.save(
                verification);
    }

    /*
     * Admin rejects a provider licence.
     */
    @Transactional
    public ProviderVerification rejectProvider(
            Long verificationId,
            String adminNote) {

        ProviderVerification verification =
                getById(
                        verificationId);

        verification.setStatus(
                VerificationStatus.REJECTED);
        medicationAccess.providerSuspended(verification.getProvider());

        verification.setAdminNote(
                cleanNote(
                        adminNote));

        verification.setVerifiedAt(
                null);

        return repository.save(
                verification);
    }

    private String cleanNote(
            String adminNote) {

        if (adminNote == null) {
            return null;
        }

        String cleaned =
                adminNote.trim();

        return cleaned.isEmpty()
                ? null
                : cleaned;
    }

    private void deleteOldFile(
            String oldFilePath) {

        try {

            Files.deleteIfExists(
                    Paths.get(
                            oldFilePath));

        } catch (IOException ignored) {

            /*
             * Failure to remove an old file
             * should not stop a new upload.
             */
        }
    }
}