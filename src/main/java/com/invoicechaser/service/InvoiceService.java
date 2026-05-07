package com.invoicechaser.service;

import com.invoicechaser.api.BatchSummaryDto;
import com.invoicechaser.api.CashflowForecastDto;
import com.invoicechaser.api.CashflowPointDto;
import com.invoicechaser.api.InvoiceSummaryDto;
import com.invoicechaser.api.MessagePreviewDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.api.UpdateInvoiceRequest;
import com.invoicechaser.config.StorageConfig;
import com.invoicechaser.model.InboundEmailResponse;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.model.InvoiceBatch;
import com.invoicechaser.repository.InboundEmailResponseRepository;
import com.invoicechaser.repository.InvoiceBatchRepository;
import com.invoicechaser.repository.InvoiceRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.Comparator;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class InvoiceService {
    private static final Set<String> SUPPORTED_INVOICE_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png", "webp", "tif", "tiff");
    private static final Set<String> PROJECTED_COLLECTION_RESPONSE_TYPES = Set.of("PROMISE_TO_PAY", "INFO");
    private static final long MAX_SINGLE_INVOICE_UPLOAD_BYTES = 25L * 1024L * 1024L;

    private final StorageConfig storageConfig;
    private final InvoiceRepository repository;
    private final InvoiceBatchRepository batchRepository;
    private final InvoiceProcessingService processingService;
    private final InvoiceEmailService invoiceEmailService;
    private final BatchUploadService batchUploadService;
    private final CustomerMappingService customerMappingService;
    private final PaymentLinkService paymentLinkService;
    private final InboundEmailResponseRepository inboundEmailResponseRepository;

    public InvoiceService(
            StorageConfig storageConfig,
            InvoiceRepository repository,
            InvoiceBatchRepository batchRepository,
            InvoiceProcessingService processingService,
            InvoiceEmailService invoiceEmailService,
            BatchUploadService batchUploadService,
            CustomerMappingService customerMappingService,
            PaymentLinkService paymentLinkService,
            InboundEmailResponseRepository inboundEmailResponseRepository
    ) {
        this.storageConfig = storageConfig;
        this.repository = repository;
        this.batchRepository = batchRepository;
        this.processingService = processingService;
        this.invoiceEmailService = invoiceEmailService;
        this.batchUploadService = batchUploadService;
        this.customerMappingService = customerMappingService;
        this.paymentLinkService = paymentLinkService;
        this.inboundEmailResponseRepository = inboundEmailResponseRepository;
    }

    public Invoice uploadInvoice(MultipartFile file, String customerEmail) throws IOException {
        validateUpload(file);
        validateOptionalEmail(customerEmail);

        String filename = UUID.randomUUID() + "_" + sanitizeFilename(file.getOriginalFilename());
        Path storageDir = Paths.get(storageConfig.getStoragePath()).toAbsolutePath().normalize();
        Files.createDirectories(storageDir);

        Path destPath = storageDir.resolve(filename);
        file.transferTo(destPath);

        Invoice invoice = new Invoice();
        invoice.setFilePath(destPath.toString());
        invoice.setOriginalFileName(file.getOriginalFilename());
        invoice.setCustomerEmail(blankToNull(customerEmail));
        invoice.setStatus(Invoice.Status.PENDING);
        invoice.setProcessingError("Queued for OCR processing.");

        invoice = repository.save(invoice);
        paymentLinkService.ensurePaymentLink(invoice);
        invoice = repository.save(invoice);
        processingService.processInvoiceAsync(invoice.getId());
        return invoice;
    }

    public Invoice getInvoice(Long id) {
        return repository.findById(id).orElseThrow();
    }

    public Invoice reprocessInvoice(Long id) {
        Invoice invoice = repository.findById(id).orElseThrow();
        if (invoice.getStatus() == Invoice.Status.PAID) {
            throw new IllegalArgumentException("Paid invoice cannot be reprocessed.");
        }
        invoice.setStatus(Invoice.Status.PENDING);
        invoice.setProcessingError("Queued for OCR reprocessing.");
        repository.save(invoice);
        processingService.processInvoiceAsync(invoice.getId());
        return invoice;
    }

    public Invoice updateInvoice(Long id, UpdateInvoiceRequest request) {
        Invoice invoice = repository.findById(id).orElseThrow();
        if (request.customerName() != null) {
            String value = request.customerName().trim();
            invoice.setCustomerName(value.isEmpty() ? null : value);
        }
        if (request.customerEmail() != null) {
            String value = request.customerEmail().trim();
            if (!value.isEmpty()) {
                validateOptionalEmail(value);
                invoice.setCustomerEmail(value);
            } else {
                invoice.setCustomerEmail(null);
            }
        }
        if (request.invoiceNumber() != null) {
            String value = request.invoiceNumber().trim();
            invoice.setInvoiceNumber(value.isEmpty() ? null : value);
        }
        if (request.amount() != null) {
            if (request.amount().doubleValue() < 0) {
                throw new IllegalArgumentException("amount must be >= 0.");
            }
            invoice.setAmount(request.amount());
        }
        if (request.dueDate() != null) {
            String dueDateRaw = request.dueDate().trim();
            if (dueDateRaw.isEmpty()) {
                invoice.setDueDate(null);
            } else {
                try {
                    invoice.setDueDate(LocalDate.parse(dueDateRaw));
                } catch (Exception ex) {
                    throw new IllegalArgumentException("dueDate must be in yyyy-MM-dd format.");
                }
            }
        }
        if (invoice.getStatus() == Invoice.Status.ERROR
                && invoice.getProcessingError() != null
                && invoice.getProcessingError().startsWith("Manual review required:")
                && invoice.getAmount() != null
                && invoice.getDueDate() != null) {
            invoice.setStatus(Invoice.Status.PROCESSED);
            invoice.setProcessingError(null);
        }
        return repository.save(invoice);
    }

    public void deleteInvoice(Long id) {
        Invoice invoice = repository.findById(id).orElseThrow();
        repository.delete(invoice);
    }

    public Map<String, Object> sendInvoiceEmail(Long id, String email) {
        validateOptionalEmail(email);
        invoiceEmailService.sendInvoiceToCustomer(id, email);
        return Map.of(
                "invoiceId", id,
                "status", "SENT",
                "message", "Invoice email sent successfully."
        );
    }

    public MessagePreviewDto previewInvoiceMessage(Long id, String type) {
        return invoiceEmailService.previewMessage(id, type);
    }

    public Map<String, Object> sendRemindersNow() {
        int sent = invoiceEmailService.sendDueReminders();
        return Map.of(
                "status", "COMPLETED",
                "sent", sent
        );
    }

    public Map<String, Object> sendOverdueRemindersNow() {
        int sent = invoiceEmailService.sendOverdueRemindersNow();
        return Map.of(
                "status", "COMPLETED",
                "sent", sent
        );
    }

    public Map<String, Object> sendTestEmail(String toEmail) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("toEmail is required.");
        }
        validateOptionalEmail(toEmail);
        invoiceEmailService.sendTestEmail(toEmail);
        return Map.of(
                "status", "SENT",
                "message", "Test email sent successfully.",
                "toEmail", toEmail
        );
    }

    public InvoiceBatch uploadBatch(MultipartFile invoicesZip, MultipartFile mappingFile) throws IOException {
        return batchUploadService.uploadBatch(invoicesZip, mappingFile);
    }

    public InvoiceBatch getBatch(Long batchId) {
        return batchUploadService.getBatch(batchId);
    }

    public PageResponse<InvoiceSummaryDto> listInvoices(
            int page,
            int size,
            String sortBy,
            String sortDir,
            String status,
            String customer,
            String invoiceNumber,
            Long batchId
    ) {
        Pageable pageable = buildPageable(page, size, sortBy, sortDir, "id", Set.of("id", "dueDate", "paidAt", "createdAt", "status"));
        Specification<Invoice> spec = (root, query, cb) -> {
            java.util.List<Predicate> predicates = new java.util.ArrayList<>();
            if (status != null && !status.isBlank()) {
                String normalizedStatus = status.toUpperCase(Locale.ROOT);
                switch (normalizedStatus) {
                    case "READY" -> predicates.add(cb.and(
                            cb.equal(root.get("status"), Invoice.Status.PROCESSED),
                            cb.isNull(root.get("lastReminderSentOn")),
                            cb.isNull(root.get("responseReceivedAt")),
                            cb.or(
                                    cb.isNull(root.get("dueDate")),
                                    cb.greaterThanOrEqualTo(root.get("dueDate"), LocalDate.now())
                            )
                    ));
                    case "REMINDER_ACTIVE" -> predicates.add(cb.and(
                            cb.equal(root.get("status"), Invoice.Status.PROCESSED),
                            cb.isNotNull(root.get("lastReminderSentOn")),
                            cb.isNull(root.get("responseReceivedAt")),
                            cb.or(
                                    cb.isNull(root.get("dueDate")),
                                    cb.greaterThanOrEqualTo(root.get("dueDate"), LocalDate.now())
                            )
                    ));
                    case "OVERDUE" -> predicates.add(cb.and(
                            cb.notEqual(root.get("status"), Invoice.Status.PAID),
                            cb.isNull(root.get("responseReceivedAt")),
                            cb.or(
                                    cb.equal(root.get("status"), Invoice.Status.OVERDUE),
                                    cb.lessThan(root.get("dueDate"), LocalDate.now())
                            )
                    ));
                    case "NEEDS_ATTENTION", "MANUAL_REVIEW" -> predicates.add(cb.equal(root.get("status"), Invoice.Status.ERROR));
                    default -> predicates.add(cb.equal(root.get("status"), Invoice.Status.valueOf(normalizedStatus)));
                }
            }
            if (customer != null && !customer.isBlank()) {
                String normalizedCustomer = customer.toUpperCase(Locale.ROOT);
                predicates.add(cb.or(
                        cb.like(cb.upper(root.get("customerName")), "%" + normalizedCustomer + "%"),
                        cb.like(cb.upper(root.get("customerEmail")), "%" + normalizedCustomer + "%")
                ));
            }
            if (invoiceNumber != null && !invoiceNumber.isBlank()) {
                predicates.add(cb.like(cb.upper(root.get("invoiceNumber")), "%" + invoiceNumber.toUpperCase(Locale.ROOT) + "%"));
            }
            if (batchId != null) {
                predicates.add(cb.equal(root.get("batchId"), batchId));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Invoice> result = repository.findAll(spec, pageable);
        return new PageResponse<>(
                result.getContent().stream().map(InvoiceSummaryDto::fromEntity).collect(Collectors.toList()),
                result.getTotalElements(),
                result.getTotalPages(),
                result.getNumber(),
                result.getSize()
        );
    }

    public PageResponse<BatchSummaryDto> listBatches(
            int page,
            int size,
            String sortBy,
            String sortDir,
            String status
    ) {
        Pageable pageable = buildPageable(page, size, sortBy, sortDir, "createdAt", Set.of("id", "createdAt", "completedAt", "status"));
        Specification<InvoiceBatch> spec = (root, query, cb) -> {
            if (status == null || status.isBlank()) {
                return cb.conjunction();
            }
            return cb.equal(root.get("status"), InvoiceBatch.Status.valueOf(status.toUpperCase(Locale.ROOT)));
        };
        Page<InvoiceBatch> result = batchRepository.findAll(spec, pageable);
        return new PageResponse<>(
                result.getContent().stream().map(BatchSummaryDto::fromEntity).collect(Collectors.toList()),
                result.getTotalElements(),
                result.getTotalPages(),
                result.getNumber(),
                result.getSize()
        );
    }

    public Map<String, Object> uploadCustomerMappings(MultipartFile mappingFile) throws IOException {
        int imported = customerMappingService.importMappings(mappingFile);
        return Map.of(
                "status", "COMPLETED",
                "imported", imported
        );
    }

    public Invoice markInvoicePaid(Long id, String paymentReference) {
        Invoice invoice = repository.findById(id).orElseThrow();
        invoice.setStatus(Invoice.Status.PAID);
        invoice.setPaidAt(LocalDateTime.now());
        if (paymentReference != null && !paymentReference.isBlank()) {
            invoice.setPaymentReference(paymentReference.trim());
        }
        invoice.setProcessingError(null);
        return repository.save(invoice);
    }

    public Invoice markInvoiceResponseReceived(Long id) {
        Invoice invoice = repository.findById(id).orElseThrow();
        invoice.setResponseReceivedAt(LocalDateTime.now());
        return repository.save(invoice);
    }

    public CashflowForecastDto getCashflowForecast(String period, String fromDate, String toDate) {
        String normalizedPeriod = normalizeForecastPeriod(period);
        LocalDate start = parseOptionalDate(fromDate);
        LocalDate end = parseOptionalDate(toDate);
        if (start != null && end != null && start.isAfter(end)) {
            throw new IllegalArgumentException("fromDate must be before or equal to toDate.");
        }

        List<Invoice> invoices = repository.findAll();
        Map<Long, InboundEmailResponse> latestResponsesByInvoiceId = latestResponsesByInvoiceId(invoices);
        Map<String, BucketAggregate> buckets = new LinkedHashMap<>();
        for (Invoice invoice : invoices) {
            if (invoice.getAmount() == null) {
                continue;
            }
            if (invoice.getStatus() == Invoice.Status.PAID) {
                LocalDate collectedDate = invoice.getPaidAt() != null
                        ? invoice.getPaidAt().toLocalDate()
                        : invoice.getDueDate();
                if (collectedDate == null || !isInDateWindow(collectedDate, start, end)) {
                    continue;
                }
                BucketAggregate aggregate = buckets.computeIfAbsent(bucketKey(collectedDate, normalizedPeriod), key -> new BucketAggregate());
                aggregate.collectedAmount = aggregate.collectedAmount.add(invoice.getAmount());
                aggregate.collectedInvoiceCount++;
            } else {
                LocalDate dueDate = invoice.getDueDate();
                if (dueDate == null || !isInDateWindow(dueDate, start, end)) {
                    continue;
                }
                BucketAggregate aggregate = buckets.computeIfAbsent(bucketKey(dueDate, normalizedPeriod), key -> new BucketAggregate());
                if (isProjectedCollection(invoice, latestResponsesByInvoiceId)) {
                    aggregate.projectedAmount = aggregate.projectedAmount.add(invoice.getAmount());
                    aggregate.projectedInvoiceCount++;
                } else {
                    aggregate.pendingAmount = aggregate.pendingAmount.add(invoice.getAmount());
                    aggregate.pendingInvoiceCount++;
                }
            }
        }

        List<CashflowPointDto> points = buckets.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getKey))
                .map(entry -> new CashflowPointDto(
                        entry.getKey(),
                        entry.getValue().collectedAmount.setScale(2, RoundingMode.HALF_UP),
                        entry.getValue().projectedAmount.setScale(2, RoundingMode.HALF_UP),
                        entry.getValue().pendingAmount.setScale(2, RoundingMode.HALF_UP),
                        entry.getValue().collectedInvoiceCount,
                        entry.getValue().projectedInvoiceCount,
                        entry.getValue().pendingInvoiceCount
                ))
                .toList();

        BigDecimal collectedAmount = points.stream()
                .map(CashflowPointDto::collectedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal pendingAmount = points.stream()
                .map(CashflowPointDto::pendingAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal projectedAmount = points.stream()
                .map(CashflowPointDto::projectedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        long collectedInvoiceCount = points.stream().mapToLong(CashflowPointDto::collectedInvoiceCount).sum();
        long projectedInvoiceCount = points.stream().mapToLong(CashflowPointDto::projectedInvoiceCount).sum();
        long pendingInvoiceCount = points.stream().mapToLong(CashflowPointDto::pendingInvoiceCount).sum();

        return new CashflowForecastDto(
                normalizedPeriod,
                start != null ? start.toString() : null,
                end != null ? end.toString() : null,
                collectedAmount,
                projectedAmount,
                pendingAmount,
                collectedInvoiceCount,
                projectedInvoiceCount,
                pendingInvoiceCount,
                points
        );
    }

    private String normalizeForecastPeriod(String period) {
        if (period == null || period.isBlank()) {
            return "MONTH";
        }
        String normalized = period.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("DAY", "WEEK", "MONTH").contains(normalized)) {
            throw new IllegalArgumentException("Unsupported period. Allowed: DAY, WEEK, MONTH.");
        }
        return normalized;
    }

    private String bucketKey(LocalDate dueDate, String period) {
        if ("DAY".equals(period)) {
            return dueDate.toString();
        }
        if ("WEEK".equals(period)) {
            WeekFields weekFields = WeekFields.ISO;
            int week = dueDate.get(weekFields.weekOfWeekBasedYear());
            int year = dueDate.get(weekFields.weekBasedYear());
            return year + "-W" + String.format("%02d", week);
        }
        return dueDate.getYear() + "-" + String.format("%02d", dueDate.getMonthValue());
    }

    private LocalDate parseOptionalDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return LocalDate.parse(value.trim());
    }

    private boolean isInDateWindow(LocalDate date, LocalDate start, LocalDate end) {
        return (start == null || !date.isBefore(start)) && (end == null || !date.isAfter(end));
    }

    private Map<Long, InboundEmailResponse> latestResponsesByInvoiceId(List<Invoice> invoices) {
        Set<Long> invoiceIds = invoices.stream()
                .map(Invoice::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (invoiceIds.isEmpty()) {
            return Map.of();
        }
        return inboundEmailResponseRepository.findLatestByInvoiceIds(invoiceIds).stream()
                .filter(response -> response.getInvoiceId() != null)
                .collect(Collectors.toMap(
                        InboundEmailResponse::getInvoiceId,
                        response -> response,
                        this::newerResponse
                ));
    }

    private InboundEmailResponse newerResponse(InboundEmailResponse left, InboundEmailResponse right) {
        if (left.getReceivedAt() == null) {
            return right;
        }
        if (right.getReceivedAt() == null) {
            return left;
        }
        return right.getReceivedAt().isAfter(left.getReceivedAt()) ? right : left;
    }

    private boolean isProjectedCollection(Invoice invoice, Map<Long, InboundEmailResponse> latestResponsesByInvoiceId) {
        if (invoice.getId() == null) {
            return false;
        }
        InboundEmailResponse latestResponse = latestResponsesByInvoiceId.get(invoice.getId());
        if (latestResponse == null || latestResponse.getResponseType() == null) {
            return false;
        }
        return PROJECTED_COLLECTION_RESPONSE_TYPES.contains(latestResponse.getResponseType().toUpperCase(Locale.ROOT));
    }

    private static class BucketAggregate {
        private BigDecimal collectedAmount = BigDecimal.ZERO;
        private BigDecimal projectedAmount = BigDecimal.ZERO;
        private BigDecimal pendingAmount = BigDecimal.ZERO;
        private long collectedInvoiceCount = 0L;
        private long projectedInvoiceCount = 0L;
        private long pendingInvoiceCount = 0L;
    }

    private void validateUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file is empty.");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("Uploaded file name is missing.");
        }
        if (file.getSize() > MAX_SINGLE_INVOICE_UPLOAD_BYTES) {
            throw new IllegalArgumentException("Invoice upload exceeds the 25 MB limit.");
        }
        String extension = getExtension(filename);
        if (!SUPPORTED_INVOICE_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException(
                    "Unsupported invoice file type. Supported extensions: "
                            + String.join(", ", SUPPORTED_INVOICE_EXTENSIONS)
            );
        }
    }

    private void validateOptionalEmail(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new IllegalArgumentException("Invalid email format.");
        }
    }

    private String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "invoice.dat";
        }
        return filename.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private String getExtension(String filename) {
        String safeName = filename == null ? "" : filename.trim();
        int dot = safeName.lastIndexOf('.');
        if (dot < 0 || dot == safeName.length() - 1) {
            return "";
        }
        return safeName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private Pageable buildPageable(int page, int size, String sortBy, String sortDir, String defaultSortBy, Set<String> allowedSortFields) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 200);
        String field = (sortBy == null || sortBy.isBlank()) ? defaultSortBy : sortBy;
        if (!allowedSortFields.contains(field)) {
            field = defaultSortBy;
        }
        Sort.Direction direction = "desc".equalsIgnoreCase(sortDir) ? Sort.Direction.DESC : Sort.Direction.ASC;
        return PageRequest.of(safePage, safeSize, Sort.by(direction, field));
    }
}
