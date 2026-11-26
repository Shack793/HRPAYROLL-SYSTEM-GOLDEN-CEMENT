/**
 * Banking: bank and mobile-money accounts, statement imports (CSV or Excel), matching suggestions
 * with a confidence score, and confirmation. A confirmed money-in line becomes a receipt; a line that
 * matches a receipt already recorded (for example a MoMo settlement) is reconciled without posting.
 * Nothing posts until someone confirms it.
 */
@ApplicationModule(displayName = "Banking")
package com.pms.finance.banking;

import org.springframework.modulith.ApplicationModule;
