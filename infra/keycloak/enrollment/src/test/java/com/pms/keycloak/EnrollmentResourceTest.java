package com.pms.keycloak;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import jakarta.ws.rs.WebApplicationException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.events.EventBuilder;
import org.keycloak.models.*;
import org.keycloak.models.credential.OTPCredentialModel;
import org.keycloak.models.utils.TimeBasedOTP;
import org.keycloak.representations.AccessToken;
import org.keycloak.services.managers.AuthenticationManager.AuthResult;
import org.keycloak.utils.CredentialHelper;

class EnrollmentResourceTest {
    private final KeycloakSession session = mock(KeycloakSession.class, RETURNS_DEEP_STUBS);
    private final RealmModel realm = mock(RealmModel.class);
    private final UserModel user = mock(UserModel.class, RETURNS_DEEP_STUBS);
    private final UserSessionModel login = mock(UserSessionModel.class);
    private final SingleUseObjectProvider cache = mock(SingleUseObjectProvider.class);
    private final Map<String, Map<String, String>> values = new HashMap<>();
    private final AccessToken token = new AccessToken();
    private EnrollmentResource resource;
    private static final String KEY = "pms-otp:realm:login";
    private static final String SECRET = "0123456789abcdefghij";

    @BeforeEach void setup() {
        when(session.getContext().getRealm()).thenReturn(realm);
        when(realm.getId()).thenReturn("realm");
        when(realm.getOTPPolicy()).thenReturn(OTPPolicy.DEFAULT_POLICY);
        when(session.singleUseObjects()).thenReturn(cache);
        doReturn(mock(org.keycloak.services.managers.BruteForceProtector.class)).when(session).getProvider(org.keycloak.services.managers.BruteForceProtector.class);
        when(login.getId()).thenReturn("login");
        when(login.getStarted()).thenReturn((int) Instant.now().getEpochSecond());
        when(user.getId()).thenReturn("user");
        when(user.credentialManager().getStoredCredentialsByTypeStream("otp")).thenAnswer(i -> Stream.empty());
        doAnswer(i -> { values.put(i.getArgument(0), i.getArgument(2)); return null; }).when(cache).put(anyString(), anyLong(), anyMap());
        when(cache.get(anyString())).thenAnswer(i -> values.get(i.getArgument(0)));
        when(cache.remove(anyString())).thenAnswer(i -> values.remove(i.getArgument(0)));
        resource = spy(new EnrollmentResource(session));
        doReturn(new AuthResult(user, login, token, null)).when(resource).authenticate();
    }

