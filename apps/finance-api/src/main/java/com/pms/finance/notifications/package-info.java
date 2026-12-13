/**
 * Notifications: e-mail and SMS through an outbox. Messages are queued in the caller's transaction
 * and sent by a job with retries, so nothing is lost when a gateway is down. With sending switched
 * off in Settings, messages stay visible in the outbox.
 */
@ApplicationModule(displayName = "Notifications")
package com.pms.finance.notifications;

import org.springframework.modulith.ApplicationModule;
