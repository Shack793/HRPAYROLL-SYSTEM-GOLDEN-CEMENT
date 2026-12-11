package com.pms.finance.chat.internal;

import com.pms.finance.chat.internal.ChatService.AttachmentView;
import com.pms.finance.chat.internal.ChatService.Contacts;
import com.pms.finance.chat.internal.ChatService.ConversationView;
import com.pms.finance.chat.internal.ChatService.MessageView;
import com.pms.finance.chat.internal.ChatService.OpenRequest;
import com.pms.finance.chat.internal.ChatService.SendRequest;
import com.pms.finance.chat.internal.ChatService.Unread;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Messages for everyone signed in: who may talk to whom is decided in {@link ChatService}, not by permission. */
@Tag(name = "Messages", description = "Live chat between distributors, retailers, the desks and staff")
@RestController
@RequestMapping("/api/v1/chat")
@PreAuthorize("isAuthenticated()")
class ChatController {

    private final ChatService chat;

    ChatController(ChatService chat) {
        this.chat = chat;
    }

    /** Newest first. filter: all, unread, mine, unassigned, trucks, open or resolved; q searches the topic, the parties and every message. */
    @GetMapping("/conversations")
    List<ConversationView> chatConversations(@RequestParam(required = false) String filter, @RequestParam(required = false) String q,
                                             @RequestParam(required = false) String desk) {
        return chat.list(filter, q, desk);
    }

    /** Finds the conversation with a desk, a distributor or a person (about a slip or an order); with a first message, starts it. */
    @PostMapping("/conversations")
    ConversationView chatOpen(@RequestBody OpenRequest request) {
        return chat.open(request);
    }

    @GetMapping("/conversations/{id}")
    ConversationView chatConversation(@PathVariable UUID id) {
        return chat.conversation(id);
    }

    /** The latest messages, oldest first; after: everything since that message (after a reconnect); before: the page before it. */
    @GetMapping("/conversations/{id}/messages")
    List<MessageView> chatMessages(@PathVariable UUID id, @RequestParam(required = false) Long after,
                                   @RequestParam(required = false) Long before) {
        return chat.messages(id, after, before);
    }

    /** Sending the same clientId twice stores the message once. */
    @PostMapping("/conversations/{id}/messages")
    MessageView chatSend(@PathVariable UUID id, @RequestBody SendRequest request) {
        return chat.send(id, request);
    }

    record ReadRequest(long upTo) {
    }

    @PostMapping("/conversations/{id}/read")
    ResponseEntity<Void> chatRead(@PathVariable UUID id, @RequestBody ReadRequest request) {
        chat.read(id, request.upTo());
        return ResponseEntity.noContent().build();
    }

    /** Takes a desk's conversation; 409 when someone else at the desk already has. */
    @PostMapping("/conversations/{id}/claim")
    ConversationView chatClaim(@PathVariable UUID id) {
        return chat.claim(id);
    }

    @PostMapping("/conversations/{id}/resolve")
    ConversationView chatResolve(@PathVariable UUID id) {
        return chat.resolve(id);
    }

    @PostMapping("/conversations/{id}/reopen")
    ConversationView chatReopen(@PathVariable UUID id) {
        return chat.reopen(id);
    }

    @PostMapping("/conversations/{id}/typing")
    ResponseEntity<Void> chatTyping(@PathVariable UUID id) {
        chat.typing(id);
        return ResponseEntity.noContent().build();
    }

    /** Who the signed-in person may write to: desks (with how many are online), people, and distributors matching q. */
    @GetMapping("/contacts")
    Contacts chatContacts(@RequestParam(required = false) String q) {
        return chat.contacts(q);
    }

    @GetMapping("/unread")
    Unread chatUnread() {
        return chat.unread();
    }

    /** A photo (JPG, PNG) or a PDF of up to 5 MB, attached to the next message sent. */
    @PostMapping(path = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    AttachmentView chatUpload(@RequestPart("file") MultipartFile file) throws IOException {
        return chat.upload(file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/attachments/{id}")
    ResponseEntity<byte[]> chatAttachment(@PathVariable UUID id) {
        ChatService.Attachment a = chat.attachment(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(a.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(a.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .body(a.data());
    }
}