    private void pending(int attempts, long remaining) {
        values.put(KEY, Map.of("id", "challenge", "user", "user", "secret", SECRET, "attempts", "" + attempts,
                "expires", "" + (Instant.now().getEpochSecond() + remaining)));
    }
    private void assertProblem(int status, String code, Runnable action) {
        WebApplicationException error = assertThrows(WebApplicationException.class, action::run);
        assertEquals(status, error.getResponse().getStatus());
        assertEquals(code, ((Map<?, ?>) error.getResponse().getEntity()).get("code"));
    }
    @Test void wrongCodeKeepsTheSameChallengeAndCountsAttempts() {
        pending(0, 240);
        assertProblem(400, "INVALID_CODE", () -> resource.verify(new EnrollmentResource.Verification("challenge", "bad", "Phone")));
        assertEquals("1", values.get(KEY).get("attempts"));
        assertEquals(SECRET, values.get(KEY).get("secret"));
        verify(user.credentialManager(), never()).createStoredCredential(any());
    }
    @Test void fifthIncorrectCodeInvalidatesSetup() {
        pending(4, 240);
        assertProblem(410, "SETUP_EXPIRED", () -> resource.verify(new EnrollmentResource.Verification("challenge", "bad", "Phone")));
        assertFalse(values.containsKey(KEY));
    }
    @Test void expiredOrMismatchedChallengeCannotEnroll() {
        pending(0, -1);
        assertProblem(410, "SETUP_EXPIRED", () -> resource.verify(new EnrollmentResource.Verification("challenge", "123456", "Phone")));
        pending(0, 240);
        assertProblem(410, "SETUP_EXPIRED", () -> resource.verify(new EnrollmentResource.Verification("another-session", "123456", "Phone")));
    }
    @Test void validCodeCreatesOneCredentialAndCannotBeReplayed() {
        pending(0, 240);
        String code = new TimeBasedOTP().generateTOTP(SECRET);
        try (var helper = mockStatic(CredentialHelper.class); var events = mockConstruction(EventBuilder.class,
                withSettings().defaultAnswer(RETURNS_SELF), (mock, context) -> {})) {
            helper.when(() -> CredentialHelper.createOTPCredential(eq(session), eq(realm), eq(user), eq(code), any(OTPCredentialModel.class))).thenReturn(true);
            assertEquals(200, resource.verify(new EnrollmentResource.Verification("challenge", code, "My phone")).getStatus());
            helper.verify(() -> CredentialHelper.createOTPCredential(eq(session), eq(realm), eq(user), eq(code), any(OTPCredentialModel.class)), times(1));
            verify(user).removeRequiredAction(UserModel.RequiredAction.CONFIGURE_TOTP);
            assertProblem(410, "SETUP_EXPIRED", () -> resource.verify(new EnrollmentResource.Verification("challenge", code, "My phone")));
        }
    }
    @Test void staleAuthenticationCannotStartEnrollment() {
        token.setAuth_time(Instant.now().getEpochSecond() - 301);
        assertProblem(403, "REAUTH_REQUIRED", resource::begin);
        verify(cache, never()).put(anyString(), anyLong(), anyMap());
    }
    @Test void cancellationOnlyRemovesPendingSetup() {
        pending(0, 240);
        assertEquals(200, resource.cancel().getStatus());
        assertFalse(values.containsKey(KEY));
        verify(user.credentialManager(), never()).removeStoredCredentialById(anyString());
    }
    @Test void incorrectConfirmationNeverIssuesProof() {
        when(user.credentialManager().getStoredCredentialsByTypeStream("otp")).thenAnswer(i -> Stream.of(OTPCredentialModel.createFromPolicy(realm, SECRET)));
        assertProblem(400, "INVALID_CODE", () -> resource.confirm(new EnrollmentResource.Confirmation("123456")));
        verify(session.tokens(), never()).encode(any());
        verify(session.getProvider(org.keycloak.services.managers.BruteForceProtector.class)).failedLogin(eq(realm), eq(user), any(), any(), any());
    }
    @Test void successfulConfirmationIssuesWalletOnlySessionBoundProof() {
        when(user.credentialManager().getStoredCredentialsByTypeStream("otp")).thenAnswer(i -> Stream.of(OTPCredentialModel.createFromPolicy(realm, SECRET)));
        when(user.credentialManager().isValid(any(UserCredentialModel.class))).thenReturn(true);
        when(session.tokens().encode(any())).thenReturn("signed-proof");
        token.issuer("https://id.example/realms/pms");
        try (var events = mockConstruction(EventBuilder.class, withSettings().defaultAnswer(RETURNS_SELF), (mock, context) -> {})) {
            var answer = resource.confirm(new EnrollmentResource.Confirmation("123456"));
            assertEquals("signed-proof", ((Map<?, ?>) answer.getEntity()).get("proof"));
            var captured = org.mockito.ArgumentCaptor.forClass(org.keycloak.Token.class);
            verify(session.tokens()).encode(captured.capture());
            var proof = (org.keycloak.representations.JsonWebToken) captured.getValue();
            assertEquals("wallet-payment", proof.getOtherClaims().get("purpose"));
            assertEquals("login", proof.getOtherClaims().get("sid"));
            assertEquals("user", proof.getSubject());
            assertEquals(900, proof.getExp() - proof.getIat());
            assertEquals(org.keycloak.TokenCategory.ACCESS, proof.getCategory());
            assertNull(proof.getOtherClaims().get("acr"));
        }
    }

    @Test void confirmationRequiresAnEnrolledAuthenticator() {
        assertProblem(409, "AUTHENTICATOR_REQUIRED", () -> resource.confirm(new EnrollmentResource.Confirmation("123456")));
        verify(session.tokens(), never()).encode(any());
    }
    @Test void fiveFailedCodesLockWalletConfirmation() {
        values.put("pms-wallet-failures:realm:user", Map.of("count", "5"));
        assertProblem(429, "TOO_MANY_ATTEMPTS", () -> resource.confirm(new EnrollmentResource.Confirmation("123456")));
        verify(session.tokens(), never()).encode(any());
    }

    @Test void disablingWithAnIncorrectCodePreservesAllDevices() {
        var device = OTPCredentialModel.createFromPolicy(realm, SECRET);
        device.setId("phone");
        when(user.credentialManager().getStoredCredentialsByTypeStream("otp")).thenAnswer(i -> Stream.of(device));
        assertProblem(400, "INVALID_CODE", () -> resource.disable(new EnrollmentResource.Confirmation("123456")));
        verify(user.credentialManager(), never()).removeStoredCredentialById(anyString());
    }
    @Test void disablingRemovesOnlyOtpDevicesAndPreservesRequiredActions() {
        var first = OTPCredentialModel.createFromPolicy(realm, SECRET);
        first.setId("phone-one");
        var second = OTPCredentialModel.createFromPolicy(realm, SECRET);
        second.setId("phone-two");
        when(user.credentialManager().getStoredCredentialsByTypeStream("otp")).thenAnswer(i -> Stream.of(first, second));
        when(user.credentialManager().isValid(any(UserCredentialModel.class))).thenReturn(true);
        try (var events = mockConstruction(EventBuilder.class, withSettings().defaultAnswer(RETURNS_SELF), (mock, context) -> {})) {
            assertEquals(false, ((Map<?, ?>) resource.disable(new EnrollmentResource.Confirmation("123456")).getEntity()).get("enabled"));
            verify(user.credentialManager()).removeStoredCredentialById("phone-one");
            verify(user.credentialManager()).removeStoredCredentialById("phone-two");
            verify(user.credentialManager(), times(2)).removeStoredCredentialById(anyString());
            verify(user, never()).removeRequiredAction(UserModel.RequiredAction.CONFIGURE_TOTP);
            verify(events.constructed().getFirst()).event(org.keycloak.events.EventType.REMOVE_TOTP);
        }
    }

}
