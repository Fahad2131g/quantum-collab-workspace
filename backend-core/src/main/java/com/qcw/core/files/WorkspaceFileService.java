package com.qcw.core.files;

import com.qcw.core.activity.ActivityEvent;
import com.qcw.core.activity.ActivityEventRepository;
import com.qcw.core.audit.AuditLogService;
import com.qcw.core.ide.CodeSecurityScannerService;
import com.qcw.core.rbac.AclService;
import com.qcw.core.security.crypto.CryptoService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class WorkspaceFileService {

    private final WorkspaceFileRepository fileRepository;
    private final FileVersionRepository versionRepository;
    private final ActivityEventRepository activityRepository;
    private final MinioStorageService minioStorageService;
    private final AclService aclService;
    private final AuditLogService auditLogService;
    private final CryptoService cryptoService;
    private final CodeSecurityScannerService scannerService;

    public WorkspaceFileService(
        WorkspaceFileRepository fileRepository,
        FileVersionRepository versionRepository,
        ActivityEventRepository activityRepository,
        MinioStorageService minioStorageService,
        AclService aclService,
        AuditLogService auditLogService,
        CryptoService cryptoService,
        CodeSecurityScannerService scannerService
    ) {
        this.fileRepository = fileRepository;
        this.versionRepository = versionRepository;
        this.activityRepository = activityRepository;
        this.minioStorageService = minioStorageService;
        this.aclService = aclService;
        this.auditLogService = auditLogService;
        this.cryptoService = cryptoService;
        this.scannerService = scannerService;
    }

    public List<WorkspaceFile> listFiles(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ", null);
        return fileRepository.findByProjectIdOrderByPathAsc(projectId);
    }

    @Transactional
    public WorkspaceFile createFolder(UUID projectId, UUID userId, String rawPath) {
        String path = sanitizePath(rawPath);
        requirePermission(projectId, userId, "WRITE", path);

        if (fileRepository.findByProjectIdAndPath(projectId, path).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Path already exists: " + path);
        }

        WorkspaceFile folder = new WorkspaceFile();
        folder.setProjectId(projectId);
        folder.setPath(path);
        folder.setFolder(true);
        folder.setUpdatedBy(userId);
        folder = fileRepository.save(folder);

        recordActivity(projectId, userId, "FOLDER_CREATED", "{\"path\":\"" + path + "\"}");
        auditLogService.recordEvent(projectId, userId, "FOLDER_CREATED", "FILE", folder.getId().toString(), null, "{\"path\":\"" + path + "\"}");
        return folder;
    }

    @Transactional
    public WorkspaceFile saveFile(UUID projectId, UUID userId, String rawPath, byte[] content, String contentType) {
        String path = sanitizePath(rawPath);
        requirePermission(projectId, userId, "WRITE", path);

        // Auto Secret & Static Code Scan before persisting
        List<CodeSecurityScannerService.ScanHit> scanHits = scannerService.scanBytes(content);
        List<CodeSecurityScannerService.ScanHit> criticalSecrets = scanHits.stream()
            .filter(h -> "SECRET".equals(h.category()) && "CRITICAL".equals(h.severity()))
            .toList();
        if (!criticalSecrets.isEmpty()) {
            auditLogService.recordEvent(
                projectId,
                userId,
                "SECRET_LEAK_BLOCKED",
                "FILE",
                path,
                null,
                "{\"ruleId\":\"" + criticalSecrets.get(0).ruleId() + "\",\"line\":" + criticalSecrets.get(0).lineNumber() + "}"
            );
            throw new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "SECRET_SCAN_BLOCKED: " + criticalSecrets.get(0).message() + " (line " + criticalSecrets.get(0).lineNumber() + ")"
            );
        }

        WorkspaceFile file = fileRepository.findByProjectIdAndPath(projectId, path).orElse(null);
        int nextVersion;
        if (file == null) {
            file = new WorkspaceFile();
            file.setProjectId(projectId);
            file.setPath(path);
            file.setFolder(false);
            nextVersion = 1;
            file = fileRepository.save(file);
        } else {
            if (file.isFolder()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot write file content to a folder: " + path);
            }
            if (file.isLocked()) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "File is locked and cannot be modified: " + path);
            }
            nextVersion = file.getCurrentVersion() + 1;
        }

        String objectKey = "projects/" + projectId + "/files/" + file.getId() + "/v" + nextVersion;
        String checksum = sha256Hex(content);
        minioStorageService.putBytes(objectKey, content, contentType);

        file.setCurrentVersion(nextVersion);
        file.setMinioObjectKey(objectKey);
        file.setSizeBytes(content.length);
        file.setUpdatedBy(userId);
        file.setUpdatedAt(Instant.now());
        file = fileRepository.save(file);

        FileVersion version = new FileVersion();
        version.setFileId(file.getId());
        version.setVersionNumber(nextVersion);
        version.setMinioObjectKey(objectKey);
        version.setSha256Checksum(checksum);
        version.setCreatedBy(userId);
        versionRepository.save(version);

        scannerService.saveFindings(projectId, file.getId(), nextVersion, userId, scanHits);
        recordActivity(projectId, userId, "FILE_SAVED", "{\"path\":\"" + path + "\",\"version\":" + nextVersion + "}");
        auditLogService.recordEvent(projectId, userId, "FILE_SAVED", "FILE", file.getId().toString(), null, "{\"path\":\"" + path + "\",\"version\":" + nextVersion + "}");
        return file;
    }

    public FileDownload downloadFile(UUID projectId, UUID userId, UUID fileId) {
        WorkspaceFile file = getFileOwnedByProject(projectId, fileId);
        requirePermission(projectId, userId, "READ", file.getPath());
        if (file.isFolder() || file.getMinioObjectKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot download a folder");
        }
        byte[] bytes = minioStorageService.getBytes(file.getMinioObjectKey());
        return new FileDownload(file.getPath(), bytes);
    }

    public List<FileVersion> listVersions(UUID projectId, UUID userId, UUID fileId) {
        WorkspaceFile file = getFileOwnedByProject(projectId, fileId);
        requirePermission(projectId, userId, "READ", file.getPath());
        return versionRepository.findByFileIdOrderByVersionNumberDesc(fileId);
    }

    @Transactional
    public WorkspaceFile restoreVersion(UUID projectId, UUID userId, UUID fileId, int versionNumber) {
        WorkspaceFile file = getFileOwnedByProject(projectId, fileId);
        requirePermission(projectId, userId, "WRITE", file.getPath());
        if (file.isLocked()) {
            throw new ResponseStatusException(HttpStatus.LOCKED, "File is locked");
        }

        FileVersion target = versionRepository.findByFileIdAndVersionNumber(fileId, versionNumber)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Version not found: v" + versionNumber));

        byte[] content = minioStorageService.getBytes(target.getMinioObjectKey());
        int nextVersion = file.getCurrentVersion() + 1;
        String newKey = "projects/" + projectId + "/files/" + file.getId() + "/v" + nextVersion;
        minioStorageService.putBytes(newKey, content, "application/octet-stream");

        file.setCurrentVersion(nextVersion);
        file.setMinioObjectKey(newKey);
        file.setSizeBytes(content.length);
        file.setUpdatedBy(userId);
        file.setUpdatedAt(Instant.now());
        file = fileRepository.save(file);

        FileVersion restored = new FileVersion();
        restored.setFileId(file.getId());
        restored.setVersionNumber(nextVersion);
        restored.setMinioObjectKey(newKey);
        restored.setSha256Checksum(target.getSha256Checksum());
        restored.setCreatedBy(userId);
        versionRepository.save(restored);

        recordActivity(projectId, userId, "FILE_RESTORED", "{\"path\":\"" + file.getPath() + "\",\"restoredFrom\":" + versionNumber + "}");
        auditLogService.recordEvent(projectId, userId, "FILE_RESTORED", "FILE", file.getId().toString(), null, "{\"restoredFrom\":" + versionNumber + "}");
        return file;
    }

    @Transactional
    public WorkspaceFile setLock(UUID projectId, UUID userId, UUID fileId, boolean locked) {
        WorkspaceFile file = getFileOwnedByProject(projectId, fileId);
        requirePermission(projectId, userId, "MANAGE_MEMBERS", file.getPath());
        file.setLocked(locked);
        file.setUpdatedAt(Instant.now());
        file = fileRepository.save(file);
        auditLogService.recordEvent(projectId, userId, locked ? "FILE_LOCKED" : "FILE_UNLOCKED", "FILE", file.getId().toString(), null, "{}");
        return file;
    }

    @Transactional
    public void deleteFile(UUID projectId, UUID userId, UUID fileId) {
        WorkspaceFile file = getFileOwnedByProject(projectId, fileId);
        requirePermission(projectId, userId, "DELETE", file.getPath());
        if (file.isLocked()) {
            throw new ResponseStatusException(HttpStatus.LOCKED, "Cannot delete a locked file");
        }

        List<FileVersion> versions = versionRepository.findByFileIdOrderByVersionNumberDesc(fileId);
        for (FileVersion v : versions) {
            minioStorageService.deleteObject(v.getMinioObjectKey());
        }
        fileRepository.delete(file);
        recordActivity(projectId, userId, "FILE_DELETED", "{\"path\":\"" + file.getPath() + "\"}");
        auditLogService.recordEvent(projectId, userId, "FILE_DELETED", "FILE", fileId.toString(), null, "{\"path\":\"" + file.getPath() + "\"}");
    }

    public byte[] exportProjectZip(UUID projectId, UUID userId) {
        requirePermission(projectId, userId, "READ", null);
        List<WorkspaceFile> files = fileRepository.findByProjectIdOrderByPathAsc(projectId);

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (WorkspaceFile f : files) {
                if (f.isFolder() || f.getMinioObjectKey() == null) {
                    continue;
                }
                byte[] content = minioStorageService.getBytes(f.getMinioObjectKey());
                ZipEntry entry = new ZipEntry(f.getPath());
                zos.putNextEntry(entry);
                zos.write(content);
                zos.closeEntry();
            }
            zos.finish();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build project ZIP", e);
        }
    }

    private WorkspaceFile getFileOwnedByProject(UUID projectId, UUID fileId) {
        WorkspaceFile file = fileRepository.findById(fileId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found"));
        if (!file.getProjectId().equals(projectId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "File does not belong to this project");
        }
        return file;
    }

    private void requirePermission(UUID projectId, UUID userId, String action, String path) {
        AclService.AclDecision decision = aclService.checkPermission(projectId, userId, action, path);
        if (!decision.allowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private void recordActivity(UUID projectId, UUID userId, String eventType, String metadata) {
        ActivityEvent event = new ActivityEvent();
        event.setProjectId(projectId);
        event.setUserId(userId);
        event.setEventType(eventType);
        event.setMetadata(metadata);
        activityRepository.save(event);
    }

    private String sanitizePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Path is required");
        }
        String normalized = rawPath.replace("\\", "/").replaceAll("^/+", "").replaceAll("/+$", "");
        if (normalized.isBlank() || normalized.contains("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: " + rawPath);
        }
        return normalized;
    }

    private String sha256Hex(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            return cryptoService.sha256Hex(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    public record FileDownload(String path, byte[] content) {}
}
