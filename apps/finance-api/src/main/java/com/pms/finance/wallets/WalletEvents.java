package com.pms.finance.wallets;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

public final class WalletEvents {

    private WalletEvents() {
    }

    @Externalized("finance.events::wallet.balance-low")
    public record BalanceLow(UUID eventId, UUID customerId, String customerName, BigDecimal balance, BigDecimal threshold,
                             OffsetDateTime occurredAt) {
    }
}
