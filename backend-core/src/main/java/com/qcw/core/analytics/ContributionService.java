package com.qcw.core.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lowagie.text.Document;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.auth.User;
import com.qcw.core.auth.UserRepository;
import com.qcw.core.project.ProjectMember;
import com.qcw.core.project.ProjectMemberRepository;
import com.qcw.core.rbac.AclService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

@Service
public class ContributionService {

    private static final String DISCLAIMER =
        "Note: Contribution metrics reflect recorded workspace activity and cannot measure human effort perfectly.";

    private final ActivityEventRepository activityRepository;
    private final ProjectMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final ContributionDisputeRepository disputeRepository;
    private final AclService aclService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ContributionService(
        ActivityEventRepository activityRepository,
        ProjectMemberRepository memberRepository,
        UserRepository userRepository,
        ContributionDisputeRepository disputeRepository,
        AclService aclService,
        AuditLogService auditLogService
    ) {
        this.activityRepository = activityRepository;
        this.memberRepository = memberRepository;
        this.userRepository = userRepository;
        this.disputeRepository = disputeRepository;
        this.aclService = aclService;
        this.auditLogService = auditLogService;
    }

    public ProjectContributionReport getReport(UUID projectId, UUID actorId) {
        requirePermission(projectId, actorId, "READ");
        List<ProjectMember> members = memberRepository.findByProjectId(projectId);
        List<ActivityEvent> events = activityRepository.findByProjectIdOrderByCreatedAtDesc(projectId);

        Map<UUID, MutableMetrics> map = new LinkedHashMap<>();
        for (ProjectMember m : members) {
            if ("ACTIVE".equals(m.getStatus())) {
                map.put(m.getUserId(), new MutableMetrics(m.getUserId(), m.getRole()));
            }
        }

        for (ActivityEvent e : events) {
            if (e.getUserId() == null) continue;
            MutableMetrics mm = map.computeIfAbsent(e.getUserId(), id -> new MutableMetrics(id, "MEMBER"));
            switch (e.getEventType()) {
                case "FILE_SAVED", "FILE_RESTORED" -> mm.fileSaves++;
                case "GITHUB_PUSHED", "GITHUB_WEBHOOK_PUSH" -> mm.commits++;
                case "GITHUB_PR_CREATED" -> mm.pullRequests++;
                case "TASK_COMPLETED" -> mm.tasksCompleted++;
                case "COMMENT_ADDED" -> mm.comments++;
                case "CHAT_MESSAGE_SENT" -> mm.chatMessages++;
                case "TASK_TIME_LOGGED" -> mm.loggedSeconds += extractSeconds(e.getMetadata());
                default -> {}
            }
        }

        List<MemberContribution> rows = new ArrayList<>();
        double totalScore = 0.0;

        for (MutableMetrics mm : map.values()) {
            User u = userRepository.findById(mm.userId).orElse(null);
            String username = u != null ? u.getUsername() : mm.userId.toString();
            String fullName = u != null ? u.getFullName() : "Member";

            double loggedMinutes = Math.round((mm.loggedSeconds / 60.0) * 10.0) / 10.0;
            // Explainable weighted formula
            double score = (mm.commits * 15.0)
                + (mm.pullRequests * 20.0)
                + (mm.tasksCompleted * 18.0)
                + (mm.fileSaves * 5.0)
                + (mm.comments * 4.0)
                + (mm.chatMessages * 1.0)
                + (loggedMinutes * 0.5);
            score = Math.round(score * 100.0) / 100.0;
            totalScore += score;

            String evidence = String.format(
                "commits(%d)*15 + PRs(%d)*20 + tasksDone(%d)*18 + fileSaves(%d)*5 + comments(%d)*4 + chat(%d)*1 + timeMin(%.1f)*0.5",
                mm.commits, mm.pullRequests, mm.tasksCompleted, mm.fileSaves, mm.comments, mm.chatMessages, loggedMinutes
            );

            rows.add(new MemberContribution(
                mm.userId, username, fullName, mm.role,
                mm.commits, mm.pullRequests, mm.tasksCompleted, mm.fileSaves,
                mm.comments, mm.chatMessages, loggedMinutes, score, 0.0, evidence
            ));
        }

        final double finalTotal = totalScore;
        final double denom = finalTotal > 0 ? finalTotal : 1.0;
        List<MemberContribution> withShare = rows.stream()
            .map(r -> new MemberContribution(
                r.userId(), r.username(), r.fullName(), r.role(),
                r.commits(), r.pullRequests(), r.tasksCompleted(), r.fileSaves(),
                r.comments(), r.chatMessages(), r.loggedMinutes(), r.explainableScore(),
                finalTotal > 0 ? Math.round((r.explainableScore() / denom) * 10000.0) / 100.0 : 0.0,
                r.evidenceFormula()
            ))
            .sorted((a, b) -> Double.compare(b.explainableScore(), a.explainableScore()))
            .toList();

        return new ProjectContributionReport(projectId, totalScore, DISCLAIMER, withShare);
    }

