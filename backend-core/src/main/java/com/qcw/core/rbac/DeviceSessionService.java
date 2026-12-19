package com.qcw.core.rbac;

import com.qcw.core.auth.EmailService;
import com.qcw.core.auth.User;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.security.crypto.CryptoService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class DeviceSessionService {

    private final UserDeviceRepository deviceRepository;
    private final UserRepository userRepository;
    private final EmailService emailService;
    private final CryptoService cryptoService;

    public DeviceSessionService(
        UserDeviceRepository deviceRepository,
        UserRepository userRepository,
        EmailService emailService,
        CryptoService cryptoService
    ) {
        this.deviceRepository = deviceRepository;
        this.userRepository = userRepository;
        this.emailService = emailService;
        this.cryptoService = cryptoService;
    }

    @Transactional
    public DeviceRegistrationResult recordDeviceLogin(UUID userId, String rawFingerprint, String userAgent, String ipAddress) {
        String hashedFp = cryptoService.sha256Hex(rawFingerprint.trim());
        var existing = deviceRepository.findByUserIdAndDeviceFingerprint(userId, hashedFp);

        if (existing.isPresent()) {
            UserDevice device = existing.get();
            device.setLastSeenAt(Instant.now());
            device.setIpAddress(ipAddress);
            device.setUserAgent(userAgent);
            return new DeviceRegistrationResult(deviceRepository.save(device), false);
        }

        UserDevice newDevice = new UserDevice();
        newDevice.setUserId(userId);
        newDevice.setDeviceFingerprint(hashedFp);
        newDevice.setUserAgent(userAgent);
        newDevice.setIpAddress(ipAddress);
        newDevice.setTrusted(false);
        newDevice = deviceRepository.save(newDevice);

        // Trigger new-device security alert email via Mailpit
        User user = userRepository.findById(userId).orElse(null);
        if (user != null) {
            emailService.sendNewDeviceAlert(user.getEmail(), user.getFullName(), userAgent, ipAddress);
        }

        return new DeviceRegistrationResult(newDevice, true);
    }

    public List<UserDevice> listDevices(UUID userId) {
        return deviceRepository.findByUserIdOrderByLastSeenAtDesc(userId);
    }

    @Transactional
    public void revokeDevice(UUID userId, UUID deviceId) {
        UserDevice device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));
        if (!device.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your device");
        }
        deviceRepository.delete(device);
    }

    public record DeviceRegistrationResult(UserDevice device, boolean isNewDevice) {}
}
