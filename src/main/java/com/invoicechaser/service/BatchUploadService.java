package com.invoicechaser.service;

import com.invoicechaser.config.StorageConfig;
import com.invoicechaser.exception.BatchZipValidationException;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.model.InvoiceBatch;
import com.invoicechaser.repository.InvoiceBatchRepository;
import com.invoicechaser.repository.InvoiceRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

@Service
public class BatchUploadService {

    private static final Set<String> SUPPORTED_INVOICE_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png", "webp", "tif", "tiff");
    private static final int MAX_INVALID_ENTRIES_SAMPLE = 50;
    private static final int MAX_INVOICE_FILES = 2000;

    private final StorageConfig storageConfig;
    private final InvoiceRepository invoiceRepository;
    private final InvoiceBatchRepository batchRepository;
    private final InvoiceProcessingService processingService;
    private final CustomerMappingService customerMappingService;
    private final PaymentLinkService paymentLinkService;

    public BatchUploadService(
            StorageConfig storageConfig,
            InvoiceRepository invoiceRepository,
            InvoiceBatchRepository batchRepository,
            InvoiceProcessingService processingService,
            CustomerMappingService customerMappingService,
            PaymentLinkService paymentLinkService
    ) {
        this.storageConfig = storageConfig;
        this.invoiceRepository = invoiceRepository;
        this.batchRepository = batchRepository;
        this.processingService = processingService;
        this.customerMappingService = customerMappingService;
        this.paymentLinkService = paymentLinkService;
    }

    public InvoiceBatch uploadBatch(MultipartFile invoicesZip, MultipartFile mappingFile) throws IOException {
        validateMultipartZip(invoicesZip);

        Path tempZip = Files.createTempFile("invoicechaser-batch-", ".zip");
        try {
            invoicesZip.transferTo(tempZip);
            scanZipStrict(tempZip);

            InvoiceBatch batch = new InvoiceBatch();
            batch.setOriginalZipName(invoicesZip.getOriginalFilename());
            batch.setStatus(InvoiceBatch.Status.RECEIVED);
            batch.setCreatedAt(LocalDateTime.now());
            batch = batchRepository.save(batch);

            if (mappingFile != null && !mappingFile.isEmpty()) {
                int imported = customerMappingService.importMappings(mappingFile);
                batch.setImportedMappings(imported);
            }

            Path storageDir = Paths.get(storageConfig.getStoragePath()).toAbsolutePath().normalize();
            Files.createDirectories(storageDir);

            try {
                int total = extractSupportedInvoicesFromZip(tempZip, batch, storageDir);
                if (total == 0) {
                    batch.setStatus(InvoiceBatch.Status.FAILED);
                    batch.setErrorMessage("No supported invoice files found in zip.");
                    batch.setCompletedAt(LocalDateTime.now());
                    return batchRepository.save(batch);
                }
                batch.setTotalFiles(total);
                batch.setStatus(InvoiceBatch.Status.PROCESSING);
                return batchRepository.save(batch);
            } catch (Exception e) {
                batch.setStatus(InvoiceBatch.Status.FAILED);
                batch.setErrorMessage(e.getMessage());
                batch.setCompletedAt(LocalDateTime.now());
                batchRepository.save(batch);
                throw e;
            }
        } finally {
            Files.deleteIfExists(tempZip);
        }
    }

    public InvoiceBatch getBatch(Long batchId) {
        return batchRepository.findById(batchId).orElseThrow();
    }

