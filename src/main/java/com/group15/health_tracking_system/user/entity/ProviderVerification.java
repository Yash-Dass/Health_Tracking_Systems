package com.group15.health_tracking_system.user.entity;

import com.group15.health_tracking_system.common.model.BaseEntity;
import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Entity
@Table(name = "provider_verifications")
public class ProviderVerification extends BaseEntity {

    @OneToOne(
            fetch = FetchType.LAZY,
            optional = false
    )
    @JoinColumn(
            name = "provider_id",
            nullable = false,
            unique = true
    )
    private User provider;

    @Column(
            name = "original_file_name",
            nullable = false,
            length = 255
    )
    private String originalFileName;

    @Column(
            name = "file_type",
            nullable = false,
            length = 100
    )
    private String fileType;

    @Column(
            name = "file_path",
            nullable = false,
            length = 500
    )
    private String filePath;

    // Load document content only for an authorised download. Small rows keep a
    // 10 MiB document below the database's per-row size limit.
    private static final int CHUNK = 1024 * 1024;
    private static final String DB_PREFIX = "database:licence:";

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "provider_licence_parts",
            joinColumns = @JoinColumn(name = "verification_id"))
    @OrderColumn(name = "part_number")
    @Lob
    @Column(name = "contents", columnDefinition = "LONGBLOB", nullable = false)
    private List<byte[]> licenceParts = new ArrayList<>();

    public boolean hasStoredDocument() {
        return filePath != null && filePath.startsWith(DB_PREFIX);
    }

    public void storeDocument(byte[] bytes) {
        if (bytes.length < 1 || bytes.length > 10 * CHUNK) {
            throw new IllegalArgumentException("Invalid document size.");
        }
        licenceParts.clear();
        for (int pos = 0; pos < bytes.length; pos += CHUNK) {
            licenceParts.add(Arrays.copyOfRange(bytes, pos, Math.min(pos + CHUNK, bytes.length)));
        }
        filePath = DB_PREFIX + bytes.length;
    }

    public byte[] readDocument() {
        if (!hasStoredDocument()) throw new IllegalStateException("No database document.");
        int length = Integer.parseInt(filePath.substring(DB_PREFIX.length()));
        if (length < 1 || length > 10 * CHUNK || licenceParts.size() != (length + CHUNK - 1) / CHUNK) {
            throw new IllegalStateException("Incomplete provider document.");
        }
        byte[] bytes = new byte[length];
        int offset = 0;
        for (byte[] part : licenceParts) {
            if (part == null || part.length != Math.min(CHUNK, length - offset)) {
                throw new IllegalStateException("Incomplete provider document.");
            }
            System.arraycopy(part, 0, bytes, offset, part.length);
            offset += part.length;
        }
        return bytes;
    }

    @Enumerated(EnumType.STRING)
    @Column(
            nullable = false,
            length = 20
    )
    private VerificationStatus status =
            VerificationStatus.PENDING;

    @Column(
            name = "admin_note",
            length = 500
    )
    private String adminNote;

    @Column(
            name = "verified_at"
    )
    private LocalDateTime verifiedAt;

    public ProviderVerification() {
    }

    public User getProvider() {
        return provider;
    }

    public void setProvider(
            User provider) {

        this.provider = provider;
    }

    public String getOriginalFileName() {
        return originalFileName;
    }

    public void setOriginalFileName(
            String originalFileName) {

        this.originalFileName =
                originalFileName;
    }

    public String getFileType() {
        return fileType;
    }

    public void setFileType(
            String fileType) {

        this.fileType = fileType;
    }

    public String getFilePath() {
        return filePath;
    }

    public void setFilePath(
            String filePath) {

        this.filePath = filePath;
    }

    public VerificationStatus getStatus() {
        return status;
    }

    public void setStatus(
            VerificationStatus status) {

        this.status = status;
    }

    public String getAdminNote() {
        return adminNote;
    }

    public void setAdminNote(
            String adminNote) {

        this.adminNote = adminNote;
    }

    public LocalDateTime getVerifiedAt() {
        return verifiedAt;
    }

    public void setVerifiedAt(
            LocalDateTime verifiedAt) {

        this.verifiedAt = verifiedAt;
    }
}