package com.pms.finance.billing.internal;

import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * GRA E-VAT: VAT invoices from a certified invoicing system carry the authority's signature and QR
 * code. {@code sandbox} mode produces a clearly marked simulated signature so the whole flow can be
 * exercised before GRA onboarding; {@code live} mode posts to the configured E-VAT endpoint.
 * The live payload must be aligned with the specification GRA issues at onboarding.
 */
@Component
public class EvatService {

    private final FinanceProperties properties;
    private final Json json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public EvatService(FinanceProperties properties, Json json) {
        this.properties = properties;
        this.json = json;
    }

    public Result sign(Invoice invoice) {
        if (!"live".equalsIgnoreCase(properties.evat().mode())) {
            String digest = Ids.sha256Hex(json.write(invoice));
            String reference = "SANDBOX-" + digest.substring(0, 12).toUpperCase();
            return new Result(reference, digest.substring(0, 32).toUpperCase(),
                    "GRA-EVAT-SANDBOX|" + invoice.invoiceNo() + "|" + reference + "|" + invoice.total().toPlainString());
        }
        if (properties.evat().baseUrl().isBlank()) {
            throw new IllegalStateException("E-VAT is in live mode but no endpoint is configured (finance.evat.base-url)");
        }
        try {
            HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(properties.evat().baseUrl() + "/invoices"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + properties.evat().apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(json.write(invoice))).build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() >= 300) {
                throw new IllegalStateException("E-VAT answered " + res.statusCode() + ": " + res.body());
            }
            Map<String, Object> body = json.readMap(res.body());
            return new Result(String.valueOf(body.get("reference")), String.valueOf(body.get("signature")),
                    String.valueOf(body.getOrDefault("qr", body.get("reference"))));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("E-VAT unreachable: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    public record Invoice(String sellerTin, String invoiceNo, LocalDate invoiceDate, String buyerTin, String buyerName,
                          BigDecimal subtotal, Map<String, BigDecimal> levies, BigDecimal total, List<EvatLine> lines) {
    }

    public record EvatLine(String description, BigDecimal quantity, String uom, BigDecimal unitPrice, BigDecimal net) {
    }

    public record Result(String reference, String signature, String qrText) {
    }
}
