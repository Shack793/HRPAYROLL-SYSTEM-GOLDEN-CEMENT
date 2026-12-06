/**
 * Supply: bulk discharges of raw material, such as a vessel's cargo trucked from the port, a quarry run or a supplier's
 * contract quantity. Every load weighed in for a discharge counts against it: company trucks booked for it, and the
 * supplier's own trucks for its material. When it is finished, what arrived is compared with what was expected, and a
 * difference beyond the tolerance waits for the operations supervisor's sign-off.
 */
@ApplicationModule(displayName = "Supply")
package com.pms.finance.supply;

import org.springframework.modulith.ApplicationModule;
