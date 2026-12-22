package com.qcw.core.comms;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface SharedNoteRepository extends JpaRepository<SharedNote, UUID> {
    List<SharedNote> findByProjectIdOrderByUpdatedAtDesc(UUID projectId);
}