    /**
     * Ensures every non-directory, non-ignored file uses a supported invoice extension,
     * rejects unsafe paths, enforces max batch size, and requires at least one invoice.
     */
    private void scanZipStrict(Path zipPath) {
        try (ZipFile zipFile = new ZipFile(zipPath.toFile())) {
            List<String> invalidSample = new ArrayList<>();
            int totalInvalid = 0;
            int supportedCount = 0;
            for (ZipEntry entry : zipFile.stream().toList()) {
                if (entry.isDirectory()) {
                    continue;
                }
                String raw = entry.getName().replace('\\', '/');
                if (hasDotDotSegment(raw)) {
                    throw new IllegalArgumentException(
                            "ZIP contains invalid paths (.. segments are not allowed): " + raw
                    );
                }
                if (isIgnorableZipEntry(raw)) {
                    continue;
                }
                String baseName = Paths.get(raw).getFileName().toString();
                if (!isSupportedInvoiceFile(baseName)) {
                    totalInvalid++;
                    if (invalidSample.size() < MAX_INVALID_ENTRIES_SAMPLE) {
                        invalidSample.add(raw);
                    }
                } else {
                    supportedCount++;
                }
            }
            if (totalInvalid > 0) {
                throw new BatchZipValidationException(
                        "The ZIP contains unsupported files. Only PDF and images "
                                + "(pdf, jpg, jpeg, png, webp, tif, tiff) are allowed. "
                                + "Remove or replace the listed entries and try again.",
                        invalidSample,
                        totalInvalid
                );
            }
            if (supportedCount == 0) {
                throw new IllegalArgumentException(
                        "No supported invoice files found in the ZIP. Add PDF or image files; "
                                + "metadata such as __MACOSX is ignored."
                );
            }
            if (supportedCount > MAX_INVOICE_FILES) {
                throw new IllegalArgumentException(
                        "Too many invoice files in one batch (" + supportedCount + "). Maximum is " + MAX_INVOICE_FILES + "."
                );
            }
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Could not read the ZIP archive. It may be corrupted, truncated, or not a valid ZIP file.",
                    e
            );
        }
    }

    private int extractSupportedInvoicesFromZip(Path zipPath, InvoiceBatch batch, Path storageDir) throws IOException {
        int total = 0;
        try (ZipFile zipFile = new ZipFile(zipPath.toFile())) {
            for (ZipEntry entry : zipFile.stream().toList()) {
                if (entry.isDirectory()) {
                    continue;
                }
                String raw = entry.getName().replace('\\', '/');
                if (hasDotDotSegment(raw)) {
                    throw new IllegalArgumentException("Invalid zip entry path.");
                }
                if (isIgnorableZipEntry(raw)) {
                    continue;
                }
                String originalName = sanitizeFileName(entry.getName());
                if (!isSupportedInvoiceFile(originalName)) {
                    throw new IllegalStateException("Unexpected unsupported file after validation: " + raw);
                }

                String storedName = UUID.randomUUID() + "_" + originalName;
                Path dest = storageDir.resolve(storedName).normalize();
                if (!dest.startsWith(storageDir)) {
                    throw new IllegalArgumentException("Invalid zip entry path.");
                }
                try (InputStream in = zipFile.getInputStream(entry)) {
                    Files.copy(in, dest, StandardCopyOption.REPLACE_EXISTING);
                }

                Invoice invoice = new Invoice();
                invoice.setFilePath(dest.toString());
                invoice.setOriginalFileName(originalName);
                invoice.setBatchId(batch.getId());
                invoice.setStatus(Invoice.Status.PENDING);
                invoice.setProcessingError("Queued for OCR processing.");
                invoice = invoiceRepository.save(invoice);
                paymentLinkService.ensurePaymentLink(invoice);
                invoice = invoiceRepository.save(invoice);
                processingService.processInvoiceAsync(invoice.getId());
                total++;
            }
        }
        return total;
    }

    private void validateMultipartZip(MultipartFile invoicesZip) {
        if (invoicesZip == null || invoicesZip.isEmpty()) {
            throw new IllegalArgumentException("Invoice zip file is required.");
        }
        String name = invoicesZip.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IllegalArgumentException("Only .zip file is supported for batch upload.");
        }
    }

    private static boolean hasDotDotSegment(String path) {
        String norm = path.replace('\\', '/');
        for (String segment : norm.split("/")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isIgnorableZipEntry(String relativePath) {
        String norm = relativePath.replace('\\', '/');
        String lower = norm.toLowerCase(Locale.ROOT);
        if (lower.startsWith("__macosx/")) {
            return true;
        }
        String base = Paths.get(norm).getFileName().toString().toLowerCase(Locale.ROOT);
        return ".ds_store".equals(base) || "thumbs.db".equals(base) || "desktop.ini".equals(base);
    }

    private String sanitizeFileName(String input) {
        String name = Paths.get(input).getFileName().toString();
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private boolean isSupportedInvoiceFile(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return false;
        }
        String extension = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        return SUPPORTED_INVOICE_EXTENSIONS.contains(extension);
    }

}
