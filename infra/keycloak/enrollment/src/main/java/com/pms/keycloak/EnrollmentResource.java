package com.pms.keycloak;

import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.representations.JsonWebToken;
import org.keycloak.services.managers.BruteForceProtector;
import java.util.Set;
import org.keycloak.models.*;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.models.utils.HmacOTP;
import org.keycloak.models.utils.TimeBasedOTP;
import org.keycloak.services.managers.AppAuthManager;
import org.keycloak.services.managers.AuthenticationManager.AuthResult;
import org.keycloak.utils.CredentialHelper;
import org.keycloak.utils.TotpUtils;

/** Self-service authenticator management. No admin credentials, password grants or client-supplied OTP secrets. */
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public final class EnrollmentResource {
    static final int TTL = 300;
    private final KeycloakSession session;
    public EnrollmentResource(KeycloakSession session) { this.session = session; }

    AuthResult authenticate() {
        AuthResult auth = new AppAuthManager.BearerTokenAuthenticator(session).authenticate();
        if (auth == null || auth.session() == null || !auth.user().isEnabled())
            throw problem(401, "SIGNED_OUT", "Sign in again to manage your authenticator.");
        // Only this confidential web client may invoke enrollment; service-account and offline tokens are refused.
        if (!"finance-web".equals(auth.token().getIssuedFor()) || auth.session().isOffline())
            throw problem(403, "FORBIDDEN", "This sign-in cannot manage authenticators.");
        return auth;
    }

    private boolean hasOtp(AuthResult auth) {
        return auth.user().credentialManager().getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE).findAny().isPresent();
    }

    private void recent(AuthResult auth) {
        Long time = auth.token().getAuth_time();
        long authenticated = time == null ? auth.session().getStarted() : time;
        if (Instant.now().getEpochSecond() - authenticated > TTL || (hasOtp(auth) && !"2".equals(auth.token().getAcr())))
            throw problem(403, "REAUTH_REQUIRED", "Confirm your sign-in before adding an authenticator.");
    }

    @GET public Response status() {
        AuthResult auth = authenticate();
        var devices = auth.user().credentialManager().getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE)
                .map(c -> Map.of("id", c.getId(), "name", c.getUserLabel() == null ? "Authenticator app" : c.getUserLabel())).toList();
        return response(Map.of("enabled", !devices.isEmpty(), "devices", devices, "digits", session.getContext().getRealm().getOTPPolicy().getDigits()));
    }

    private String key(AuthResult auth) { return "pms-otp:" + session.getContext().getRealm().getId() + ":" + auth.session().getId(); }

    @POST @Path("begin") public Response begin() {
        AuthResult auth = authenticate();
        recent(auth);
        RealmModel realm = session.getContext().getRealm();
        if (!"totp".equals(realm.getOTPPolicy().getType()))
            throw problem(409, "POLICY_UNSUPPORTED", "Your organisation must enable time-based authenticator codes.");
        // One active enrollment per session. Repeated requests reuse its original expiry and attempt count.
        var cache = session.singleUseObjects();
        Map<String, String> active = cache.get(key(auth));
        if (active != null && Long.parseLong(active.get("expires")) > Instant.now().getEpochSecond())
            return enrollmentResponse(active, realm, auth);
        if (!cache.putIfAbsent(key(auth) + ":start", 2))
            throw problem(429, "TOO_MANY_ATTEMPTS", "Wait a moment before requesting another setup code.");
        String secret = HmacOTP.generateSecret(20);
        String id = UUID.randomUUID().toString();
        Map<String, String> pending = Map.of("id", id, "secret", secret, "user", auth.user().getId(), "attempts", "0",
                "expires", Long.toString(Instant.now().getEpochSecond() + TTL));
        cache.put(key(auth), TTL, pending);
        return enrollmentResponse(pending, realm, auth);
    }

    private Response enrollmentResponse(Map<String, String> pending, RealmModel realm, AuthResult auth) {
        String secret = pending.get("secret");
        return response(Map.of("id", pending.get("id"), "secret", TotpUtils.encode(secret),
                "qr", "data:image/png;base64," + TotpUtils.qrCode(session, secret, realm, auth.user()),
                "digits", realm.getOTPPolicy().getDigits(), "period", realm.getOTPPolicy().getPeriod(), "expiresIn", Long.parseLong(pending.get("expires")) - Instant.now().getEpochSecond()));
    }

    public record Verification(String id, String code, String name) { }

    @POST @Path("verify") public Response verify(Verification input) {
        AuthResult auth = authenticate();
        recent(auth);
        var cache = session.singleUseObjects();
        // Atomic removal stops concurrent verification and replay. A failed code gets the remaining lifetime only.
        Map<String, String> pending = cache.remove(key(auth));
        if (pending == null) throw problem(410, "SETUP_EXPIRED", "This setup has expired. Start again for a new QR code.");
        long remaining = Long.parseLong(pending.get("expires")) - Instant.now().getEpochSecond();
        if (remaining <= 0 || input == null || !pending.get("id").equals(input.id()) || !pending.get("user").equals(auth.user().getId()))
            throw problem(410, "SETUP_EXPIRED", "This setup has expired. Start again for a new QR code.");
        RealmModel realm = session.getContext().getRealm();
        OTPPolicy policy = realm.getOTPPolicy();
        var credential = OTPCredentialModel.createFromPolicy(realm, pending.get("secret"),
                input.name() == null || input.name().isBlank() ? "Authenticator app" : input.name().trim().substring(0, Math.min(60, input.name().trim().length())));
        boolean valid = input.code() != null && input.code().matches("[0-9]{" + policy.getDigits() + "}")
                && new TimeBasedOTP(policy.getAlgorithm(), policy.getDigits(), policy.getPeriod(), policy.getLookAheadWindow())
                .validateTOTP(input.code(), credential.getDecodedSecret());
        if (!valid) {
            int attempts = Integer.parseInt(pending.get("attempts")) + 1;
            if (attempts < 5) {
                var retry = new HashMap<>(pending);
                retry.put("attempts", Integer.toString(attempts));
                cache.put(key(auth), remaining, retry);
            }
            throw problem(attempts >= 5 ? 410 : 400, attempts >= 5 ? "SETUP_EXPIRED" : "INVALID_CODE",
                    attempts >= 5 ? "Too many incorrect codes. Start again for a new QR code." : "That code didn't work. Enter the current code from your authenticator.");
        }
        if (!CredentialHelper.createOTPCredential(session, realm, auth.user(), input.code(), credential))
            throw problem(409, "SAVE_FAILED", "The authenticator could not be saved. Start setup again.");
        auth.user().removeRequiredAction(UserModel.RequiredAction.CONFIGURE_TOTP);
        new EventBuilder(realm, session).event(EventType.UPDATE_TOTP).user(auth.user()).session(auth.session()).client(auth.client()).success();
        return response(Map.of("enabled", true));
    }

    public record Confirmation(String code) { }
    public static class WalletProofToken extends JsonWebToken {
        @Override public org.keycloak.TokenCategory getCategory() { return org.keycloak.TokenCategory.ACCESS; }
    }

    /** Verify an existing authenticator without starting a new login or elevating the access token. */
    @POST @Path("confirm") public Response confirm(Confirmation input) {
        AuthResult auth = authenticate();
        verifyExistingCode(auth, input == null ? null : input.code());
        RealmModel realm = session.getContext().getRealm();
        long now = Instant.now().getEpochSecond();
        JsonWebToken proof = new WalletProofToken().id(UUID.randomUUID().toString()).subject(auth.user().getId())
                .issuer(auth.token().getIssuer()).audience("finance-api").issuedFor("finance-web")
                .type("pms-wallet-confirmation").iat(now).exp(now + 900);
        proof.setOtherClaims("sid", auth.session().getId());
        proof.setOtherClaims("purpose", "wallet-payment");
        new EventBuilder(realm, session).event(EventType.CUSTOM_REQUIRED_ACTION).user(auth.user()).session(auth.session())
                .client(auth.client()).detail("custom_required_action", "wallet-confirmation").success();
        return response(Map.of("proof", session.tokens().encode(proof), "confirmedUntil", Instant.ofEpochSecond(now + 900).toString()));
    }

    private void verifyExistingCode(AuthResult auth, String code) {
        RealmModel realm = session.getContext().getRealm();
        BruteForceProtector bruteForce = session.getProvider(BruteForceProtector.class);
        if (bruteForce.isTemporarilyDisabled(session, realm, auth.user()) || bruteForce.isPermanentlyLockedOut(session, realm, auth.user()))
            throw problem(429, "TOO_MANY_ATTEMPTS", "Too many incorrect codes. Wait a few minutes before trying again.");
        var cache = session.singleUseObjects();
        String failures = "pms-wallet-failures:" + realm.getId() + ":" + auth.user().getId();
        Map<String, String> previous = cache.get(failures);
        if (previous != null && Integer.parseInt(previous.get("count")) >= 5)
            throw problem(429, "TOO_MANY_ATTEMPTS", "Too many incorrect codes. Wait five minutes before trying again.");
        if (!hasOtp(auth)) throw problem(409, "AUTHENTICATOR_REQUIRED", "Set up an authenticator app before continuing.");
        boolean valid = code != null && code.matches("[0-9]{" + realm.getOTPPolicy().getDigits() + "}")
                && auth.user().credentialManager().getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE)
                .anyMatch(device -> auth.user().credentialManager().isValid(new UserCredentialModel(device.getId(), OTPCredentialModel.TYPE, code)));
        if (!valid) {
            int count = previous == null ? 1 : Integer.parseInt(previous.get("count")) + 1;
            cache.put(failures, TTL, Map.of("count", Integer.toString(count)));
            bruteForce.failedLogin(realm, auth.user(), session.getContext().getConnection(), session.getContext().getUri(), Set.of());
            throw problem(400, "INVALID_CODE", "That code didn't work or was already used. Enter a new code from your authenticator.");
        }
        cache.remove(failures);
    }

    /** Remove authenticator apps only after proving possession. Required-action and realm policies stay in force. */
    @POST @Path("disable") public Response disable(Confirmation input) {
        AuthResult auth = authenticate();
        verifyExistingCode(auth, input == null ? null : input.code());
        var devices = auth.user().credentialManager().getStoredCredentialsByTypeStream(OTPCredentialModel.TYPE).toList();
        devices.forEach(device -> auth.user().credentialManager().removeStoredCredentialById(device.getId()));
        session.singleUseObjects().remove(key(auth));
        new EventBuilder(session.getContext().getRealm(), session).event(EventType.REMOVE_TOTP)
                .user(auth.user()).session(auth.session()).client(auth.client())
                .detail("credential_type", OTPCredentialModel.TYPE).success();
        return response(Map.of("enabled", false));
    }

    @DELETE public Response cancel() {
        AuthResult auth = authenticate();
        session.singleUseObjects().remove(key(auth));
        return response(Map.of("cancelled", true));
    }

    static Response response(Object body) { return Response.ok(body).type(MediaType.APPLICATION_JSON_TYPE).header("Cache-Control", "no-store").header("Pragma", "no-cache").build(); }
    static WebApplicationException problem(int status, String code, String detail) {
        return new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON_TYPE).entity(Map.of("code", code, "detail", detail))
                .header("Cache-Control", "no-store").build());
    }
}
