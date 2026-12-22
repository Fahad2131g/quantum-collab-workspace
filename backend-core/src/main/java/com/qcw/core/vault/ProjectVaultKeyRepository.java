package com.qcw.core.vault;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface ProjectVaultKeyRepository extends JpaRepository<ProjectVaultKey, UUID> {
}
