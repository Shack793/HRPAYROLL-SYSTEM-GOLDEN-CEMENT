package com.pms.finance.platform;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Service configuration ({@code finance.*} in application.yml). Business settings live in {@code SettingsService}. */
@ConfigurationProperties("finance")
public record FinanceProperties(
        @DefaultValue("GHS") String baseCurrency,
        @DefaultValue("Africa/Accra") String timeZone,
        @DefaultValue("http://localhost:3000") String publicBaseUrl,
        @DefaultValue Security security,
        @DefaultValue Documents documents,
        @DefaultValue Jobs jobs,
        @DefaultValue Evat evat,
        @DefaultValue Seed seed,
        @DefaultValue Identity identity) {

    /**
     * Step-up: approvals and staff changes may require a token whose {@code acr} shows a second factor.
     * {@code requireMfa}: staff (anyone with a role other than customer) must have signed in with a second
     * factor for every request; customers and other modules' service accounts are not affected.
     * {@code walletStepUp}: a distributor spends wallet money (pays an order from it, sends an order it pays) only
     * with a fresh second factor, one that is at most {@code walletStepUpMinutes} old.
     */
    public record Security(
            @DefaultValue("false") boolean requireStepUp,
            @DefaultValue("2") String stepUpAcr,
            @DefaultValue("finance-api") String clientId,
            @DefaultValue("false") boolean requireMfa,
            @DefaultValue RateLimit rateLimit,
            @DefaultValue("false") boolean walletStepUp,
            @DefaultValue("15") int walletStepUpMinutes) {
    }

    /**
     * Requests per minute, per signed-in person, per service account and per address for the public
     * endpoints (document checks, account links). Counted on each instance.
     */
    public record RateLimit(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("600") int perUser,
            @DefaultValue("1200") int perService,
            @DefaultValue("60") int perAddress,
            @DefaultValue("2097152") long maxJsonBytes) {
    }

    public record Documents(@DefaultValue(".documents") String directory) {
    }

    public record Jobs(@DefaultValue("true") boolean enabled) {
    }

    /** GRA E-VAT: certified invoicing. {@code mode}: sandbox (simulated signatures) or live. */
    public record Evat(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("sandbox") String mode,
            @DefaultValue("") String baseUrl,
            @DefaultValue("") String apiKey,
            @DefaultValue("") String companyTin) {
    }

    /**
     * Keycloak's admin API, used only by staff management. {@code clientId} is a confidential client whose
     * service account holds realm-management user roles in this realm only (never the master realm).
     */
    public record Identity(
            @DefaultValue("http://localhost:8180") String adminUrl,
            @DefaultValue("pms") String realm,
            @DefaultValue("finance-admin") String clientId,
            @DefaultValue("") String clientSecret) {
    }

    /** Demo data for local development: customers, price lists, products, sample postings. */
    public record Seed(@DefaultValue("false") boolean demoData) {
    }
}
