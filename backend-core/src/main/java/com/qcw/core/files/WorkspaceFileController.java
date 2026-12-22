package com.qcw.core.files;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/files")
public class WorkspaceFileController {

    private final WorkspaceFileService fileService;

    public WorkspaceFileController(WorkspaceFileService fileService) {
        this.fileService = fileService;
    }

    @GetMapping
    public ResponseEntity<List<WorkspaceFile>> listFiles(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(fileService.listFiles(projectId, userId));
    }

    @PostMapping("/folder")
    public ResponseEntity<WorkspaceFile> createFolder(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody FolderRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(fileService.createFolder(projectId, userId, request.path()));
    }

    @PutMapping("/content")
    public ResponseEntity<WorkspaceFile> saveTextFile(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestBody SaveContentRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        byte[] bytes = (request.content() == null ? "" : request.content()).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok(fileService.saveFile(projectId, userId, request.path(), bytes, "text/plain; charset=utf-8"));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<WorkspaceFile> uploadFile(
        Authentication auth,
        @PathVariable UUID projectId,
        @RequestParam("path") String path,
        @RequestParam("file") MultipartFile file
    ) throws IOException {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(fileService.saveFile(projectId, userId, path, file.getBytes(), file.getContentType()));
    }

    @GetMapping("/{fileId}/download")
    public ResponseEntity<byte[]> downloadFile(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        WorkspaceFileService.FileDownload dl = fileService.downloadFile(projectId, userId, fileId);
        String filename = dl.path().contains("/")
            ? dl.path().substring(dl.path().lastIndexOf('/') + 1)
            : dl.path();
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(dl.content());
    }

    @GetMapping("/{fileId}/versions")
    public ResponseEntity<List<FileVersion>> listVersions(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(fileService.listVersions(projectId, userId, fileId));
    }

    @PostMapping("/{fileId}/versions/{versionNumber}/restore")
    public ResponseEntity<WorkspaceFile> restoreVersion(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId,
        @PathVariable int versionNumber
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(fileService.restoreVersion(projectId, userId, fileId, versionNumber));
    }

    @PatchMapping("/{fileId}/lock")
    public ResponseEntity<WorkspaceFile> setLock(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId,
        @RequestBody LockRequest request
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        return ResponseEntity.ok(fileService.setLock(projectId, userId, fileId, request.locked()));
    }

    @DeleteMapping("/{fileId}")
    public ResponseEntity<Map<String, String>> deleteFile(
        Authentication auth,
        @PathVariable UUID projectId,
        @PathVariable UUID fileId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        fileService.deleteFile(projectId, userId, fileId);
        return ResponseEntity.ok(Map.of("message", "File deleted"));
    }

    @GetMapping("/export-zip")
    public ResponseEntity<byte[]> exportZip(
        Authentication auth,
        @PathVariable UUID projectId
    ) {
        UUID userId = (UUID) auth.getPrincipal();
        byte[] zipBytes = fileService.exportProjectZip(projectId, userId);
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"project-" + projectId + ".zip\"")
            .contentType(MediaType.parseMediaType("application/zip"))
            .body(zipBytes);
    }

    public record FolderRequest(String path) {}
    public record SaveContentRequest(String path, String content) {}
    public record LockRequest(boolean locked) {}
}
