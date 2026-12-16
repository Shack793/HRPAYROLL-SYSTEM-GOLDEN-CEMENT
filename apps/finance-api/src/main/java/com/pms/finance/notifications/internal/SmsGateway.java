package com.pms.finance.notifications.internal;

import com.pms.finance.platform.Json;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SMS delivery. Without a gateway URL the message is only logged. With one, it is sent as a JSON
 * POST {@code {"sender","recipient","message"}} with a bearer key, the shape most Ghanaian SMS
 * gateways (Hubtel, Arkesel, mNotify) accept through a small adapter.
 */
@Component
public class SmsGateway {

    private static final Logger log = LoggerFactory.getLogger(SmsGateway.class);

    private final String url;
    private final String apiKey;
    private final Json json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public SmsGateway(@Value("${finance.sms.url:}") String url, @Value("${finance.sms.api-key:}") String apiKey, Json json) {
        this.json = json;
        this.url = url;
        this.apiKey = apiKey;
    }

    public void send(String to, String message, String senderId) {
        if (url == null || url.isBlank()) {
            log.info("SMS to {} ({}): {} characters, not sent (no gateway configured)", mask(to), senderId, message == null ? 0 : message.length());
            return;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sender", senderId);
        payload.put("recipient", to);
        payload.put("message", message);
        String body = json.write(payload);
        try {
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 300) {
                throw new IllegalStateException("SMS gateway answered " + res.statusCode());
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("SMS gateway unreachable: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private static String mask(String number) {
        return number == null || number.length() <= 3 ? "***" : "***" + number.substring(number.length() - 3);
    }
}
