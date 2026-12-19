package com.qcw.core.rbac;

import com.qcw.core.project.ProjectMember;
import com.qcw.core.project.ProjectMemberRepository;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Role-based and folder/file ACL checker for the 5 workspace roles:
 * OWNER, ADMIN, DEVELOPER, FREELANCER, VIEWER.
 */
@Service
public class AclService {

    private static final Map<String, Set<String>> ROLE_PERMISSIONS = Map.of(
        "OWNER", Set.of("READ", "WRITE", "DELETE", "MANAGE_MEMBERS", "VIEW_AUDIT", "DELETE_PROJECT"),
        "ADMIN", Set.of("READ", "WRITE", "DELETE", "MANAGE_MEMBERS", "VIEW_AUDIT"),
        "DEVELOPER", Set.of("READ", "WRITE"),
        "FREELANCER", Set.of("READ", "WRITE"),
        "VIEWER", Set.of("READ")
    );

    private final ProjectMemberRepository memberRepository;

    public AclService(ProjectMemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    public AclDecision checkPermission(UUID projectId, UUID userId, String action, String resourcePath) {
        String normalizedAction = action == null ? "READ" : action.toUpperCase().trim();
        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, userId).orElse(null);

        if (member == null || !"ACTIVE".equals(member.getStatus())) {
            return new AclDecision(false, null, normalizedAction, resourcePath, "Not an active project member");
        }

        String role = member.getRole();
        Set<String> allowedActions = ROLE_PERMISSIONS.getOrDefault(role, Set.of());
        if (!allowedActions.contains(normalizedAction)) {
            return new AclDecision(false, role, normalizedAction, resourcePath, "Role " + role + " cannot perform " + normalizedAction);
        }

        // Folder/file ACL rule: FREELANCER cannot modify sensitive root config / secrets paths
        if ("FREELANCER".equals(role) && resourcePath != null
            && (resourcePath.startsWith(".env") || resourcePath.startsWith("security/"))
            && !"READ".equals(normalizedAction)) {
            return new AclDecision(false, role, normalizedAction, resourcePath, "Restricted path for FREELANCER role");
        }

        return new AclDecision(true, role, normalizedAction, resourcePath, "ALLOWED");
    }

    public record AclDecision(
        boolean allowed,
        String role,
        String action,
        String resourcePath,
        String reason
    ) {}
}
