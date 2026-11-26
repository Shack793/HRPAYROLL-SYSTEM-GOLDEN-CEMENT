package com.pms.finance.platform.idempotency;

import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.error.BusinessRuleException;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes integration calls safe to retry. The first call with an {@code Idempotency-Key} runs and
 * its response is stored in the same transaction; a repeat with the same key and body returns the
 * stored response; the same key with a different body is refused.
 */
@Service
public class IdempotencyService {

    private final JdbcClient jdbc;
    private final Json json;

    public IdempotencyService(JdbcClient jdbc, Json json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public <T> Outcome<T> execute(String scope, String key, Object request, Class<T> responseType, Supplier<T> action) {
        if (key == null || key.isBlank() || key.length() > 200) {
            throw new BusinessRuleException("IDEMPOTENCY_KEY_REQUIRED",
                    "Send an Idempotency-Key header (a UUID) with this request.");
        }
        String requestHash = Ids.sha256Hex(json.write(request));
        int inserted = jdbc.sql("""
                INSERT INTO platform.idempotency_keys (scope, key, request_hash) VALUES (:scope, :key, :hash)
                ON CONFLICT (scope, key) DO NOTHING
                """).param("scope", scope).param("key", key).param("hash", requestHash).update();
        if (inserted == 1) {
            T response = action.get();
            jdbc.sql("UPDATE platform.idempotency_keys SET response = CAST(:response AS jsonb) WHERE scope = :scope AND key = :key")
                    .param("response", json.write(response)).param("scope", scope).param("key", key).update();
            return new Outcome<>(response, false);
        }
        Stored stored = jdbc.sql("SELECT request_hash, response::text AS response FROM platform.idempotency_keys WHERE scope = :scope AND key = :key FOR UPDATE")
                .param("scope", scope).param("key", key).query(Stored.class).single();
        if (!stored.requestHash().equals(requestHash)) {
            throw new BusinessRuleException("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used for a different request.");
        }
        if (stored.response() == null) {
            throw new BusinessRuleException("IDEMPOTENCY_IN_PROGRESS", "The first request with this key has not finished.");
        }
        return new Outcome<>(json.read(stored.response(), responseType), true);
    }

    public record Outcome<T>(T response, boolean replayed) {
    }

    record Stored(String requestHash, String response) {
    }
}
