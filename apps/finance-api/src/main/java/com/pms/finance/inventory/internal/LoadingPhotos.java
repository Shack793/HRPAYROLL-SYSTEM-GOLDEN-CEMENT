// Photos of loaded cement trucks: checked as real pictures, kept for good, the latest shown on the truck's slip in the warehouse.
package com.pms.finance.inventory.internal;

import com.pms.finance.inventory.LoadingPhotosApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.files.FileGuard;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class LoadingPhotos implements LoadingPhotosApi {

    static final int MOST_BYTES = 3_145_728;
    private static final int MOST_ENCODED = 4_400_000;
    private static final Map<String, String> HEADS = Map.of("data:image/jpeg;base64", "image/jpeg", "data:image/png;base64", "image/png",
            "data:image/webp;base64", "image/webp");
    private static final Set<String> TYPES = Set.copyOf(HEADS.values());

    private final JdbcClient jdbc;

    LoadingPhotos(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void keep(UUID slipId, String photo, boolean required) {
        if (photo == null || photo.isBlank()) {
            if (required) {
                throw new BusinessRuleException("PHOTO_REQUIRED", "Take a photo of the loaded truck.");
            }
            return;
        }
        byte[] bytes = decode(photo.strip());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO inventory.loading_photos (id, slip_id, content_type, bytes, taken_by, taken_name)
                VALUES (:id, :slip, :type, :bytes, :by, :name)
                """).param("id", Ids.newId()).param("slip", slipId).param("type", FileGuard.detect(bytes)).param("bytes", bytes)
                .param("by", u.id()).param("name", u.label()).update();
    }

    @Transactional(readOnly = true)
    Optional<Photo> latest(UUID slipId) {
        return jdbc.sql("""
                SELECT p.content_type, p.bytes, l.slip_no FROM inventory.loading_photos p JOIN sales.loading_slips l ON l.id = p.slip_id
                WHERE p.slip_id = :slip ORDER BY p.taken_at DESC, p.id DESC LIMIT 1
                """).param("slip", slipId).query((rs, i) -> new Photo(rs.getString("content_type"), rs.getBytes("bytes"),
                        "loaded-" + rs.getString("slip_no") + extension(rs.getString("content_type")))).optional();
    }

    private static byte[] decode(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        if (comma < 0 || !HEADS.containsKey(dataUrl.substring(0, comma))) {
            throw new BusinessRuleException("BAD_PHOTO", "Send the photo as a JPEG, PNG or WebP picture.");
        }
        if (dataUrl.length() > MOST_ENCODED) {
            throw new BusinessRuleException("PHOTO_TOO_BIG", "The photo must be under 3 MB.");
        }
        byte[] bytes;
        try {
            bytes = Base64.getMimeDecoder().decode(dataUrl.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("BAD_PHOTO", "The photo could not be read.");
        }
        if (bytes.length > MOST_BYTES) {
            throw new BusinessRuleException("PHOTO_TOO_BIG", "The photo must be under 3 MB.");
        }
        FileGuard.check(null, bytes, TYPES, MOST_BYTES);
        return bytes;
    }

    private static String extension(String type) {
        return switch (type) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };
    }

    record Photo(String contentType, byte[] bytes, String filename) {
    }
}
