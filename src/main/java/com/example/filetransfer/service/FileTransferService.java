package com.example.filetransfer.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.cache.annotation.CachePut;

import com.box.sdkgen.client.BoxClient;

import com.example.filetransfer.exception.HttpException;
import org.springframework.http.HttpStatus;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.GetUrlRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
@Service
public class FileTransferService {

    private final S3Client s3Client;
    private final BoxClient boxClient;

    @Value("${aws.s3.bucket-name}")
    private String bucketName;

    /**
     * Download files from AWS S3 using their keys.
     *
     * @param keys the keys of the objects in S3
     * @return List of downloaded Files
     */
    public List<CompletableFuture<File>> downloadFromS3Async(String... keys) {
        if (keys == null || keys.length == 0) return new ArrayList<>();
        log.info("Starting async download for {} files from S3...", keys.length);
        
        return Arrays.stream(keys).map(key -> CompletableFuture.supplyAsync(() -> {
            try {
                GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                        .bucket(bucketName)
                        .key(key)
                        .build();

                ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getObjectRequest);
                byte[] data = objectBytes.asByteArray();

                File tempFile = File.createTempFile("s3-", "-" + extractFileName(key));
                try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                    fos.write(data);
                }
                return tempFile;
            } catch (Exception e) {
                throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to download " + key + " from S3: " + e.getMessage(), e);
            }
        })).collect(Collectors.toList());
    }

    /**
     * Download files from Box using their file IDs.
     *
     * @param boxIds the IDs of the files in Box
     * @return List of downloaded Files
     */
    public List<CompletableFuture<File>> downloadFromBoxAsync(String... boxIds) {
        if (boxIds == null || boxIds.length == 0) return new ArrayList<>();
        log.info("Starting async download for {} files from Box...", boxIds.length);

        return Arrays.stream(boxIds).map(boxId -> CompletableFuture.supplyAsync(() -> {
            try {
                // Obtain the input stream from Box SDK Gen
                InputStream inputStream = boxClient.getDownloads().downloadFile(boxId);
                
                File tempFile = File.createTempFile("box-", "-" + boxId);
                try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = inputStream.read(buffer)) != -1) {
                        fos.write(buffer, 0, bytesRead);
                    }
                } finally {
                    if (inputStream != null) {
                        inputStream.close();
                    }
                }
                return tempFile;
            } catch (Exception e) {
                throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to download " + boxId + " from Box: " + e.getMessage(), e);
            }
        })).collect(Collectors.toList());
    }

    /**
     * Zip a list of files into a single zip file.
     *
     * @param files List of files to zip
     * @return The resulting zip file
     */
    public File zipFiles(List<File> files) {
        try {
            log.info("Zipping {} files...", files.size());
            File zipFile = File.createTempFile("merged-", ".zip");
            try (FileOutputStream fos = new FileOutputStream(zipFile);
                 ZipOutputStream zos = new ZipOutputStream(fos)) {

                for (File file : files) {
                    try (FileInputStream fis = new FileInputStream(file)) {
                        ZipEntry zipEntry = new ZipEntry(file.getName());
                        zos.putNextEntry(zipEntry);

                        byte[] buffer = new byte[1024];
                        int length;
                        while ((length = fis.read(buffer)) >= 0) {
                            zos.write(buffer, 0, length);
                        }
                        zos.closeEntry();
                    }
                }
            }
            return zipFile;
        } catch (Exception e) {
            throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to zip files: " + e.getMessage(), e);
        }
    }

    /**
     * Upload a file to AWS S3.
     *
     * @param zipFile The file to upload
     * @param key     The target key in S3
     * @return The S3 download URL
     */
    @CachePut(value = "zipUrls", key = "#key")
    public String uploadToS3(File zipFile, String key) {
        try {
            log.info("Uploading zip file to S3 with key: {}", key);
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build();

            s3Client.putObject(putObjectRequest, RequestBody.fromFile(zipFile));
            
            return s3Client.utilities().getUrl(GetUrlRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build()).toExternalForm();
        } catch (Exception e) {
            throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to upload to S3: " + e.getMessage(), e);
        }
    }

    /**
     * Delete temporary files.
     */
    public void cleanupFiles(List<File> files) {
        if (files != null) {
            for (File file : files) {
                try {
                    Files.deleteIfExists(file.toPath());
                } catch (IOException ignored) {}
            }
        }
    }

    /**
     * Helper method to extract file name from a path/key
     */
    private String extractFileName(String key) {
        int lastSlashIndex = key.lastIndexOf('/');
        if (lastSlashIndex >= 0 && lastSlashIndex < key.length() - 1) {
            return key.substring(lastSlashIndex + 1);
        }
        return key;
    }
}
