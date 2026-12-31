package com.pms.finance.meet.internal;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** eMeet for staff: book or start meetings, invite colleagues, join the call, host controls and the meeting chat. */
@RestController
@RequestMapping("/api/v1/meet")
@PreAuthorize("isAuthenticated()")
class MeetController {

    record Invite(List<String> invitees) {
    }

    record Response(String response) {
    }

    private final MeetService meet;

    MeetController(MeetService meet) {
        this.meet = meet;
    }

    @GetMapping("/summary")
    MeetService.Summary summary() {
        return meet.summary();
    }

    @GetMapping("/meetings")
    List<MeetService.MeetingView> list(@RequestParam(defaultValue = "upcoming") String scope) {
        return meet.list(scope);
    }

    @PostMapping("/meetings")
    @ResponseStatus(HttpStatus.CREATED)
    MeetService.Detail create(@RequestBody MeetService.NewMeeting in) {
        return meet.create(in);
    }

    @GetMapping("/meetings/{code}")
    MeetService.Detail detail(@PathVariable String code) {
        return meet.detail(code);
    }

    @PatchMapping("/meetings/{code}")
    MeetService.Detail update(@PathVariable String code, @RequestBody MeetService.Change change) {
        return meet.update(code, change);
    }

    @PostMapping("/meetings/{code}/invite")
    MeetService.Detail invite(@PathVariable String code, @RequestBody Invite in) {
        return meet.invite(code, in.invitees());
    }

    @PostMapping("/meetings/{code}/respond")
    MeetService.Detail respond(@PathVariable String code, @RequestBody Response in) {
        return meet.respond(code, in.response());
    }

    @PostMapping("/meetings/{code}/cancel")
    void cancel(@PathVariable String code) {
        meet.cancel(code);
    }

    @PostMapping("/meetings/{code}/join")
    MeetService.Join join(@PathVariable String code) {
        return meet.join(code);
    }

    @PostMapping("/meetings/{code}/leave")
    void leave(@PathVariable String code) {
        meet.left(code);
    }

    @PostMapping("/meetings/{code}/end")
    void end(@PathVariable String code) {
        meet.end(code);
    }

    @PostMapping("/meetings/{code}/participants/{userId}/remove")
    void remove(@PathVariable String code, @PathVariable String userId) {
        meet.remove(code, userId);
    }

    @PostMapping("/meetings/{code}/participants/{userId}/mute")
    Map<String, Integer> mute(@PathVariable String code, @PathVariable String userId) {
        return Map.of("muted", meet.mute(code, "all".equals(userId) ? null : userId));
    }

    @GetMapping("/meetings/{code}/messages")
    List<MeetService.Message> messages(@PathVariable String code) {
        return meet.messages(code);
    }

    @PostMapping("/meetings/{code}/messages")
    MeetService.Message post(@PathVariable String code, @RequestBody MeetService.NewMessage in) {
        return meet.post(code, in);
    }

    @GetMapping("/directory")
    List<MeetService.Person> directory(@RequestParam(defaultValue = "") String q) {
        return meet.people(q);
    }
}
