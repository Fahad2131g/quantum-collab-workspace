package com.qcw.core.comms;

import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.rbac.AclService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1")
public class CommsController {

    private static final Pattern MENTION_PATTERN = Pattern.compile("@([a-zA-Z0-9._-]{2,64})");

    private final ChatMessageRepository chatRepository;
    private final SharedNoteRepository noteRepository;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final AclService aclService;
    private final ActivityEventRepository activityRepository;

    @Value("${qcw.comms.turn.url:stun:stun.l.google.com:19302}")
    private String turnOrStunUrl;

    @Value("${qcw.comms.turn.username:}")
    private String turnUsername;

    @Value("${qcw.comms.turn.credential:}")
    private String turnCredential;

    public CommsController(
        ChatMessageRepository chatRepository,
        SharedNoteRepository noteRepository,
        NotificationService notificationService,
        UserRepository userRepository,
        AclService aclService,
        ActivityEventRepository activityRepository
    ) {
        this.chatRepository = chatRepository;
        this.noteRepository = noteRepository;
        this.notificationService = notificationService;
        this.userRepository = userRepository;
        this.aclService = aclService;
        this.activityRepository = activityRepository;
    }

    // --- Project Chat + @Mentions + E2EE ---
    @GetMapping("/projects/{projectId}/chat")
    public ResponseEntity<List<ChatMessage>> listChat(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestParam(required = false) String q
    ) {
        requirePermission(projectId, (UUID) auth.getPrincipal(), "READ");
        if (q != null && !q.isBlank()) {
            return ResponseEntity.ok(chatRepository.findByProjectIdAndBodyContainingIgnoreCaseOrderByCreatedAtDesc(projectId, q.trim()));
        }
        return ResponseEntity.ok(chatRepository.findByProjectIdAndRecipientIdIsNullOrderByCreatedAtAsc(projectId));
    }

    @PostMapping("/projects/{projectId}/chat")
    public ResponseEntity<ChatMessage> sendMessage(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody SendChatRequest request
    ) {
        UUID senderId = (UUID) auth.getPrincipal();
        requirePermission(projectId, senderId, "READ");
        if (request.body() == null || request.body().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message body required");
        }

        List<String> mentions = extractMentions(request.body());
        ChatMessage msg = new ChatMessage();
        msg.setProjectId(projectId);
        msg.setSenderId(senderId);
        msg.setRecipientId(request.recipientId());
        msg.setBody(request.body());
        msg.setEncrypted(Boolean.TRUE.equals(request.encrypted()));
        msg.setMentions(String.join(",", mentions));
        msg.setAttachmentKey(request.attachmentKey());
        final ChatMessage savedMsg = chatRepository.save(msg);

        for (String username : mentions) {
            userRepository.findByUsernameIgnoreCase(username).ifPresent(target ->
                notificationService.notifyUser(
                    target.getId(),
                    projectId,
                    "MENTIONED",
                    "You were mentioned in project chat",
                    savedMsg.isEncrypted() ? "[Encrypted message]" : savedMsg.getBody()
                )
            );
        }

        ActivityEvent e = new ActivityEvent();
        e.setProjectId(projectId);
        e.setUserId(senderId);
        e.setEventType("CHAT_MESSAGE_SENT");
        e.setMetadata("{}");
        activityRepository.save(e);

        return ResponseEntity.status(HttpStatus.CREATED).body(savedMsg);
    }

    // --- Shared Notes ---
    @GetMapping("/projects/{projectId}/notes")
    public ResponseEntity<List<SharedNote>> listNotes(Authentication auth, @PathVariable UUID projectId) {
        requirePermission(projectId, (UUID) auth.getPrincipal(), "READ");
        return ResponseEntity.ok(noteRepository.findByProjectIdOrderByUpdatedAtDesc(projectId));
    }

    @PostMapping("/projects/{projectId}/notes")
    public ResponseEntity<SharedNote> saveNote(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody SaveNoteRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        requirePermission(projectId, userId, "WRITE");
        SharedNote note = (request.id() != null)
            ? noteRepository.findById(request.id()).orElse(new SharedNote())
            : new SharedNote();
        note.setProjectId(projectId);
        note.setTitle(request.title().trim());
        note.setContent(request.content() == null ? "" : request.content());
        note.setUpdatedBy(userId);
        note.setUpdatedAt(Instant.now());
        return ResponseEntity.ok(noteRepository.save(note));
    }

    // --- Notifications & Custom Preferences ---
    @GetMapping("/notifications")
    public ResponseEntity<List<Notification>> listNotifications(
        Authentication auth,
        @RequestParam(defaultValue = "false") boolean unreadOnly
    ) {
        return ResponseEntity.ok(notificationService.listMine((UUID) auth.getPrincipal(), unreadOnly));
    }

    @PatchMapping("/notifications/{notificationId}/read")
    public ResponseEntity<Notification> markRead(Authentication auth, @PathVariable UUID notificationId) {
        return ResponseEntity.ok(notificationService.markRead((UUID) auth.getPrincipal(), notificationId));
    }

    @GetMapping("/notifications/preferences")
    public ResponseEntity<NotificationPreference> getPreferences(Authentication auth) {
        return ResponseEntity.ok(notificationService.getPreferences((UUID) auth.getPrincipal()));
    }

    @PutMapping("/notifications/preferences")
    public ResponseEntity<NotificationPreference> updatePreferences(
        Authentication auth,
        @RequestBody PreferencesRequest request
    ) {
        return ResponseEntity.ok(
            notificationService.updatePreferences((UUID) auth.getPrincipal(), request.inAppEnabled(), request.emailEnabled(), request.pushEnabled())
        );
    }

    // --- WebRTC STUN / TURN ICE Server Config ---
    @GetMapping("/comms/ice-servers")
    public ResponseEntity<Map<String, Object>> iceServers() {
        List<Map<String, String>> servers = new ArrayList<>();
        if (turnUsername != null && !turnUsername.isBlank()) {
            servers.add(Map.of("urls", turnOrStunUrl, "username", turnUsername, "credential", turnCredential));
        } else {
            servers.add(Map.of("urls", turnOrStunUrl));
        }
        return ResponseEntity.ok(Map.of("iceServers", servers));
    }

    private List<String> extractMentions(String body) {
        List<String> list = new ArrayList<>();
        Matcher m = MENTION_PATTERN.matcher(body);
        while (m.find()) {
            list.add(m.group(1));
        }
        return list;
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        var decision = aclService.checkPermission(projectId, userId, action, "comms");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    public record SendChatRequest(String body, UUID recipientId, Boolean encrypted, String attachmentKey) {}
    public record SaveNoteRequest(UUID id, String title, String content) {}
    public record PreferencesRequest(boolean inAppEnabled, boolean emailEnabled, boolean pushEnabled) {}
}
