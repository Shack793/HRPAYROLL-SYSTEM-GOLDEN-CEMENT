package com.pms.finance.platform.settings;

import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Typed business settings with defaults, validation and an audit trail of every change. */
@Service
public class SettingsService {

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    public SettingsService(JdbcClient jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public String text(SettingKey key) {
        return raw(key);
    }

    public int integer(SettingKey key) {
        return Integer.parseInt(raw(key).trim());
    }

    public BigDecimal decimal(SettingKey key) {
        return new BigDecimal(raw(key).trim());
    }

    public boolean flag(SettingKey key) {
        return Boolean.parseBoolean(raw(key).trim());
    }

    public Optional<LocalDate> date(SettingKey key) {
        String v = raw(key).trim();
        return v.isEmpty() ? Optional.empty() : Optional.of(LocalDate.parse(v));
    }

    public List<SettingView> all() {
        Map<String, Row> stored = jdbc.sql("SELECT key, value, updated_by, updated_at FROM platform.settings")
                .query(Row.class).list().stream().collect(Collectors.toMap(Row::key, r -> r));
        return Arrays.stream(SettingKey.values()).map(k -> {
            Row r = stored.get(k.key());
            return new SettingView(k.key(), k.group(), k.label(), k.type().name(), k.description(), k.choices(),
                    r != null ? r.value() : k.defaultValue(), k.defaultValue(),
                    r != null ? r.updatedBy() : null, r != null ? r.updatedAt() : null);
        }).toList();
    }

    @Transactional
    public SettingView update(String keyName, String value) {
        SettingKey key = Arrays.stream(SettingKey.values()).filter(k -> k.key().equals(keyName)).findFirst()
                .orElseThrow(() -> new BusinessRuleException("UNKNOWN_SETTING", "There is no setting called " + keyName));
        String clean = validate(key, value == null ? "" : value.trim());
        String old = raw(key);
        jdbc.sql("""
                INSERT INTO platform.settings (key, value, updated_by, updated_at) VALUES (:key, :value, :by, now())
                ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_by = EXCLUDED.updated_by, updated_at = now()
                """).param("key", key.key()).param("value", clean).param("by", CurrentUserProvider.current().label()).update();
        audit.record("setting.changed", "setting", key.key(), Map.of("value", old), Map.of("value", clean));
        cache.put(key.key(), clean);
        return all().stream().filter(s -> s.key().equals(key.key())).findFirst().orElseThrow();
    }

    private String raw(SettingKey key) {
        if (!loaded) {
            reload();
        }
        return cache.getOrDefault(key.key(), key.defaultValue());
    }

    public void reload() {
        cache.clear();
        jdbc.sql("SELECT key, value FROM platform.settings").query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list().forEach(e -> cache.put(e.getKey(), e.getValue()));
        loaded = true;
    }

    private static String validate(SettingKey key, String value) {
        try {
            switch (key.type()) {
                case INTEGER -> {
                    if (Integer.parseInt(value) < 0) {
                        throw new NumberFormatException();
                    }
                }
                case DECIMAL -> {
                    if (new BigDecimal(value).signum() < 0) {
                        throw new NumberFormatException();
                    }
                }
                case BOOLEAN -> {
                    if (!value.equals("true") && !value.equals("false")) {
                        throw new NumberFormatException();
                    }
                }
                case DATE -> {
                    if (!value.isEmpty()) {
                        LocalDate.parse(value);
                    }
                }
                case CHOICE -> {
                    if (!key.choices().contains(value)) {
                        throw new NumberFormatException();
                    }
                }
                case TEXT -> {
                    if (value.length() > 500) {
                        throw new NumberFormatException();
                    }
                }
            }
            return value;
        } catch (NumberFormatException | DateTimeParseException e) {
            throw new BusinessRuleException("INVALID_SETTING", "That is not a valid value for " + key.label() + ".");
        }
    }

    public record SettingView(String key, String group, String label, String type, String description,
                              List<String> choices, String value, String defaultValue, String updatedBy,
                              OffsetDateTime updatedAt) {
    }

    record Row(String key, String value, String updatedBy, OffsetDateTime updatedAt) {
    }
}
