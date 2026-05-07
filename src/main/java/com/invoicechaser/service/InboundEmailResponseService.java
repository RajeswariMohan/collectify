package com.invoicechaser.service;

import com.invoicechaser.ai.AiCustomerResponseClassifierService;
import com.invoicechaser.api.InboundEmailResponseDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.model.CustomerEmailMapping;
import com.invoicechaser.model.InboundEmailResponse;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.repository.CustomerEmailMappingRepository;
import com.invoicechaser.repository.InboundEmailResponseRepository;
import com.invoicechaser.repository.InvoiceRepository;
import jakarta.mail.*;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;
import jakarta.mail.search.SearchTerm;
import jakarta.persistence.criteria.Predicate;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class InboundEmailResponseService {
    private static final Pattern INVOICE_ID_PATTERN = Pattern.compile("(?i)invoice\\s*#?\\s*(\\d+)");
    private static final Pattern PAYMENT_REFERENCE_PATTERN = Pattern.compile(
            "(?i)\\b(?:utr|transaction\\s*(?:id|no|number)?|txn\\s*(?:id|no|number)?|reference\\s*(?:id|no|number)?|ref)\\s*[:#-]?\\s*([a-z0-9][a-z0-9._/-]{3,})"
    );
    private static final int MAX_DATE_RANGE_DAYS = 31;

    private final InboundEmailResponseRepository inboundRepository;
    private final InvoiceRepository invoiceRepository;
    private final CustomerEmailMappingRepository customerEmailMappingRepository;
    private final NotificationSettingsService notificationSettingsService;
    private final InvoiceEmailService invoiceEmailService;
    private final AiCustomerResponseClassifierService aiCustomerResponseClassifierService;

    public InboundEmailResponseService(
            InboundEmailResponseRepository inboundRepository,
            InvoiceRepository invoiceRepository,
            CustomerEmailMappingRepository customerEmailMappingRepository,
            NotificationSettingsService notificationSettingsService,
            InvoiceEmailService invoiceEmailService,
            AiCustomerResponseClassifierService aiCustomerResponseClassifierService
    ) {
        this.inboundRepository = inboundRepository;
        this.invoiceRepository = invoiceRepository;
        this.customerEmailMappingRepository = customerEmailMappingRepository;
        this.notificationSettingsService = notificationSettingsService;
        this.invoiceEmailService = invoiceEmailService;
        this.aiCustomerResponseClassifierService = aiCustomerResponseClassifierService;
    }

    public PageResponse<InboundEmailResponseDto> listResponses(
            int page,
            int size,
            String customer,
            String status,
            String responseType,
            String fromDate,
            String toDate
    ) {
        restoreIgnoredResponses();
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 50);
        DateWindow dateWindow = parseDateWindow(fromDate, toDate);
        Set<String> allowedEmails = allowedCustomerEmailSet();

        Specification<InboundEmailResponse> specification = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (allowedEmails.isEmpty()) {
                predicates.add(cb.disjunction());
            } else {
                predicates.add(cb.lower(root.get("fromEmail")).in(allowedEmails));
            }
            if (!isBlank(customer)) {
                String like = "%" + customer.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("fromEmail")), like),
                        cb.like(cb.lower(root.get("customerName")), like)
                ));
            }
            if (!isBlank(status)) {
                predicates.add(cb.equal(cb.upper(root.get("status")), status.trim().toUpperCase(Locale.ROOT)));
            }
            if (!isBlank(responseType)) {
                predicates.add(cb.equal(cb.upper(root.get("responseType")), responseType.trim().toUpperCase(Locale.ROOT)));
            }
            if (dateWindow.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("receivedAt"), dateWindow.from()));
            }
            if (dateWindow.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("receivedAt"), dateWindow.to()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        var result = inboundRepository.findAll(specification,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "receivedAt"))
        );
        return new PageResponse<>(
                result.getContent().stream().map(InboundEmailResponseDto::fromEntity).collect(Collectors.toList()),
                result.getTotalElements(),
                result.getTotalPages(),
                result.getNumber(),
                result.getSize()
        );
    }

    @Transactional
    public Map<String, Object> syncInbox(String fromDate, String toDate) {
        restoreIgnoredResponses();
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        if (isBlank(settings.smtpUsername()) || isBlank(settings.smtpPassword())) {
            throw new IllegalArgumentException("Email account and password are required to sync customer replies.");
        }

        DateWindow dateWindow = parseDateWindow(fromDate, toDate);
        Map<String, CustomerEmailMapping> allowedCustomersByEmail = allowedCustomerEmailMap();
        if (allowedCustomersByEmail.isEmpty()) {
            return Map.of(
                    "status", "COMPLETED",
                    "imported", 0,
                    "skippedNonCustomer", 0,
                    "message", "No customer email addresses are configured in Customer Directory."
            );
        }

        String imapHost = resolveImapHost(settings.smtpHost(), settings.smtpUsername());
        if (isBlank(imapHost)) {
            throw new IllegalArgumentException("Unable to detect IMAP host for this email provider.");
        }

        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", imapHost);
        props.put("mail.imaps.port", "993");
        props.put("mail.imaps.ssl.enable", "true");
        props.put("mail.imaps.auth", "true");
        props.put("mail.imaps.connectiontimeout", "15000");
        props.put("mail.imaps.timeout", "15000");
        props.put("mail.imaps.writetimeout", "15000");

        int imported = 0;
        int reclassified = 0;
        int paidInvoices = 0;
        int skippedNonCustomer = 0;
        int skippedOutOfRange = 0;
        try {
            Session session = Session.getInstance(props);
            Store store = session.getStore("imaps");
            store.connect(imapHost, settings.smtpUsername(), settings.smtpPassword());
            Folder inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_ONLY);

            Message[] messages = resolveMessagesToSync(inbox, dateWindow);
            if (messages.length == 0) {
                inbox.close(false);
                store.close();
                return Map.of(
                        "status", "COMPLETED",
                        "imported", 0,
                        "reclassified", 0,
                        "paidInvoices", 0,
                        "skippedNonCustomer", 0,
                        "skippedOutOfRange", 0
                );
            }
            for (Message message : messages) {
                SyncMessageResult result = upsertFromMessage(message, allowedCustomersByEmail, dateWindow);
                if (result == SyncMessageResult.IMPORTED) {
                    imported++;
                } else if (result == SyncMessageResult.RECLASSIFIED) {
                    reclassified++;
                } else if (result == SyncMessageResult.PAID_IMPORTED) {
                    imported++;
                    paidInvoices++;
                } else if (result == SyncMessageResult.PAID_RECLASSIFIED) {
                    reclassified++;
                    paidInvoices++;
                } else if (result == SyncMessageResult.SKIPPED_NON_CUSTOMER) {
                    skippedNonCustomer++;
                } else if (result == SyncMessageResult.SKIPPED_OUT_OF_RANGE) {
                    skippedOutOfRange++;
                }
            }

            inbox.close(false);
            store.close();
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to sync inbox: " + e.getMessage(), e);
        }

        return Map.of(
                "status", "COMPLETED",
                "imported", imported,
                "reclassified", reclassified,
                "paidInvoices", paidInvoices,
                "skippedNonCustomer", skippedNonCustomer,
                "skippedOutOfRange", skippedOutOfRange
        );
    }

    public InboundEmailResponseDto replyToResponse(Long responseId, String body) {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("Reply body is required.");
        }
        InboundEmailResponse response = inboundRepository.findById(responseId).orElseThrow(NoSuchElementException::new);
        String subject = response.getSubject();
        if (subject == null || subject.isBlank()) {
            subject = "Regarding your invoice";
        } else if (!subject.toLowerCase(Locale.ROOT).startsWith("re:")) {
            subject = "Re: " + subject;
        }
        invoiceEmailService.sendCustomReplyEmail(
                response.getFromEmail(),
                subject,
                body.trim(),
                response.getMessageId(),
                appendReference(response.getReferencesHeader(), response.getMessageId())
        );
        response.setStatus("REPLIED");
        response.setRepliedAt(LocalDateTime.now());
        response.setUpdatedAt(LocalDateTime.now());
        return InboundEmailResponseDto.fromEntity(inboundRepository.save(response));
    }

    private SyncMessageResult upsertFromMessage(
            Message message,
            Map<String, CustomerEmailMapping> allowedCustomersByEmail,
            DateWindow dateWindow
    ) throws Exception {
        String messageId = firstHeader(message, "Message-ID");
        String references = firstHeader(message, "References");
        String fromEmail = extractFromEmail(message);
        if (fromEmail == null) {
            return SyncMessageResult.SKIPPED_NON_CUSTOMER;
        }

        CustomerEmailMapping customer = allowedCustomersByEmail.get(fromEmail.toLowerCase(Locale.ROOT));
        if (customer == null) {
            return SyncMessageResult.SKIPPED_NON_CUSTOMER;
        }

        LocalDateTime receivedAt = resolveReceivedAt(message);
        if (!isInDateWindow(receivedAt, dateWindow)) {
            return SyncMessageResult.SKIPPED_OUT_OF_RANGE;
        }

        String subject = Optional.ofNullable(message.getSubject()).orElse("");
        String body = extractTextBody(message);
        String latestReply = extractLatestReply(body);
        String preview = abbreviate(latestReply, 1800);
        Long invoiceId = resolveInvoiceId(subject, body);
        Invoice invoice = (invoiceId == null) ? null : invoiceRepository.findById(invoiceId).orElse(null);
        String responseType = classifyResponseType(subject, latestReply, invoice, receivedAt);
        PaymentEvidence paymentEvidence = detectPaymentEvidence(subject, latestReply, extractAttachmentNames(message));
        boolean markedPaid = markInvoicePaidFromResponse(invoice, paymentEvidence, receivedAt);

        if (messageId != null) {
            Optional<InboundEmailResponse> existing = inboundRepository.findByMessageId(messageId);
            if (existing.isPresent()) {
                InboundEmailResponse entity = existing.get();
                entity.setSubject(abbreviate(subject, 500));
                entity.setReferencesHeader(abbreviate(references, 2000));
                entity.setBodyPreview(preview);
                entity.setResponseType(responseType);
                entity.setInvoiceId(invoiceId);
                entity.setCustomerUid(resolveResponseCustomerUid(invoice, customer));
                entity.setCustomerName(customer.getCustomerName());
                entity.setReceivedAt(receivedAt);
                entity.setUpdatedAt(LocalDateTime.now());
                inboundRepository.save(entity);
                return markedPaid ? SyncMessageResult.PAID_RECLASSIFIED : SyncMessageResult.RECLASSIFIED;
            }
        }

        InboundEmailResponse entity = new InboundEmailResponse();
        entity.setMessageId(messageId);
        entity.setReferencesHeader(abbreviate(references, 2000));
        entity.setFromEmail(fromEmail);
        entity.setSubject(abbreviate(subject, 500));
        entity.setBodyPreview(preview);
        entity.setResponseType(responseType);
        entity.setStatus("NEW");
        entity.setInvoiceId(invoiceId);
        entity.setCustomerUid(resolveResponseCustomerUid(invoice, customer));
        entity.setCustomerName(customer.getCustomerName());
        entity.setReceivedAt(receivedAt);
        entity.setUpdatedAt(LocalDateTime.now());
        inboundRepository.save(entity);
        return markedPaid ? SyncMessageResult.PAID_IMPORTED : SyncMessageResult.IMPORTED;
    }

    private String resolveResponseCustomerUid(Invoice invoice, CustomerEmailMapping customer) {
        if (invoice != null && !isBlank(invoice.getCustomerUid())) {
            return invoice.getCustomerUid();
        }
        return customer.getCustomerUid();
    }

    private void restoreIgnoredResponses() {
        List<InboundEmailResponse> ignoredResponses = Optional
                .ofNullable(inboundRepository.findByStatus("IGNORED"))
                .orElse(List.of());
        if (ignoredResponses.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (InboundEmailResponse response : ignoredResponses) {
            response.setStatus("NEW");
            response.setUpdatedAt(now);
        }
        inboundRepository.saveAll(ignoredResponses);
    }

    private boolean markInvoicePaidFromResponse(Invoice invoice, PaymentEvidence paymentEvidence, LocalDateTime receivedAt) {
        if (invoice == null || !paymentEvidence.detected() || invoice.getStatus() == Invoice.Status.PAID) {
            return false;
        }
        invoice.setStatus(Invoice.Status.PAID);
        invoice.setPaidAt(receivedAt == null ? LocalDateTime.now() : receivedAt);
        invoice.setPaymentReference(paymentEvidence.reference());
        invoice.setProcessingError(null);
        invoiceRepository.save(invoice);
        return true;
    }

    PaymentEvidence detectPaymentEvidence(String subject, String latestReply, List<String> attachmentNames) {
        String evidenceText = String.join("\n",
                Optional.ofNullable(subject).orElse(""),
                Optional.ofNullable(latestReply).orElse(""),
                String.join("\n", attachmentNames == null ? List.of() : attachmentNames)
        );
        String lower = evidenceText.toLowerCase(Locale.ROOT);
        Matcher matcher = PAYMENT_REFERENCE_PATTERN.matcher(evidenceText);
        String reference = matcher.find() ? cleanPaymentReference(matcher.group(1)) : null;
        boolean completedPaymentKeyword = lower.matches("(?s).*\\b(already\\s+paid|paid\\s+(today|yesterday|already)?|payment\\s+(done|made|sent|completed|processed)|remittance|receipt).*");
        boolean paymentAttachmentEvidence = (lower.contains("screenshot") && lower.contains("payment"))
                || (lower.contains("attached") && (lower.contains("receipt") || lower.contains("remittance")));
        boolean hasPaymentKeyword = completedPaymentKeyword
                || paymentAttachmentEvidence
                || lower.matches("(?s).*\\b(utr|transaction\\s*(id|no|number)?|txn\\s*(id|no|number)?|reference\\s*(id|no|number)?).*")
                || (lower.contains("screenshot") && lower.contains("payment"))
                || (lower.contains("attached") && (lower.contains("receipt") || lower.contains("remittance")));
        boolean futurePromise = !completedPaymentKeyword
                && !paymentAttachmentEvidence
                && reference == null
                && lower.matches("(?s).*\\b(will|shall|going to|schedule|scheduling|make)\\b.{0,40}\\b(pay|payment|transfer|settle|clear)\\b.*");
        if (!hasPaymentKeyword || futurePromise) {
            return new PaymentEvidence(false, null);
        }
        return new PaymentEvidence(true, abbreviate(reference, 255));
    }

    private String cleanPaymentReference(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.trim().replaceAll("[.,;:]+$", "");
        return cleaned.isBlank() ? null : cleaned;
    }

    private String appendReference(String references, String messageId) {
        if (isBlank(messageId)) {
            return references;
        }
        if (isBlank(references)) {
            return messageId;
        }
        if (references.contains(messageId)) {
            return references;
        }
        return references.trim() + " " + messageId.trim();
    }

    private LocalDateTime resolveReceivedAt(Message message) throws MessagingException {
        Date received = message.getReceivedDate();
        if (received == null) {
            received = message.getSentDate();
        }
        if (received == null) {
            return LocalDateTime.now();
        }
        return Instant.ofEpochMilli(received.getTime()).atZone(ZoneId.systemDefault()).toLocalDateTime();
    }

    private String classifyResponseType(String subject, String body, Invoice invoice, LocalDateTime receivedAt) {
        String latestReply = extractLatestReply(body);
        String deterministicType = classifyResponseTypeFallback(subject + "\n" + latestReply);
        if (!"OTHER".equals(deterministicType)) {
            return deterministicType;
        }
        try {
            return aiCustomerResponseClassifierService.classify(
                    subject,
                    latestReply,
                    invoice == null ? null : invoice.getDueDate(),
                    receivedAt == null ? null : receivedAt.toLocalDate()
            ).responseType();
        } catch (Exception e) {
            return classifyResponseTypeFallback(subject + "\n" + latestReply);
        }
    }

    private String classifyResponseTypeFallback(String text) {
        String lower = Optional.ofNullable(text).orElse("").toLowerCase(Locale.ROOT);
        if (lower.contains("dispute") || lower.contains("wrong amount") || lower.contains("incorrect")) {
            return "DISPUTE";
        }
        if (lower.matches("(?s).*\\b(will|shall|going to|schedule|scheduling|make)\\b.{0,40}\\b(pay|payment|transfer|settle|clear)\\b.*")
                || lower.matches("(?s).*\\b(pay|payment|transfer|settle|clear)\\b.{0,40}\\b(on|by|before|tomorrow|friday|monday|tuesday|wednesday|thursday|saturday|sunday|june|july|august|september|october|november|december|january|february|march|april|may)\\b.*")) {
            return "PROMISE_TO_PAY";
        }
        if (lower.contains("sorry") || lower.contains("delay") || lower.contains("next week") || lower.contains("cannot pay")) {
            return "EXCUSE";
        }
        if (lower.contains("?") || lower.contains("can you") || lower.contains("please clarify")) {
            return "QUERY";
        }
        if (lower.contains("paid") || lower.contains("payment done") || lower.contains("will pay")) {
            return "INFO";
        }
        return "OTHER";
    }

    private String extractLatestReply(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String[] separators = {
                "(?im)^On\\s.+\\swrote:\\s*$",
                "(?im)^On\\s.+,<.+>\\s*wrote:\\s*$",
                "(?im)^On\\s.+at\\s.+wrote:\\s*$",
                "(?m)^-{3,}\\s*$",
                "(?im)^From:\\s.+$",
                "(?im)^Sent:\\s.+$",
                "(?im)^To:\\s.+$"
        };
        int end = body.length();
        for (String separator : separators) {
            Matcher matcher = Pattern.compile(separator).matcher(body);
            if (matcher.find()) {
                end = Math.min(end, matcher.start());
            }
        }
        return body.substring(0, end).trim();
    }

    private Long resolveInvoiceId(String subject, String body) {
        Long fromSubject = matchInvoiceId(subject);
        if (fromSubject != null) {
            return fromSubject;
        }
        return matchInvoiceId(body);
    }

    private Long matchInvoiceId(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = INVOICE_ID_PATTERN.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Long.parseLong(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String extractFromEmail(Message message) throws MessagingException {
        Address[] addresses = message.getFrom();
        if (addresses == null || addresses.length == 0) {
            return null;
        }
        Address first = addresses[0];
        if (first instanceof InternetAddress internetAddress) {
            return internetAddress.getAddress();
        }
        return first.toString();
    }

    private String firstHeader(Message message, String name) throws MessagingException {
        String[] values = message.getHeader(name);
        if (values == null || values.length == 0) {
            return null;
        }
        return values[0];
    }

    private String extractTextBody(Part part) throws Exception {
        if (part.isMimeType("text/plain")) {
            return Optional.ofNullable(part.getContent()).map(Object::toString).orElse("");
        }
        if (part.isMimeType("text/html")) {
            String html = Optional.ofNullable(part.getContent()).map(Object::toString).orElse("");
            return html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        }
        Object content = part.getContent();
        if (content instanceof MimeMultipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bp = multipart.getBodyPart(i);
                String value = extractTextBody(bp);
                if (!isBlank(value)) {
                    return value;
                }
            }
        }
        return "";
    }

    private List<String> extractAttachmentNames(Part part) throws Exception {
        List<String> names = new ArrayList<>();
        collectAttachmentNames(part, names);
        return names;
    }

    private void collectAttachmentNames(Part part, List<String> names) throws Exception {
        String fileName = part.getFileName();
        if (!isBlank(fileName)) {
            names.add(fileName);
        }
        Object content = part.getContent();
        if (content instanceof MimeMultipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                collectAttachmentNames(multipart.getBodyPart(i), names);
            }
        }
    }

    private String resolveImapHost(String smtpHost, String emailId) {
        if (!isBlank(smtpHost) && smtpHost.toLowerCase(Locale.ROOT).startsWith("smtp.")) {
            return "imap." + smtpHost.substring("smtp.".length());
        }
        String domain = "";
        int at = emailId.indexOf('@');
        if (at > -1 && at + 1 < emailId.length()) {
            domain = emailId.substring(at + 1).toLowerCase(Locale.ROOT);
        }
        if (domain.endsWith("gmail.com")) {
            return "imap.gmail.com";
        }
        if (domain.endsWith("outlook.com") || domain.endsWith("hotmail.com") || domain.endsWith("live.com")) {
            return "outlook.office365.com";
        }
        if (domain.endsWith("yahoo.com")) {
            return "imap.mail.yahoo.com";
        }
        return null;
    }

    private String abbreviate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() <= max) {
            return trimmed;
        }
        return trimmed.substring(0, max);
    }

    private Map<String, CustomerEmailMapping> allowedCustomerEmailMap() {
        return customerEmailMappingRepository.findAll().stream()
                .filter(mapping -> !isBlank(mapping.getEmail()))
                .collect(Collectors.toMap(
                        mapping -> mapping.getEmail().trim().toLowerCase(Locale.ROOT),
                        mapping -> mapping,
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
    }

    private Set<String> allowedCustomerEmailSet() {
        return allowedCustomerEmailMap().keySet();
    }

    private Message[] resolveMessagesToSync(Folder inbox, DateWindow dateWindow) throws MessagingException {
        SearchTerm dateSearch = buildDateSearchTerm(dateWindow);
        if (dateSearch != null) {
            return inbox.search(dateSearch);
        }
        int total = inbox.getMessageCount();
        if (total == 0) {
            return new Message[0];
        }
        int start = Math.max(1, total - 199);
        return inbox.getMessages(start, total);
    }

    private SearchTerm buildDateSearchTerm(DateWindow dateWindow) {
        SearchTerm fromTerm = dateWindow.from() == null
                ? null
                : new ReceivedDateTerm(ComparisonTerm.GE, Date.from(dateWindow.from().atZone(ZoneId.systemDefault()).toInstant()));
        SearchTerm toTerm = dateWindow.to() == null
                ? null
                : new ReceivedDateTerm(ComparisonTerm.LE, Date.from(dateWindow.to().atZone(ZoneId.systemDefault()).toInstant()));
        if (fromTerm != null && toTerm != null) {
            return new AndTerm(fromTerm, toTerm);
        }
        return fromTerm != null ? fromTerm : toTerm;
    }

    private DateWindow parseDateWindow(String fromDate, String toDate) {
        LocalDate from = parseOptionalDate(fromDate);
        LocalDate to = parseOptionalDate(toDate);
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("From date must be before or equal to To date.");
        }
        if (from != null && to != null && ChronoUnit.DAYS.between(from, to) > MAX_DATE_RANGE_DAYS) {
            throw new IllegalArgumentException("Customer response date range cannot exceed 31 days.");
        }
        return new DateWindow(
                from == null ? null : from.atStartOfDay(),
                to == null ? null : to.atTime(LocalTime.MAX)
        );
    }

    private LocalDate parseOptionalDate(String value) {
        if (isBlank(value)) {
            return null;
        }
        return LocalDate.parse(value.trim());
    }

    private boolean isInDateWindow(LocalDateTime receivedAt, DateWindow dateWindow) {
        if (receivedAt == null) {
            return false;
        }
        return (dateWindow.from() == null || !receivedAt.isBefore(dateWindow.from()))
                && (dateWindow.to() == null || !receivedAt.isAfter(dateWindow.to()));
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record DateWindow(LocalDateTime from, LocalDateTime to) {
    }

    record PaymentEvidence(boolean detected, String reference) {
    }

    private enum SyncMessageResult {
        IMPORTED,
        PAID_IMPORTED,
        RECLASSIFIED,
        PAID_RECLASSIFIED,
        SKIPPED_DUPLICATE,
        SKIPPED_NON_CUSTOMER,
        SKIPPED_OUT_OF_RANGE
    }
}
