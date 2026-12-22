package com.qcw.core.project;

import com.qcw.core.trust.TrustGateService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects")
public class ProjectGateController {

    private final ProjectInviteService projectInviteService;
    private final TrustGateService trustGateService;

    public ProjectGateController(
        ProjectInviteService projectInviteService,
        TrustGateService trustGateService
    ) {
        this.projectInviteService = projectInviteService;
        this.trustGateService = trustGateService;
    }

    @GetMapping
    public ResponseEntity<List<Project>> listMyProjects(Authentication auth) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.listMyProjects(userId));
    }

    @PostMapping
    public ResponseEntity<Project> createProject(
        Authentication auth,
        @RequestBody ProjectInviteService.CreateProjectRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(projectInviteService.createProject(userId, request));
    }

    @PostMapping("/{projectId}/invites")
    public ResponseEntity<ProjectInviteService.InviteResponse> createInvite(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody ProjectInviteService.CreateInviteRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(projectInviteService.createInvite(projectId, userId, request));
    }

    @PostMapping("/invites/accept")
    public ResponseEntity<ProjectMember> acceptInvite(
        Authentication auth,
        @RequestBody AcceptInviteRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.acceptInvite(userId, request.inviteToken()));
    }

    @DeleteMapping("/{projectId}/invites/{inviteId}")
    public ResponseEntity<Map<String, String>> revokeInvite(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID inviteId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        projectInviteService.revokeInvite(projectId, userId, inviteId);
        return ResponseEntity.ok(Map.of("message", "Invite revoked"));
    }

    @PostMapping("/{projectId}/join-requests")
    public ResponseEntity<ProjectMember> requestJoin(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(projectInviteService.requestJoin(projectId, userId));
    }

    @GetMapping("/{projectId}/join-requests")
    public ResponseEntity<List<ProjectMember>> listPending(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.listPendingRequests(projectId, userId));
    }

    @PostMapping("/{projectId}/join-requests/{targetUserId}/review")
    public ResponseEntity<Map<String, Object>> reviewJoin(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID targetUserId,
        @RequestBody ReviewJoinRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        ProjectMember result = projectInviteService.reviewJoinRequest(
            projectId, userId, targetUserId, request.approve(), request.role()
        );
        if (result == null) {
            return ResponseEntity.ok(Map.of("status", "REJECTED"));
        }
        return ResponseEntity.ok(Map.of("status", "APPROVED", "member", result));
    }

    @PostMapping("/{projectId}/enter")
    public ResponseEntity<ProjectInviteService.EnterProjectResponse> enterProject(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody(required = false) EnterRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        String totpCode = request == null ? null : request.totpCode();
        return ResponseEntity.ok(projectInviteService.enterProject(projectId, userId, totpCode));
    }

    @GetMapping("/trust-status")
    public ResponseEntity<TrustGateService.TrustEvaluation> trustStatus(
        Authentication auth,
        @RequestParam(required = false) String totpCode
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(trustGateService.evaluate(userId, totpCode));
    }

    @GetMapping("/{projectId}/members")
    public ResponseEntity<List<ProjectMember>> listMembers(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.listMembers(projectId, userId));
    }

    @PatchMapping("/{projectId}/members/{targetUserId}/role")
    public ResponseEntity<ProjectMember> updateMemberRole(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID targetUserId,
        @RequestBody UpdateRoleRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.updateMemberRole(projectId, userId, targetUserId, request.role()));
    }

    @PatchMapping("/{projectId}/members/{targetUserId}/status")
    public ResponseEntity<ProjectMember> updateMemberStatus(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID targetUserId,
        @RequestBody UpdateStatusRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.setMemberStatus(projectId, userId, targetUserId, request.status()));
    }

    @DeleteMapping("/{projectId}/members/{targetUserId}")
    public ResponseEntity<Map<String, String>> removeMember(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID targetUserId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        projectInviteService.removeMember(projectId, userId, targetUserId);
        return ResponseEntity.ok(Map.of("message", "Member removed"));
    }

    @PostMapping("/{projectId}/transfer-ownership")
    public ResponseEntity<Project> transferOwnership(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody TransferOwnershipRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(projectInviteService.transferOwnership(projectId, userId, request.newOwnerId()));
    }

    public record AcceptInviteRequest(String inviteToken) {}
    public record ReviewJoinRequest(boolean approve, String role) {}
    public record EnterRequest(String totpCode) {}
    public record UpdateRoleRequest(String role) {}
    public record UpdateStatusRequest(String status) {}
    public record TransferOwnershipRequest(UUID newOwnerId) {}
}
