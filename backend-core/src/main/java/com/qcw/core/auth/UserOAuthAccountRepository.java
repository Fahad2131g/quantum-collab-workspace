package com.qcw.core.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface UserOAuthAccountRepository extends JpaRepository<UserOAuthAccount, UUID> {
    Optional<UserOAuthAccount> findByProviderAndProviderUserId(String provider, String providerUserId);
    Optional<UserOAuthAccount> findByUserIdAndProvider(UUID userId, String provider);
}
