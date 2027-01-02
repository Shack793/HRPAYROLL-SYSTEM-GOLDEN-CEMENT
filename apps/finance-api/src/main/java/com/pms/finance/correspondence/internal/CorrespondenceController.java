// Correspondence endpoints: incoming and outgoing registers, the general manager's minute, routing and responses, staff inbox, files, letter PDF and reports.
package com.pms.finance.correspondence.internal;

import com.pms.finance.correspondence.internal.Letters.Detail;
import com.pms.finance.correspondence.internal.Letters.InboxItem;
import com.pms.finance.correspondence.internal.Letters.LetterInput;
import com.pms.finance.correspondence.internal.Letters.LetterView;
import com.pms.finance.correspondence.internal.Letters.MinuteInput;
import com.pms.finance.correspondence.internal.Letters.PersonView;
import com.pms.finance.correspondence.internal.Letters.RouteView;
import com.pms.finance.correspondence.internal.Letters.Summary;
import com.pms.finance.platform.Excel;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Correspondence", description = "Incoming and outgoing letter registers, the general manager's minutes, staff routing and reports")
@RestController
@RequestMapping("/api/v1/correspondence")
@PreAuthorize("hasAuthority('PERM_CORRESPONDENCE_VIEW')")
class CorrespondenceController {

    private final Letters letters;
    private final LetterFiles files;
    private final LetterDocuments documents;

    CorrespondenceController(Letters letters, LetterFiles files, LetterDocuments documents) {
        this.letters = letters;
        this.files = files;
        this.documents = documents;
    }

    record CommentInput(UUID routeId, String body) {
    }

    record ReasonInput(String reason) {
    }

    record NoteInput(String note) {
    }

    @Operation(summary = "The sidebar counts: routed letters to act on, letters to send to the GM, waiting for a minute or for approval")
    @GetMapping("/summary")
    Map<String, Object> summary() {
        return letters.counts();
    }

    @Operation(summary = "The choices the forms offer: letter categories, priorities, routing options and whether outgoing letters need approval")
    @GetMapping("/options")
    Map<String, Object> options() {
        return letters.options();
    }

    @Operation(summary = "Internal staff who can be routed a letter (an empty search lists everyone active)")
    @GetMapping("/recipients")
    @PreAuthorize("hasAnyAuthority('PERM_CORRESPONDENCE_MANAGE','PERM_CORRESPONDENCE_MINUTE')")
    List<PersonView> recipients(@RequestParam(required = false) String q) {
        return letters.recipients(q);
    }

    @Operation(summary = "The letter registers, filtered by direction, status, priority, category, text, dates or overdue")
    @GetMapping("/letters")
    PageResult<LetterView> list(@RequestParam(required = false) String direction, @RequestParam(required = false) String status,
                                @RequestParam(required = false) String priority, @RequestParam(required = false) String category,
                                @RequestParam(required = false) String q, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                @RequestParam(required = false) Boolean overdue, @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size) {
        return letters.list(direction, status, priority, category, q, from, to, overdue, page, size);
    }

    @Operation(summary = "Record an incoming letter (direction=IN) or start a draft outgoing letter (direction=OUT)")
    @PostMapping("/letters")
    @ResponseStatus(HttpStatus.CREATED)
    LetterView create(@RequestParam String direction, @RequestBody LetterInput in) {
        return letters.create(direction, in);
    }

    @Operation(summary = "One letter with its routes, minute, responses, trail and attached files; opening a routed letter starts its review")
    @GetMapping("/letters/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        Detail d = letters.detail(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("letter", d.letter());
        out.put("routes", d.routes());
        out.put("entries", d.entries());
        out.put("events", d.events());
        out.put("files", files.files(id));
        out.put("canManage", d.canManage());
        out.put("canMinute", d.canMinute());
        out.put("canAct", d.canAct());
        out.put("myRouteIds", d.myRouteIds());
        return out;
    }

    @Operation(summary = "Change a letter's details while it is still a received/returned incoming letter or a draft/returned outgoing letter")
    @PutMapping("/letters/{id}")
    LetterView update(@PathVariable UUID id, @RequestBody LetterInput in) {
        return letters.update(id, in);
    }

    @Operation(summary = "Send a received or returned incoming letter to the general manager for a minute")
    @PostMapping("/letters/{id}/submit-to-gm")
    LetterView submitToGm(@PathVariable UUID id) {
        return letters.submitToGm(id);
    }

    @Operation(summary = "The general manager's minute: write the note and optionally route the letter to staff")
    @PostMapping("/letters/{id}/minute")
    LetterView minute(@PathVariable UUID id, @RequestBody MinuteInput in) {
        return letters.minute(id, in);
    }

