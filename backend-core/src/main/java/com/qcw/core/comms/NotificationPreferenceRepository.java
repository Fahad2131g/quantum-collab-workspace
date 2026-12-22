package com.qcw.core.comms;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface NotificationPreferenceRepository extends JpaRepository<NotificationPreference, UUID> {
}
