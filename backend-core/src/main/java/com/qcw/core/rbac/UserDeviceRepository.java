package com.qcw.core.rbac;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserDeviceRepository extends JpaRepository<UserDevice, UUID> {
    Optional<UserDevice> findByUserIdAndDeviceFingerprint(UUID userId, String deviceFingerprint);
    List<UserDevice> findByUserIdOrderByLastSeenAtDesc(UUID userId);
}
