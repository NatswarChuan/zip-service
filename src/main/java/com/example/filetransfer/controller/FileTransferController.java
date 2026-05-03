package com.example.filetransfer.controller;

import com.example.filetransfer.service.FileTransferService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.example.filetransfer.exception.HttpException;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;


import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/transfer")
public class FileTransferController {
    private final FileTransferService fileTransferService;

    @PostMapping
    public ResponseEntity<String> transferFiles(
            @RequestParam(required = false) String[] s3Keys,
            @RequestParam(required = false) String[] boxIds,
            @RequestParam String uploadKey) {
        if ((s3Keys == null || s3Keys.length == 0) && (boxIds == null || boxIds.length == 0)) {
            log.warn("Invalid request: No S3 keys or Box IDs provided.");
            throw new HttpException(HttpStatus.BAD_REQUEST, "Must provide at least one S3 key or Box ID.");
        }
        log.info("Starting file transfer process to uploadKey: {}", uploadKey);
        List<File> allDownloadedFiles = new ArrayList<>();
        File zipFile = null;
        try {
            List<CompletableFuture<File>> downloadTasks = new ArrayList<>();

            // 1. Start async downloads from S3
            if (s3Keys != null && s3Keys.length > 0) {
                downloadTasks.addAll(fileTransferService.downloadFromS3Async(s3Keys));
            }
            // 2. Start async downloads from Box
            if (boxIds != null && boxIds.length > 0) {
                downloadTasks.addAll(fileTransferService.downloadFromBoxAsync(boxIds));
            }

            // Wait for all downloads to finish in parallel
            CompletableFuture.allOf(downloadTasks.toArray(new CompletableFuture<?>[0])).join();

            // Collect all downloaded files
            allDownloadedFiles = downloadTasks.stream()
                    .map(CompletableFuture::join)
                    .collect(Collectors.toList());

            // 3. Zip files
            zipFile = fileTransferService.zipFiles(allDownloadedFiles);
            // 4. Upload to S3
            String s3Url = fileTransferService.uploadToS3(zipFile, uploadKey);
            return ResponseEntity.ok("Files zipped and uploaded to S3 successfully.\nDownload URL: " + s3Url);
        } catch (CompletionException e) {
            log.error("Async error occurred during transfer process", e);
            if (e.getCause() instanceof HttpException) {
                throw (HttpException) e.getCause();
            }
            throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Error occurred during async transfer: " + e.getMessage(), e);
        } catch (HttpException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error occurred during transfer process", e);
            throw new HttpException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Error occurred during transfer: " + e.getMessage(), e);
        } finally {
            // 5. Clean up temporary files
            fileTransferService.cleanupFiles(allDownloadedFiles);
            if (zipFile != null && zipFile.exists()) {
                zipFile.delete();
            }
        }
    }
}