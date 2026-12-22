package com.qcw.core.files;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

@Service
public class MinioStorageService {

    private static final Logger log = LoggerFactory.getLogger(MinioStorageService.class);

    private final MinioClient minioClient;
    private final String bucket;

    public MinioStorageService(
        @Value("${qcw.storage.minio.endpoint}") String endpoint,
        @Value("${qcw.storage.minio.access-key}") String accessKey,
        @Value("${qcw.storage.minio.secret-key}") String secretKey,
        @Value("${qcw.storage.minio.bucket}") String bucket
    ) {
        this.bucket = bucket;
        this.minioClient = MinioClient.builder()
            .endpoint(endpoint)
            .credentials(accessKey, secretKey)
            .build();
    }

    @PostConstruct
    public void ensureBucket() {
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("Created MinIO bucket: {}", bucket);
            }
        } catch (Exception e) {
            log.warn("Could not verify/create MinIO bucket {} on startup: {}", bucket, e.getMessage());
        }
    }

    public void putBytes(String objectKey, byte[] content, String contentType) {
        try {
            ensureBucket();
            minioClient.putObject(
                PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectKey)
                    .stream(new ByteArrayInputStream(content), content.length, -1)
                    .contentType(contentType == null ? "application/octet-stream" : contentType)
                    .build()
            );
        } catch (Exception e) {
            throw new IllegalStateException("Failed to upload object to MinIO: " + objectKey, e);
        }
    }

    public byte[] getBytes(String objectKey) {
        try (InputStream stream = minioClient.getObject(
            GetObjectArgs.builder().bucket(bucket).object(objectKey).build()
        )) {
            return stream.readAllBytes();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read object from MinIO: " + objectKey, e);
        }
    }

    public void deleteObject(String objectKey) {
        try {
            minioClient.removeObject(
                RemoveObjectArgs.builder().bucket(bucket).object(objectKey).build()
            );
        } catch (Exception e) {
            log.warn("Failed to delete MinIO object {}: {}", objectKey, e.getMessage());
        }
    }
}
