package com.qcw.core.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface UserRecoveryCodeRepository extends JpaRepository<UserRecoveryCode, UUID> {
    List<UserRecoveryCode> findByUserIdAndUsedFalse(UUID userId);
    void deleteByUserId(UUID userId);
}