    @Operation(summary = "Return an incoming letter to the secretary with the reason")
    @PostMapping("/letters/{id}/return-to-secretary")
    LetterView returnToSecretary(@PathVariable UUID id, @RequestBody ReasonInput in) {
        return letters.returnToSecretary(id, in == null ? null : in.reason());
    }

    @Operation(summary = "Add a comment to a letter's trail")
    @PostMapping("/letters/{id}/comment")
    Letters.EntryView comment(@PathVariable UUID id, @RequestBody CommentInput in) {
        return letters.comment(id, in == null ? null : in.routeId(), in == null ? null : in.body());
    }

    @Operation(summary = "Close a letter that has been acted on (incoming) or dispatched (outgoing)")
    @PostMapping("/letters/{id}/close")
    LetterView close(@PathVariable UUID id, @RequestBody NoteInput in) {
        return letters.close(id, in == null ? null : in.note());
    }

    @Operation(summary = "Respond to a letter routed to you")
    @PostMapping("/routes/{routeId}/respond")
    RouteView respond(@PathVariable UUID routeId, @RequestBody NoteInput in) {
        return letters.respond(routeId, in == null ? null : in.note());
    }

    @Operation(summary = "Mark your routed action complete (after responding, unless it was for information)")
    @PostMapping("/routes/{routeId}/complete")
    RouteView complete(@PathVariable UUID routeId, @RequestBody NoteInput in) {
        return letters.completeRoute(routeId, in == null ? null : in.note());
    }

    @Operation(summary = "Send a draft or returned outgoing letter for the general manager's approval (or approve it at once when approval is switched off)")
    @PostMapping("/letters/{id}/submit-approval")
    LetterView submitApproval(@PathVariable UUID id, @RequestBody NoteInput in) {
        return letters.submitApproval(id, in == null ? null : in.note());
    }

    @Operation(summary = "The general manager approves an outgoing letter")
    @PostMapping("/letters/{id}/approve")
    LetterView approve(@PathVariable UUID id, @RequestBody NoteInput in) {
        return letters.approve(id, in == null ? null : in.note());
    }

    @Operation(summary = "The general manager returns an outgoing letter to the secretary for changes")
    @PostMapping("/letters/{id}/return")
    LetterView returnOutgoing(@PathVariable UUID id, @RequestBody ReasonInput in) {
        return letters.returnOutgoing(id, in == null ? null : in.reason());
    }

    @Operation(summary = "Record that an approved outgoing letter has been sent out")
    @PostMapping("/letters/{id}/dispatch")
    LetterView dispatch(@PathVariable UUID id, @RequestBody NoteInput in) {
        return letters.dispatch(id, in == null ? null : in.note());
    }

    @Operation(summary = "Letters routed to you (the staff inbox)")
    @GetMapping("/inbox")
    List<InboxItem> inbox(@RequestParam(required = false) String status) {
        return letters.inbox(status);
    }

    @Operation(summary = "Scans, attachments, minute files and reply files on a letter")
    @GetMapping("/letters/{id}/files")
    List<LetterFiles.FileView> files(@PathVariable UUID id) {
        letters.requireRead(id);
        return files.files(id);
    }

    @Operation(summary = "Attach a scan, attachment, minute file or your reply file to a letter")
    @PostMapping(value = "/letters/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    LetterFiles.FileView upload(@PathVariable UUID id, @RequestParam(required = false) String kind,
                                @RequestParam(required = false) UUID routeId, @RequestPart("file") MultipartFile file) {
        return files.upload(id, routeId, kind, file);
    }

    @Operation(summary = "Download a file attached to a letter")
    @GetMapping("/files/{fileId}")
    ResponseEntity<byte[]> download(@PathVariable UUID fileId) {
        return files.download(fileId);
    }

    @Operation(summary = "The letter as a PDF on the company letterhead (drawn on demand)")
    @GetMapping("/letters/{id}/pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        byte[] pdf = documents.pdf(id);
        String name = letters.get(id).referenceNo() + ".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(pdf);
    }

    @Operation(summary = "The first page of the letter PDF drawn as a picture for the on-screen preview")
    @GetMapping("/letters/{id}/page.png")
    ResponseEntity<byte[]> page(@PathVariable UUID id, @RequestParam(defaultValue = "120") int dpi) {
        int d = Math.max(72, Math.min(200, dpi));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(documents.page(id, d));
    }

    @Operation(summary = "Correspondence report: register counts, overdue letters and actions, minute and response times, by category and by staff")
    @GetMapping("/reports/summary")
    @PreAuthorize("hasAuthority('PERM_CORRESPONDENCE_REPORT')")
    Summary report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return letters.summary(from, to);
    }

    @Operation(summary = "The correspondence report as an Excel workbook")
    @GetMapping("/reports/export")
    @PreAuthorize("hasAuthority('PERM_CORRESPONDENCE_REPORT')")
    ResponseEntity<byte[]> export(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return letters.export(from, to).response();
    }
}
