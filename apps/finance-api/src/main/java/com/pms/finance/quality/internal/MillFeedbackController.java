// Lab results out of specification at the mill, for the control room to act on and acknowledge.
package com.pms.finance.quality.internal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Mill feedback", description = "Lab results that call for a mill adjustment")
@RestController
@RequestMapping("/api/v1/quality/feedback")
@PreAuthorize("hasAnyAuthority('PERM_QUALITY_VIEW', 'PERM_FINISHED_GOODS_MANAGE')")
class MillFeedbackController {

    private final Dispatch dispatch;

    MillFeedbackController(Dispatch dispatch) {
        this.dispatch = dispatch;
    }

    record Note(String note) {
    }

    @GetMapping
    List<Dispatch.FeedbackView> millFeedbackList(@RequestParam(required = false) String status) {
        return dispatch.feedback(status);
    }

    @Operation(summary = "The mill was adjusted: say what was done")
    @PostMapping("/{id}/acknowledge")
    @PreAuthorize("hasAnyAuthority('PERM_QUALITY_RECORD', 'PERM_FINISHED_GOODS_MANAGE')")
    Dispatch.FeedbackView millFeedbackAcknowledge(@PathVariable UUID id, @RequestBody Note in) {
        return dispatch.acknowledge(id, in == null ? null : in.note());
    }
}
