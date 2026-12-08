/**
 * Integration: the contract other modules use. REST endpoints secured by Keycloak service accounts
 * (client roles on {@code finance-api}), every write idempotent through an {@code Idempotency-Key},
 * and, with the {@code rabbit} profile, RabbitMQ: finance events out on the {@code finance.events}
 * exchange and payment confirmations in from the Payments module.
 */
@ApplicationModule(displayName = "Integration")
package com.pms.finance.integration;

import org.springframework.modulith.ApplicationModule;
