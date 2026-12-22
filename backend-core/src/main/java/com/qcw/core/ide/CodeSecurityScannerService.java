package com.qcw.core.ide;

import com.qcw.core.audit.AuditLogService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Automatic Secret & Static Code (SAST) Scanner executed on every file save.
 * Detects leaked API keys, private keys, hardcoded passwords, and common injection/RCE sinks.
 */
@Service
public class CodeSecurityScannerService {

    private record ScanRule(String ruleId, String category, String severity, Pattern pattern, String message) {}

    private static final List<ScanRule> RULES = List.of(
        // Secrets (CRITICAL)
        new ScanRule("SEC-AWS-KEY", "SECRET", "CRITICAL",
            Pattern.compile("AKIA[0-9A-Z]{16}"),
            "AWS Access Key ID detected. Store in Secret Vault instead of source code."),
        new ScanRule("SEC-GITHUB-PAT", "SECRET", "CRITICAL",
            Pattern.compile("(ghp_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})"),
            "GitHub Personal Access Token detected."),
        new ScanRule("SEC-STRIPE-LIVE", "SECRET", "CRITICAL",
            Pattern.compile("sk_live_[0-9a-zA-Z]{20,}"),
            "Stripe Live Secret Key detected."),
        new ScanRule("SEC-GOOGLE-API", "SECRET", "CRITICAL",
            Pattern.compile("AIza[0-9A-Za-z\\-_]{35}"),
            "Google API Key detected."),
        new ScanRule("SEC-PRIVATE-KEY", "SECRET", "CRITICAL",
            Pattern.compile("-----BEGIN (RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----"),
            "Private cryptographic key detected in source file."),
        new ScanRule("SEC-HARDCODED-SECRET", "SECRET", "HIGH",
            Pattern.compile("(?i)(api_key|secret_key|password|jwt_secret|client_secret)\\s*[:=]\\s*[\"'][^\"'\\s]{8,}[\"']"),
            "Potential hardcoded credential/secret literal detected."),

        // Static Code Analysis / SAST (HIGH / MEDIUM)
        new ScanRule("SAST-EVAL", "SAST", "HIGH",
            Pattern.compile("\\b(eval|exec)\\s*\\("),
            "Dynamic code execution (eval/exec) is a code-injection risk."),
        new ScanRule("SAST-JAVA-EXEC", "SAST", "HIGH",
            Pattern.compile("Runtime\\.getRuntime\\(\\)\\.exec\\s*\\("),
            "OS command execution via Runtime.exec() detected."),
        new ScanRule("SAST-XSS-HTML", "SAST", "HIGH",
            Pattern.compile("(dangerouslySetInnerHTML|\\.innerHTML\\s*=)"),
            "Unsafe DOM HTML injection sink (XSS risk) detected."),
        new ScanRule("SAST-SQLI-CONCAT", "SAST", "HIGH",
            Pattern.compile("(?i)(SELECT|INSERT|UPDATE|DELETE)\\s+.{0,40}\\+\\s*[a-zA-Z_][a-zA-Z0-9_]*"),
            "Potential SQL injection via string concatenation in query."),
        new ScanRule("SAST-SHELL-TRUE", "SAST", "MEDIUM",
            Pattern.compile("shell\\s*=\\s*True"),
            "Subprocess shell=True detected; prefer argument array."),
        new ScanRule("SAST-TLS-BYPASS", "SAST", "HIGH",
            Pattern.compile("(rejectUnauthorized\\s*:\\s*false|InsecureSkipVerify\\s*:\\s*true)"),
            "TLS certificate verification disabled.")
    );

    private final FileScanFindingRepository findingRepository;
    private final AuditLogService auditLogService;

    public CodeSecurityScannerService(
        FileScanFindingRepository findingRepository,
        AuditLogService auditLogService
    ) {
        this.findingRepository = findingRepository;
        this.auditLogService = auditLogService;
    }

    public List<ScanHit> scanBytes(byte[] content) {
        if (content == null || content.length == 0) {
            return List.of();
        }
        String text = new String(content, StandardCharsets.UTF_8);
        String[] lines = text.split("\\R");
        List<ScanHit> hits = new ArrayList<>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNum = i + 1;
            for (ScanRule rule : RULES) {
                if (rule.pattern().matcher(line).find()) {
                    hits.add(new ScanHit(rule.category(), rule.severity(), rule.ruleId(), lineNum, rule.message()));
                }
            }
        }
        return hits;
    }

    @Transactional
    public void saveFindings(UUID projectId, UUID fileId, int versionNumber, UUID actorId, List<ScanHit> hits) {
        for (ScanHit h : hits) {
            FileScanFinding f = new FileScanFinding();
            f.setProjectId(projectId);
            f.setFileId(fileId);
            f.setVersionNumber(versionNumber);
            f.setCategory(h.category());
            f.setSeverity(h.severity());
            f.setRuleId(h.ruleId());
            f.setLineNumber(h.lineNumber());
            f.setMessage(h.message());
            findingRepository.save(f);
        }
        if (!hits.isEmpty()) {
            auditLogService.recordEvent(
                projectId,
                actorId,
                "FILE_SCAN_FINDINGS",
                "FILE",
                fileId.toString(),
                null,
                "{\"findingsCount\":" + hits.size() + ",\"version\":" + versionNumber + "}"
            );
        }
    }

    public record ScanHit(String category, String severity, String ruleId, int lineNumber, String message) {}
}
