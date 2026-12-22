package com.qcw.core.analytics;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/contributions")
public class ContributionController {

    private final ContributionService contributionService;

    public ContributionController(ContributionService contributionService) {
        this.contributionService = contributionService;
    }

    @GetMapping
    public ResponseEntity<ContributionService.ProjectContributionReport> getReport(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(contributionService.getReport(projectId, (UUID) auth.getPrincipal()));
    }

    @GetMapping("/pay-split")
    public ResponseEntity<List<ContributionService.PaySplitEntry>> paySplit(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestParam double totalBudget
    ) {
        return ResponseEntity.ok(contributionService.calculatePaySplit(projectId, (UUID) auth.getPrincipal(), totalBudget));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportReport(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestParam(defaultValue = "csv") String format
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        String fmt = format.toLowerCase().trim();
        return switch (fmt) {
            case "xlsx", "excel" -> ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"contributions-" + projectId + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(contributionService.exportExcel(projectId, userId));
            case "pdf" -> ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"contributions-" + projectId + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(contributionService.exportPdf(projectId, userId));
            default -> ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"contributions-" + projectId + ".csv\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(contributionService.exportCsv(projectId, userId));
        };
    }

    @GetMapping("/disputes")
    public ResponseEntity<List<ContributionDispute>> listDisputes(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        return ResponseEntity.ok(contributionService.listDisputes(projectId, (UUID) auth.getPrincipal()));
    }

    @PostMapping("/disputes")
    public ResponseEntity<ContributionDispute> createDispute(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody ContributionService.DisputeRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(contributionService.createDispute(projectId, (UUID) auth.getPrincipal(), request));
    }

    @PatchMapping("/disputes/{disputeId}")
    public ResponseEntity<ContributionDispute> resolveDispute(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID disputeId,
        @RequestBody ContributionService.ResolveDisputeRequest request
    ) {
        return ResponseEntity.ok(
            contributionService.resolveDispute(projectId, (UUID) auth.getPrincipal(), disputeId, request)
        );
    }
}
