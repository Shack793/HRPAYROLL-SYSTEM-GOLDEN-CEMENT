package com.pms.finance.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Demo and test addresses are held, real ones go out. */
class ReservedAddressTest {

    @Test
    void reservedTestDomainsAreNeverSent() {
        assertThat(NotificationService.reserved("accounts@tema-depot.example")).isTrue();
        assertThat(NotificationService.reserved("officer@pms.local")).isTrue();
        assertThat(NotificationService.reserved("someone@example.com")).isTrue();
        assertThat(NotificationService.reserved("kojo@customer.example")).isTrue();
        assertThat(NotificationService.reserved("a@b.test")).isTrue();
        assertThat(NotificationService.reserved("no-at-sign")).isTrue();
        assertThat(NotificationService.reserved("")).isTrue();
        assertThat(NotificationService.reserved(null)).isTrue();
    }

    @Test
    void realAddressesAreSent() {
        assertThat(NotificationService.reserved("buyer@gmail.com")).isFalse();
        assertThat(NotificationService.reserved("Accounts@GoldenCementGhana.com")).isFalse();
        assertThat(NotificationService.reserved("no-reply@staff.goldencementghana.com")).isFalse();
        assertThat(NotificationService.reserved("info@nicktcscangambia.gm")).isFalse();
        assertThat(NotificationService.reserved("ops@examples.com")).isFalse();
    }

    @Test
    void messageIdsUseTheSendersDomain() {
        String id = NotificationService.messageId("No-Reply@Staff.GoldenCementGhana.com");
        assertThat(id).matches("<[0-9a-f-]{36}@staff\\.goldencementghana\\.com>");
        assertThat(NotificationService.messageId("no-reply@staff.goldencementghana.com")).isNotEqualTo(id);
        assertThat(NotificationService.messageId("finance")).endsWith("@localhost>");
    }
}
