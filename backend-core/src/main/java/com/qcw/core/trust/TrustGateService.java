package com.qcw.core.trust;

import com.qcw.core.auth.TotpService;
import com.qcw.core.auth.User;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.security.crypto.SecretEncryptionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

/**
 * Evaluates user trust score and enforces "Low Trust -> Step-Up 2FA".
 * Currently uses rule-based trust scores; in FYP-2 (Phase 10), the
 * Keystroke Rhythm & Behavior ML model will call updateTrustScore().
 */
@Service
public class TrustGateService {

    private final UserRepository userRepository;
    private final TotpService totpService;
    private final SecretEncryptionService secretEncryptionService;

    @Value("${qcw.security.trust.step-up-threshold:60}")
    private int stepUpThreshold;

    public TrustGateService(
        UserRepository userRepository,
        TotpService totpService,
        SecretEncryptionService secretEncryptionService
    ) {
        this.userRepository = userRepository;
        this.totpService = totpService;
        this.secretEncryptionService = secretEncryptionService;
    }

    public TrustEvaluation evaluate(UUID userId, String totpCode) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));

        int score = user.getTrustScore();
        boolean stepUpRequired = score < stepUpThreshold;

        if (!stepUpRequired) {
            return new TrustEvaluation(true, score, stepUpThreshold, false, "TRUST_OK");
        }

        if (user.isTotpEnabled() && totpCode != null) {
            String decryptedSecret = secretEncryptionService.decrypt(user.getTotpSecretEncrypted());
            if (totpService.verifyCode(decryptedSecret, totpCode.trim())) {
                return new TrustEvaluation(true, score, stepUpThreshold, true, "STEP_UP_2FA_PASSED");
            }
        }

        return new TrustEvaluation(false, score, stepUpThreshold, true, "STEP_UP_2FA_REQUIRED");
    }

    @Transactional
    public int updateTrustScore(UUID userId, int newScore) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        int clamped = Math.max(0, Math.min(100, newScore));
        user.setTrustScore(clamped);
        user.setUpdatedAt(Instant.now());
        userRepository.save(user);
        return clamped;
    }

    public record TrustEvaluation(
        boolean allowed,
        int trustScore,
        int threshold,
        boolean stepUpRequired,
        String status
    ) {}
}
