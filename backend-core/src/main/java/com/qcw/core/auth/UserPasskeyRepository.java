package com.qcw.core.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserPasskeyRepository extends JpaRepository<UserPasskey, UUID> {
    List<UserPasskey> findByUserId(UUID userId);
    Optional<UserPasskey> findByCredentialId(String credentialId);
}
