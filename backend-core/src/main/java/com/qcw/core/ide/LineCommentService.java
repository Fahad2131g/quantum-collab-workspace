package com.qcw.core.ide;

import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.files.WorkspaceFile;
import com.qcw.core.files.WorkspaceFileRepository;
import com.qcw.core.rbac.AclService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class LineCommentService {

    private final LineCommentRepository commentRepository;
    private final WorkspaceFileRepository fileRepository;
    private final AclService aclService;
    private final ActivityEventRepository activityRepository;
    private final AuditLogService auditLogService;

    public LineCommentService(
        LineCommentRepository commentRepository,
        WorkspaceFileRepository fileRepository,
        AclService aclService,
        ActivityEventRepository activityRepository,
        AuditLogService auditLogService
    ) {
        this.commentRepository = commentRepository;
        this.fileRepository = fileRepository;
        this.aclService = aclService;
        this.activityRepository = activityRepository;
        this.auditLogService = auditLogService;
    }

    public List<LineComment> listFileComments(UUID projectId, UUID userId, UUID fileId) {
        requirePermission(projectId, userId, "READ");
        verifyFileInProject(projectId, fileId);
        return commentRepository.findByFileIdOrderByLineNumberAscCreatedAtAsc(fileId);
    }

    @Transactional
    public LineComment addComment(UUID projectId, UUID userId, UUID fileId, AddCommentRequest req) {
        requirePermission(projectId, userId, "READ"); // Reviewers/Viewers can also leave review comments
        verifyFileInProject(projectId, fileId);
        if (req.lineNumber() < 1 || req.body() == null || req.body().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Valid lineNumber (>=1) and body required");
        }

        LineComment comment = new LineComment();
        comment.setProjectId(projectId);
        comment.setFileId(fileId);
        comment.setParentCommentId(req.parentCommentId());
        comment.setLineNumber(req.lineNumber());
        comment.setBody(req.body().trim());
        comment.setAuthorId(userId);
        comment = commentRepository.save(comment);

        ActivityEvent event = new ActivityEvent();
        event.setProjectId(projectId);
        event.setUserId(userId);
        event.setEventType("COMMENT_ADDED");
        event.setMetadata("{\"fileId\":\"" + fileId + "\",\"line\":" + req.lineNumber() + "}");
        activityRepository.save(event);

        auditLogService.recordEvent(projectId, userId, "LINE_COMMENT_ADDED", "FILE", fileId.toString(), null, "{\"line\":" + req.lineNumber() + "}");
        return comment;
    }

    @Transactional
    public LineComment setResolved(UUID projectId, UUID userId, UUID commentId, boolean resolved) {
        requirePermission(projectId, userId, "WRITE");
        LineComment comment = commentRepository.findById(commentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Comment not found"));
        if (!comment.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Comment does not belong to this project");
        }
        comment.setResolved(resolved);
        comment.setResolvedBy(resolved ? userId : null);
        comment.setUpdatedAt(Instant.now());
        return commentRepository.save(comment);
    }

    @Transactional
    public void deleteComment(UUID projectId, UUID userId, UUID commentId) {
        LineComment comment = commentRepository.findById(commentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Comment not found"));
        if (!comment.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Comment does not belong to this project");
        }
        if (!comment.getAuthorId().equals(userId)) {
            requirePermission(projectId, userId, "MANAGE_MEMBERS");
        }
        commentRepository.delete(comment);
    }

    private void verifyFileInProject(UUID projectId, UUID fileId) {
        WorkspaceFile f = fileRepository.findById(fileId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found"));
        if (!f.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "File does not belong to this project");
        }
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        var decision = aclService.checkPermission(projectId, userId, action, "comments");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    public record AddCommentRequest(int lineNumber, String body, UUID parentCommentId) {}
}
