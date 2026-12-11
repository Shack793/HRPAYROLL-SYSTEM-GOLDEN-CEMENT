package com.pms.finance.platform.live;

import com.pms.finance.platform.security.CurrentUser;
import java.util.Set;

/**
 * What a module adds to a person's live connection when they open it: tags such as {@code desk:GATE}. Events sent to a
 * tag with {@link LiveHub#sendTo} reach only the connections that carry it, so each person gets only their own.
 */
public interface LiveAudience {

    Set<String> tags(CurrentUser user);
}
