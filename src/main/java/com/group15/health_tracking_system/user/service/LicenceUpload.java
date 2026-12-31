package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.user.entity.Role;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;

/** The file name and client-supplied Content-Type are not proof of a file's format. */
record LicenceUpload(MultipartFile file, String originalName, String extension, String contentType) {
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final byte[] JPEG = {(byte) 255, (byte) 216, (byte) 255};
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    static LicenceUpload check(Role role, MultipartFile file) {
        if (role != Role.PROVIDER) {
            if (file != null && (!file.isEmpty() || (file.getOriginalFilename() != null
                    && !file.getOriginalFilename().isBlank()))) {
                throw new RegistrationRules.Invalid(Map.of("role", "Only healthcare providers can submit a licence."));
            }
            return null;
        }
        if (file == null || file.isEmpty()) throw invalid("Choose your provider licence.");
        if (file.getSize() > 10L * 1024 * 1024) throw invalid("Choose a licence file of 10 MB or less.");
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 255 || name.lastIndexOf('.') <= 0
                || name.contains("/") || name.contains("\\") || name.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("Choose a licence file with a valid file name.");
        }
        String ext = name.substring(name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        try (var stream = file.getInputStream()) {
            byte[] head = stream.readNBytes(8);
            String type = switch (ext) {
                case ".pdf" -> matches(head, PDF) ? "application/pdf" : null;
                case ".jpg", ".jpeg" -> matches(head, JPEG) ? "image/jpeg" : null;
                case ".png" -> matches(head, PNG) ? "image/png" : null;
                default -> null;
            };
            if (type == null) throw invalid("Choose a PDF, JPG or PNG whose contents match its extension.");
            return new LicenceUpload(file, name, ext, type);
        } catch (IOException failure) {
            throw invalid("Could not read the licence. Please choose the file again.");
        }
    }

    private static boolean matches(byte[] header, byte[] magic) {
        return header.length == 8 && Arrays.equals(header, 0, magic.length, magic, 0, magic.length);
    }

    private static RegistrationRules.Invalid invalid(String message) {
        return new RegistrationRules.Invalid(Map.of("licenceFile", message));
    }
}
