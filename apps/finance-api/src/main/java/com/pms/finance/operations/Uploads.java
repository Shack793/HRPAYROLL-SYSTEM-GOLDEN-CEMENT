// Checks uploaded evidence files by their content and serves them back as downloads only.
package com.pms.finance.operations;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.files.FileGuard;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

public final class Uploads {

    public static final long MOST_BYTES = 5L * 1024 * 1024;

    public record Upload(String name, String type, byte[] bytes, String sha256) {
    }

    private Uploads() {
    }

    public static Upload check(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("FILE_REQUIRED", "Choose a file to attach.");
        }
        if (file.getSize() > MOST_BYTES) {
            throw new BusinessRuleException("FILE_TOO_BIG", "Attach a file of 5 MB or less.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("FILE_UNREADABLE", "The file could not be read.");
        }
        String type = sniff(bytes);
        if (type == null) {
            throw new BusinessRuleException("FILE_TYPE", "Attach a PDF or a photo (JPG, PNG or WebP).");
        }
        FileGuard.check(file.getOriginalFilename(), bytes, Set.of("image/jpeg", "image/png", "image/webp", "application/pdf"), MOST_BYTES);
        return new Upload(name(file.getOriginalFilename(), type), type, bytes, Ids.sha256Hex(bytes));
    }

    public static ResponseEntity<byte[]> download(String name, String type, byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "sandbox; default-src 'none'")
                .cacheControl(CacheControl.noStore())
                .body(bytes);
    }

    static String sniff(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G' && d[4] == 0x0D && d[5] == 0x0A) {
            return "image/png";
        }
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') {
            return "image/webp";
        }
        if (d.length >= 5 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F' && d[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    static String name(String original, String type) {
        String extension = switch (type) {
            case "application/pdf" -> ".pdf";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
        String base = original == null ? "" : original.replaceAll(".*[/\\\\]", "").replaceAll("\\.[^.]*$", "");
        base = base.replaceAll("[^\\p{L}\\p{N} ._()-]", "").replaceAll("\\s+", " ").strip();
        if (base.isEmpty() || base.chars().allMatch(c -> c == '.')) {
            base = "evidence";
        }
        if (base.length() > 100) {
            base = base.substring(0, 100);
        }
        return base + extension;
    }
}
