/**
 * Shared kernel: identifiers, amounts, time, security, audit trail, idempotency, settings, errors,
 * JSON, live updates and scheduling. Every module may use it; it depends on no module.
 */
@ApplicationModule(displayName = "Platform", type = ApplicationModule.Type.OPEN)
package com.pms.finance.platform;

import org.springframework.modulith.ApplicationModule;
