package com.qcw.core.comms;

import com.qcw.core.auth.EmailService;
import com.qcw.core.auth.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final NotificationPreferenceRepository preferenceRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;

    public NotificationService(
        NotificationRepository notificationRepository,
        NotificationPreferenceRepository preferenceRepository,
        UserRepository userRepository,
        EmailService emailService
    ) {
        this.notificationRepository = notificationRepository;
        this.preferenceRepository = preferenceRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
    }

    @Transactional
    public void notifyUser(UUID userId, UUID projectId, String type, String title, String body) {
        if (userId == null) return;
        NotificationPreference prefs = preferenceRepository.findById(userId).orElseGet(() -> {
            NotificationPreference p = new NotificationPreference();
            p.setUserId(userId);
            return p;
        });

        if (prefs.isInAppEnabled()) {
            Notification n = new Notification();
            n.setUserId(userId);
            n.setProjectId(projectId);
            n.setType(type);
            n.setTitle(title);
            n.setBody(body);
            notificationRepository.save(n);
        }

        if (prefs.isEmailEnabled()) {
            userRepository.findById(userId).ifPresent(user ->
                emailService.sendNotificationEmail(user.getEmail(), "[QCW] " + title, body)
            );
        }
    }

    public List<Notification> listMine(UUID userId, boolean unreadOnly) {
        return unreadOnly
            ? notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(userId)
            : notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional
    public Notification markRead(UUID userId, UUID notificationId) {
        Notification n = notificationRepository.findById(notificationId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found"));
        if (!n.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your notification");
        }
        n.setRead(true);
        return notificationRepository.save(n);
    }

    public NotificationPreference getPreferences(UUID userId) {
        return preferenceRepository.findById(userId).orElseGet(() -> {
            NotificationPreference p = new NotificationPreference();
            p.setUserId(userId);
            return p;
        });
    }

    @Transactional
    public NotificationPreference updatePreferences(UUID userId, boolean inApp, boolean email, boolean push) {
        NotificationPreference prefs = preferenceRepository.findById(userId).orElseGet(() -> {
            NotificationPreference p = new NotificationPreference();
            p.setUserId(userId);
            return p;
        });
        prefs.setInAppEnabled(inApp);
        prefs.setEmailEnabled(email);
        prefs.setPushEnabled(push);
        prefs.setUpdatedAt(Instant.now());
        return preferenceRepository.save(prefs);
    }
}
