package com.pms.finance.meet.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The video server reports who came and went. Signed with the shared secret; anything else is turned away. */
@RestController
class MeetWebhookController {

    private static final Logger log = LoggerFactory.getLogger(MeetWebhookController.class);
    private final MeetService meet;

    MeetWebhookController(MeetService meet) {
        this.meet = meet;
    }

    @PostMapping(value = "/api/v1/public/meet/livekit", consumes = {"application/webhook+json", "application/json"})
    ResponseEntity<Void> receive(@RequestHeader(value = "Authorization", required = false) String authorization,
                                 @RequestBody String body) {
        try {
            meet.webhook(authorization, body);
            return ResponseEntity.ok().build();
        } catch (SecurityException e) {
            log.warn("eMeet webhook refused: {}", e.getMessage());
            return ResponseEntity.status(401).build();
        }
    }
}
