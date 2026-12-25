// The photo of a loaded cement truck, which the warehouse takes when it marks the truck loaded at the loading bay.
package com.pms.finance.inventory;

import java.util.UUID;

public interface LoadingPhotosApi {

    void keep(UUID slipId, String photo, boolean required);
}
