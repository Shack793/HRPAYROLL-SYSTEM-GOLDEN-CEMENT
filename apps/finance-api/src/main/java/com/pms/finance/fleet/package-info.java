/**
 * Company fleet: the plant's own trucks and drivers, and appointments for trucks going out (a
 * raw-material pickup, a finished-product delivery against a confirmed order, or another errand).
 * A truck with lapsed papers, a driver with a lapsed licence or an overlapping booking is refused.
 * Raw-material pickups leave and return through the weighbridge; other trips through the gate.
 */
@ApplicationModule(displayName = "Fleet and appointments")
package com.pms.finance.fleet;

import org.springframework.modulith.ApplicationModule;
