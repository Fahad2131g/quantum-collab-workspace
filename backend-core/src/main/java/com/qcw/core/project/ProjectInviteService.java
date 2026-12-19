package com.qcw.core.project;

import com.qcw.core.security.crypto.CryptoService;
import com.qcw.core.trust.TrustGateService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class ProjectInviteService {

    private static final Set<String> ADMIN_ROLES = Set.of("OWNER", "ADMIN");
    private static final Set<String> INVITE_ROLES = Set.of("ADMIN", "DEVELOPER", "FREELANCER", "VIEWER");

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository memberRepository;
    private final ProjectInviteRepository inviteRepository;
    private final TrustGateService trustGateService;
    private final CryptoService cryptoService;

    public ProjectInviteService(
        ProjectRepository projectRepository,
        ProjectMemberRepository memberRepository,
        ProjectInviteRepository inviteRepository,
        TrustGateService trustGateService,
        CryptoService cryptoService
    ) {
        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.inviteRepository = inviteRepository;
        this.trustGateService = trustGateService;
        this.cryptoService = cryptoService;
    }

    @Transactional
    public Project createProject(UUID ownerId, CreateProjectRequest req) {
        String slug = req.slug().toLowerCase().trim();
        if (projectRepository.existsBySlug(slug)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Project slug already exists");
        }
        Project project = new Project();
        project.setName(req.name().trim());
        project.setSlug(slug);
        project.setDescription(req.description());
        project.setOwnerId(ownerId);
        project.setInviteOnly(req.inviteOnly() == null || req.inviteOnly());
        project = projectRepository.save(project);

        ProjectMember owner = new ProjectMember();
        owner.setProjectId(project.getId());
        owner.setUserId(ownerId);
        owner.setRole("OWNER");
        owner.setStatus("ACTIVE");
        memberRepository.save(owner);
        return project;
    }

    @Transactional
    public InviteResponse createInvite(UUID projectId, UUID actorId, CreateInviteRequest req) {
        requireAdmin(projectId, actorId);
        String role = req.role() == null ? "DEVELOPER" : req.role().toUpperCase().trim();
        if (!INVITE_ROLES.contains(role)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid invite role: " + role);
        }

        String rawToken = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        long hours = (req.expiresInHours() == null || req.expiresInHours() <= 0) ? 72L : req.expiresInHours();

        ProjectInvite invite = new ProjectInvite();
        invite.setProjectId(projectId);
        invite.setInvitedBy(actorId);
        invite.setEmail(req.email());
        invite.setRole(role);
        invite.setTokenHash(cryptoService.sha256Hex(rawToken));
        invite.setStatus("PENDING");
        invite.setExpiresAt(Instant.now().plus(hours, ChronoUnit.HOURS));
        invite = inviteRepository.save(invite);

        return new InviteResponse(invite.getId(), projectId, role, rawToken, invite.getExpiresAt());
    }

    @Transactional
    public ProjectMember acceptInvite(UUID userId, String rawToken) {
        String hash = cryptoService.sha256Hex(rawToken.trim());
        ProjectInvite invite = inviteRepository.findByTokenHash(hash)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invalid invite token"));

        if (!"PENDING".equals(invite.getStatus())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite is no longer pending");
        }
        if (invite.getExpiresAt().isBefore(Instant.now())) {
            invite.setStatus("EXPIRED");
            inviteRepository.save(invite);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite token has expired");
        }

        invite.setStatus("ACCEPTED");
        inviteRepository.save(invite);

        ProjectMember member = memberRepository.findByProjectIdAndUserId(invite.getProjectId(), userId)
            .orElseGet(() -> {
                ProjectMember m = new ProjectMember();
                m.setProjectId(invite.getProjectId());
                m.setUserId(userId);
                return m;
            });
        member.setRole(invite.getRole());
        member.setStatus("ACTIVE");
        return memberRepository.save(member);
    }

    @Transactional
    public void revokeInvite(UUID projectId, UUID actorId, UUID inviteId) {
        requireAdmin(projectId, actorId);
        ProjectInvite invite = inviteRepository.findById(inviteId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invite not found"));
        if (!invite.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invite does not belong to this project");
        }
        invite.setStatus("REVOKED");
        inviteRepository.save(invite);
    }

    @Transactional
    public ProjectMember requestJoin(UUID projectId, UUID userId) {
        projectRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        var existing = memberRepository.findByProjectIdAndUserId(projectId, userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        ProjectMember pending = new ProjectMember();
        pending.setProjectId(projectId);
        pending.setUserId(userId);
        pending.setRole("VIEWER");
        pending.setStatus("PENDING");
        return memberRepository.save(pending);
    }

    @Transactional
    public ProjectMember reviewJoinRequest(UUID projectId, UUID actorId, UUID targetUserId, boolean approve, String role) {
        requireAdmin(projectId, actorId);
        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, targetUserId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Join request not found"));

        if (!approve) {
            memberRepository.delete(member);
            return null;
        }
        String assignedRole = (role == null || !INVITE_ROLES.contains(role.toUpperCase()))
            ? "VIEWER"
            : role.toUpperCase();
        member.setRole(assignedRole);
        member.setStatus("ACTIVE");
        return memberRepository.save(member);
    }

    public List<ProjectMember> listPendingRequests(UUID projectId, UUID actorId) {
        requireAdmin(projectId, actorId);
        return memberRepository.findByProjectIdAndStatus(projectId, "PENDING");
    }

    /**
     * Exact Box 3 Trust & Invite Gate:
     * 1. Low Trust -> Step-Up 2FA check
     * 2. Active Member (Invite Token or Admin Approval)? No -> HTTP 403, Yes -> Enter Project
     */
    public EnterProjectResponse enterProject(UUID projectId, UUID userId, String totpCode) {
        Project project = projectRepository.findById(projectId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));

        TrustGateService.TrustEvaluation trust = trustGateService.evaluate(userId, totpCode);
        if (!trust.allowed()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "STEP_UP_2FA_REQUIRED: Trust score (" + trust.trustScore() + ") is below threshold (" + trust.threshold() + ")"
            );
        }

        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, userId)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "ACCESS_DENIED: Valid invite token or admin approval required"
            ));

        if (!"ACTIVE".equals(member.getStatus())) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "ACCESS_DENIED: Membership status is " + member.getStatus()
            );
        }

        return new EnterProjectResponse(
            project.getId(),
            project.getName(),
            project.getSlug(),
            member.getRole(),
            trust.trustScore(),
            trust.status()
        );
    }

    private void requireAdmin(UUID projectId, UUID actorId) {
        ProjectMember actor = memberRepository.findByProjectIdAndUserId(projectId, actorId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a project member"));
        if (!"ACTIVE".equals(actor.getStatus()) || !ADMIN_ROLES.contains(actor.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "OWNER or ADMIN role required");
        }
    }

    public record CreateProjectRequest(String name, String slug, String description, Boolean inviteOnly) {}
    public record CreateInviteRequest(String email, String role, Long expiresInHours) {}
    public record InviteResponse(UUID inviteId, UUID projectId, String role, String inviteToken, Instant expiresAt) {}
    public record EnterProjectResponse(
        UUID projectId,
        String name,
        String slug,
        String role,
        int trustScore,
        String trustStatus
    ) {}
}