    public List<PaySplitEntry> calculatePaySplit(UUID projectId, UUID actorId, double totalBudget) {
        if (totalBudget <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "totalBudget must be > 0");
        }
        ProjectContributionReport report = getReport(projectId, actorId);
        return report.members().stream()
            .map(m -> new PaySplitEntry(
                m.userId(),
                m.username(),
                m.role(),
                m.explainableScore(),
                m.sharePercent(),
                Math.round((totalBudget * (m.sharePercent() / 100.0)) * 100.0) / 100.0
            ))
            .toList();
    }

    @Transactional
    public ContributionDispute createDispute(UUID projectId, UUID userId, DisputeRequest req) {
        requirePermission(projectId, userId, "READ");
        if (req.reason() == null || req.reason().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dispute reason is required");
        }
        ContributionDispute d = new ContributionDispute();
        d.setProjectId(projectId);
        d.setUserId(userId);
        d.setReason(req.reason().trim());
        d.setEvidenceNote(req.evidenceNote());
        d = disputeRepository.save(d);
        auditLogService.recordEvent(projectId, userId, "CONTRIBUTION_DISPUTE_OPENED", "DISPUTE", d.getId().toString(), null, "{}");
        return d;
    }

    public List<ContributionDispute> listDisputes(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ");
        return disputeRepository.findByProjectIdOrderByCreatedAtDesc(projectId);
    }

    @Transactional
    public ContributionDispute resolveDispute(UUID projectId, UUID reviewerId, UUID disputeId, ResolveDisputeRequest req) {
        requirePermission(projectId, reviewerId, "MANAGE_MEMBERS");
        ContributionDispute d = disputeRepository.findById(disputeId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dispute not found"));
        if (!d.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Dispute does not belong to this project");
        }
        String status = req.status() == null ? "RESOLVED" : req.status().toUpperCase().trim();
        if (!Set.of("REVIEWED", "RESOLVED", "REJECTED").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid dispute status: " + status);
        }
        d.setStatus(status);
        d.setReviewerId(reviewerId);
        d.setResolutionNote(req.resolutionNote());
        d.setResolvedAt(Instant.now());
        d = disputeRepository.save(d);
        auditLogService.recordEvent(projectId, reviewerId, "CONTRIBUTION_DISPUTE_" + status, "DISPUTE", d.getId().toString(), null, "{}");
        return d;
    }

    public byte[] exportCsv(UUID projectId, UUID actorId) {
        ProjectContributionReport report = getReport(projectId, actorId);
        StringBuilder sb = new StringBuilder();
        sb.append("Username,Full Name,Role,Commits,PRs,Tasks Done,File Saves,Comments,Chat Messages,Logged Minutes,Explainable Score,Share %\n");
        for (MemberContribution m : report.members()) {
            sb.append(String.format(
                "\"%s\",\"%s\",\"%s\",%d,%d,%d,%d,%d,%d,%.1f,%.2f,%.2f%n",
                m.username(), m.fullName(), m.role(),
                m.commits(), m.pullRequests(), m.tasksCompleted(), m.fileSaves(),
                m.comments(), m.chatMessages(), m.loggedMinutes(),
                m.explainableScore(), m.sharePercent()
            ));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public byte[] exportExcel(UUID projectId, UUID actorId) {
        ProjectContributionReport report = getReport(projectId, actorId);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("Contributions");
            String[] cols = {"Username", "Full Name", "Role", "Commits", "PRs", "Tasks Done", "File Saves", "Comments", "Chat", "Minutes", "Score", "Share %"};
            Row header = sheet.createRow(0);
            for (int i = 0; i < cols.length; i++) header.createCell(i).setCellValue(cols[i]);

            int rowIdx = 1;
            for (MemberContribution m : report.members()) {
                Row r = sheet.createRow(rowIdx++);
                r.createCell(0).setCellValue(m.username());
                r.createCell(1).setCellValue(m.fullName());
                r.createCell(2).setCellValue(m.role());
                r.createCell(3).setCellValue(m.commits());
                r.createCell(4).setCellValue(m.pullRequests());
                r.createCell(5).setCellValue(m.tasksCompleted());
                r.createCell(6).setCellValue(m.fileSaves());
                r.createCell(7).setCellValue(m.comments());
                r.createCell(8).setCellValue(m.chatMessages());
                r.createCell(9).setCellValue(m.loggedMinutes());
                r.createCell(10).setCellValue(m.explainableScore());
                r.createCell(11).setCellValue(m.sharePercent());
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Excel export failed", e);
        }
    }

    public byte[] exportPdf(UUID projectId, UUID actorId) {
        ProjectContributionReport report = getReport(projectId, actorId);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document();
            PdfWriter.getInstance(doc, out);
            doc.open();
            doc.add(new Paragraph("Quantum-Secure Workspace — Contribution Evidence Report", FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14)));
            doc.add(new Paragraph("Project ID: " + projectId));
            doc.add(new Paragraph(DISCLAIMER + "\n\n"));

            PdfPTable table = new PdfPTable(7);
            table.setWidthPercentage(100);
            for (String h : List.of("User", "Role", "Commits", "PRs", "Tasks", "Score", "Share %")) {
                table.addCell(h);
            }
            for (MemberContribution m : report.members()) {
                table.addCell(m.username());
                table.addCell(m.role());
                table.addCell(String.valueOf(m.commits()));
                table.addCell(String.valueOf(m.pullRequests()));
                table.addCell(String.valueOf(m.tasksCompleted()));
                table.addCell(String.format("%.2f", m.explainableScore()));
                table.addCell(String.format("%.2f%%", m.sharePercent()));
            }
            doc.add(table);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("PDF export failed", e);
        }
    }

    private long extractSeconds(String metadata) {
        try {
            JsonNode n = objectMapper.readTree(metadata);
            return n.path("seconds").asLong(0L);
        } catch (Exception e) {
            return 0L;
        }
    }

    private void requirePermission(UUID projectId, UUID userId, String action) {
        var decision = aclService.checkPermission(projectId, userId, action, "analytics");
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private static class MutableMetrics {
        final UUID userId;
        final String role;
        int commits = 0;
        int pullRequests = 0;
        int tasksCompleted = 0;
        int fileSaves = 0;
        int comments = 0;
        int chatMessages = 0;
        long loggedSeconds = 0;

        MutableMetrics(UUID userId, String role) {
            this.userId = userId;
            this.role = role;
        }
    }

    public record MemberContribution(
        UUID userId, String username, String fullName, String role,
        int commits, int pullRequests, int tasksCompleted, int fileSaves,
        int comments, int chatMessages, double loggedMinutes,
        double explainableScore, double sharePercent, String evidenceFormula
    ) {}

    public record ProjectContributionReport(
        UUID projectId, double totalScore, String disclaimer, List<MemberContribution> members
    ) {}

    public record PaySplitEntry(
        UUID userId, String username, String role, double score, double sharePercent, double payoutAmount
    ) {}

    public record DisputeRequest(String reason, String evidenceNote) {}
    public record ResolveDisputeRequest(String status, String resolutionNote) {}
}
