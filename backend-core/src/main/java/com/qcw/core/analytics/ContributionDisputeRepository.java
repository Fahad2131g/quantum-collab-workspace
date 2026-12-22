package com.qcw.core.analytics;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface ContributionDisputeRepository extends JpaRepository<ContributionDispute, UUID> {
    List<ContributionDispute> findByProjectIdOrderByCreatedAtDesc(UUID projectId);
}
