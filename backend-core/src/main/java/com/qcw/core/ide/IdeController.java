package com.qcw.core.ide;

import com.qcw.core.rbac.AclService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}")
public class IdeController {

    private final LineCommentService commentService;
    private final FileScanFindingRepository scanFindingRepository;
    private final AclService aclService;

    public IdeController(
        LineCommentService commentService,
        FileScanFindingRepository scanFindingRepository,
        AclService aclService
    ) {
        this.commentService = commentService;
        this.scanFindingRepository = scanFindingRepository;
        this.aclService = aclService;
    }

    @GetMapping("/files/{fileId}/comments")
    public ResponseEntity<List<LineComment>> listComments(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(commentService.listFileComments(projectId, userId, fileId));
    }

    @PostMapping("/files/{fileId}/comments")
    public ResponseEntity<LineComment> addComment(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId,
        @RequestBody LineCommentService.AddCommentRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(commentService.addComment(projectId, userId, fileId, request));
    }

    @PatchMapping("/comments/{commentId}/resolve")
    public ResponseEntity<LineComment> resolveComment(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID commentId,
        @RequestBody ResolveRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(commentService.setResolved(projectId, userId, commentId, request.resolved()));
    }

    @DeleteMapping("/comments/{commentId}")
    public ResponseEntity<Map<String, String>> deleteComment(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID commentId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        commentService.deleteComment(projectId, userId, commentId);
        return ResponseEntity.ok(Map.of("message", "Comment deleted"));
    }

    @GetMapping("/files/{fileId}/scans")
    public ResponseEntity<List<FileScanFinding>> listFileScans(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        var decision = aclService.checkPermission(projectId, userId, "READ", "scans");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
        return ResponseEntity.ok(scanFindingRepository.findByFileIdOrderByVersionNumberDescLineNumberAsc(fileId));
    }

    @GetMapping("/scans")
    public ResponseEntity<List<FileScanFinding>> listProjectScans(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        var decision = aclService.checkPermission(projectId, userId, "READ", "scans");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
        return ResponseEntity.ok(scanFindingRepository.findByProjectIdOrderByCreatedAtDesc(projectId));
    }

    public record ResolveRequest(boolean resolved) {}
}
