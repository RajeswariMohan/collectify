package com.invoicechaser.service;

import com.invoicechaser.api.MessagePreviewDto;
import com.invoicechaser.model.CustomerEmailMapping;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.repository.InvoiceRepository;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.File;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

@Service
public class InvoiceEmailService {
    private static final String TOKEN_INVOICE_ID = "__INVOICE_ID__";
    private static final String TOKEN_DUE_DATE = "__DUE_DATE__";
    private static final String TOKEN_SENDER_NAME = "__SENDER_NAME__";
    private static final String TOKEN_PAYMENT_LINK = "__PAYMENT_LINK__";

    private final NotificationSettingsService notificationSettingsService;
    private final InvoiceRepository repository;
    private final PaymentLinkService paymentLinkService;
    private final CustomerMappingService customerMappingService;

    public InvoiceEmailService(
            NotificationSettingsService notificationSettingsService,
            InvoiceRepository repository,
            PaymentLinkService paymentLinkService,
            CustomerMappingService customerMappingService
    ) {
        this.notificationSettingsService = notificationSettingsService;
        this.repository = repository;
        this.paymentLinkService = paymentLinkService;
        this.customerMappingService = customerMappingService;
    }

    public void sendInvoiceToCustomer(Long invoiceId, String toEmail) {
        Invoice invoice = repository.findById(invoiceId).orElseThrow();
        paymentLinkService.ensurePaymentLink(invoice);
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        String targetEmail = resolveTargetEmail(invoice, toEmail);
        if (targetEmail == null || targetEmail.isBlank()) {
            throw new IllegalArgumentException("Customer email is required.");
        }
        ComposedMessage composed = composeInvoiceBody(invoice, settings, false);
        sendMail(
                targetEmail,
                buildSubject(invoice, settings, "INVOICE"),
                composed.finalBody(),
                settings,
                invoice.getFilePath(),
                invoice.getOriginalFileName()
        );
        invoice.setCustomerEmail(targetEmail);
        applyResolvedCustomer(invoice, targetEmail);
        invoice.setLastReminderSentOn(LocalDate.now());
        repository.save(invoice);
    }

    public void sendTestEmail(String toEmail) {
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        sendMail(
                toEmail,
                "Collectify SMTP Test",
                "This is a test email from Collectify.\n\n"
                        + "If you received this email, SMTP credentials are configured correctly.",
                settings
        );
    }

    public void sendCustomEmail(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("Recipient email is required.");
        }
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        sendMail(toEmail.trim(), subject == null ? "" : subject.trim(), body == null ? "" : body, settings);
    }

    public void sendCustomReplyEmail(String toEmail, String subject, String body, String inReplyTo, String references) {
        if (toEmail == null || toEmail.isBlank()) {
            throw new IllegalArgumentException("Recipient email is required.");
        }
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        sendMail(
                toEmail.trim(),
                subject == null ? "" : subject.trim(),
                body == null ? "" : body,
                settings,
                null,
                null,
                new ThreadingHeaders(inReplyTo, references)
        );
    }

    public int sendDueReminders() {
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        LocalDate today = LocalDate.now();
        LocalDate reminderDate = LocalDate.now().plusDays(settings.reminderDaysBeforeDue());
        List<Invoice> dueInvoices = repository.findByStatusIn(Set.of(Invoice.Status.PROCESSED)).stream()
                .filter(invoice -> invoice.getDueDate() != null
                        && !invoice.getDueDate().isBefore(today)
                        && !invoice.getDueDate().isAfter(reminderDate))
                .toList();
        return sendReminderBatch(dueInvoices, settings, true);
    }

    public int sendOverdueRemindersNow() {
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        LocalDate today = LocalDate.now();
        List<Invoice> overdueInvoices = repository.findByStatusIn(Set.of(Invoice.Status.PROCESSED, Invoice.Status.OVERDUE)).stream()
                .filter(invoice -> invoice.getDueDate() != null && !invoice.getDueDate().isAfter(today))
                .toList();
        return sendReminderBatch(overdueInvoices, settings, false);
    }

    private int sendReminderBatch(
            List<Invoice> invoices,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            boolean respectInterval
    ) {
        int sent = 0;
        for (Invoice invoice : invoices) {
            String targetEmail = resolveTargetEmail(invoice, null);
            if (targetEmail == null || targetEmail.isBlank()) {
                continue;
            }
            if (invoice.getResponseReceivedAt() != null) {
                continue;
            }
            if (invoice.getDueDate() == null) {
                continue;
            }
            if (respectInterval && !isReminderDue(invoice, settings.reminderIntervalDays())) {
                continue;
            }
            paymentLinkService.ensurePaymentLink(invoice);
            ComposedMessage composed = composeReminderBody(invoice, settings, false);
            sendMail(
                    targetEmail,
                    buildSubject(invoice, settings, "REMINDER"),
                    composed.finalBody(),
                    settings,
                    invoice.getFilePath(),
                    invoice.getOriginalFileName()
            );
            invoice.setCustomerEmail(targetEmail);
            applyResolvedCustomer(invoice, targetEmail);
            invoice.setLastReminderSentOn(LocalDate.now());
            repository.save(invoice);
            sent++;
        }
        return sent;
    }

    private String resolveTargetEmail(Invoice invoice, String toEmail) {
        if (toEmail != null && !toEmail.isBlank()) {
            return toEmail;
        }
        if (invoice.getCustomerEmail() != null && !invoice.getCustomerEmail().isBlank()) {
            return invoice.getCustomerEmail();
        }
        return resolveCustomerForInvoice(invoice).map(CustomerEmailMapping::getEmail).orElse(null);
    }

    private Optional<CustomerEmailMapping> resolveCustomerForInvoice(Invoice invoice) {
        if (invoice.getCustomerUid() != null && !invoice.getCustomerUid().isBlank()) {
            Optional<CustomerEmailMapping> byUid = customerMappingService.resolveCustomerByUid(invoice.getCustomerUid());
            if (byUid.isPresent()) {
                return byUid;
            }
        }
        return customerMappingService.resolveUniqueCustomerByName(invoice.getCustomerName());
    }

    private void applyResolvedCustomer(Invoice invoice, String email) {
        customerMappingService.resolveCustomerByEmail(email)
                .ifPresent(customer -> {
                    invoice.setCustomerUid(customer.getCustomerUid());
                    invoice.setCustomerName(customer.getCustomerName());
                    invoice.setCustomerEmail(customer.getEmail());
                });
    }

    private void sendMail(
            String to,
            String subject,
            String body,
            NotificationSettingsService.EffectiveNotificationSettings settings
    ) {
        sendMail(to, subject, body, settings, null, null);
    }

    private void sendMail(
            String to,
            String subject,
            String body,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            String attachmentPath,
            String attachmentName
    ) {
        sendMail(to, subject, body, settings, attachmentPath, attachmentName, null);
    }

    private void sendMail(
            String to,
            String subject,
            String body,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            String attachmentPath,
            String attachmentName,
            ThreadingHeaders threadingHeaders
    ) {
        JavaMailSenderImpl mailSender = buildMailSender(settings);
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            boolean withAttachment = attachmentPath != null && !attachmentPath.isBlank();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, withAttachment);
            helper.setFrom(resolveFromAddress(settings));
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            applyThreadingHeaders(mimeMessage, threadingHeaders);
            if (withAttachment) {
                File file = new File(attachmentPath);
                if (file.exists() && file.isFile()) {
                    helper.addAttachment(
                            (attachmentName == null || attachmentName.isBlank()) ? file.getName() : attachmentName,
                            file
                    );
                }
            }
            mailSender.send(mimeMessage);
        } catch (Exception e) {
            String hint = "Email delivery failed. Verify the email account and password in Settings.";
            throw new MailSendException(hint + " Cause: " + e.getMessage(), e);
        }
    }

    private void applyThreadingHeaders(MimeMessage mimeMessage, ThreadingHeaders threadingHeaders) throws Exception {
        if (threadingHeaders == null) {
            return;
        }
        String inReplyTo = normalizeHeaderValue(threadingHeaders.inReplyTo());
        String references = normalizeHeaderValue(threadingHeaders.references());
        if (!isBlank(inReplyTo)) {
            mimeMessage.setHeader("In-Reply-To", inReplyTo);
        }
        if (!isBlank(references)) {
            mimeMessage.setHeader("References", references);
        }
    }

    private String normalizeHeaderValue(String value) {
        if (value == null) {
            return null;
        }
        return value.replace("\r", " ").replace("\n", " ").trim();
    }

    private JavaMailSenderImpl buildMailSender(NotificationSettingsService.EffectiveNotificationSettings settings) {
        if (isBlank(settings.smtpHost()) || settings.smtpPort() == null) {
            throw new IllegalArgumentException("SMTP host/port is required for SMTP delivery mode.");
        }
        String smtpLogin = resolveSmtpLogin(settings);
        if (isBlank(smtpLogin) || isBlank(settings.smtpPassword())) {
            throw new IllegalArgumentException("SMTP username/password is required for email delivery.");
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(settings.smtpHost());
        sender.setPort(settings.smtpPort());
        sender.setUsername(smtpLogin);
        sender.setPassword(settings.smtpPassword());

        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", true);
        props.put("mail.smtp.starttls.enable", true);
        return sender;
    }

    private boolean isReminderDue(Invoice invoice, int intervalDays) {
        if (intervalDays == 0) {
            return invoice.getLastReminderSentOn() == null;
        }
        if (invoice.getLastReminderSentOn() == null) {
            return true;
        }
        long daysSinceLast = ChronoUnit.DAYS.between(invoice.getLastReminderSentOn(), LocalDate.now());
        return daysSinceLast >= Math.max(1, intervalDays);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String safe(Object value) {
        return value == null ? "N/A" : value.toString();
    }

    public MessagePreviewDto previewMessage(Long invoiceId, String requestedType) {
        Invoice invoice = repository.findById(invoiceId).orElseThrow();
        paymentLinkService.ensurePaymentLink(invoice);
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        String type = normalizePreviewType(requestedType);

        if ("INVOICE".equals(type)) {
            ComposedMessage composed = composeInvoiceBody(invoice, settings, false);
            return new MessagePreviewDto(
                    invoice.getId(),
                    "INVOICE",
                    buildSubject(invoice, settings, "INVOICE"),
                    composed.templateWithPlaceholders(),
                    composed.baseBody(),
                    composed.finalBody(),
                    settings.emailTone(),
                    composed.note()
            );
        }

        ComposedMessage composed = composeReminderBody(invoice, settings, false);
        return new MessagePreviewDto(
                invoice.getId(),
                "REMINDER",
                buildSubject(invoice, settings, "REMINDER"),
                composed.templateWithPlaceholders(),
                composed.baseBody(),
                composed.finalBody(),
                settings.emailTone(),
                composed.note()
        );
    }

    private String buildInvoiceTemplate(String tone) {
        return switch (normalizeEmailTone(tone)) {
            case "FRIENDLY" -> "Dear Customer,\n\n"
                    + "I hope you are doing well.\n\n"
                    + "Please find attached invoice " + TOKEN_INVOICE_ID + ", which is due on " + TOKEN_DUE_DATE + ". "
                    + "When you have a moment, please review the attached document for the full details.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "If you have any questions, just let us know and we will be happy to help.\n\n"
                    + "Warm regards,\n" + TOKEN_SENDER_NAME;
            case "FIRM" -> "Dear Customer,\n\n"
                    + "Please review the attached invoice for Invoice ID: " + TOKEN_INVOICE_ID + ". "
                    + "Payment is required by " + TOKEN_DUE_DATE + ".\n\n"
                    + "The attached invoice contains the complete details. Please arrange payment by the due date to avoid further follow-up.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "Regards,\n" + TOKEN_SENDER_NAME;
            default -> "Dear Customer,\n\n"
                    + "I hope this email finds you well.\n\n"
                    + "Please find the attached invoice for Invoice ID: " + TOKEN_INVOICE_ID + ", which is due on " + TOKEN_DUE_DATE + ". "
                    + "We would appreciate it if you could review the document for complete details regarding the services rendered.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "If you have any questions or require further clarification regarding this invoice, please do not hesitate to reach out.\n\n"
                    + "Best regards,\n" + TOKEN_SENDER_NAME;
        };
    }

    private String buildReminderTemplate(String tone) {
        return switch (normalizeEmailTone(tone)) {
            case "FRIENDLY" -> "Dear Customer,\n\n"
                    + "I hope you are doing well.\n\n"
                    + "This is a friendly reminder that invoice " + TOKEN_INVOICE_ID + " is due on " + TOKEN_DUE_DATE + ". "
                    + "Please review the attached invoice when convenient.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "If payment has already been arranged, thank you and please disregard this reminder.\n\n"
                    + "Warm regards,\n" + TOKEN_SENDER_NAME;
            case "FIRM" -> "Dear Customer,\n\n"
                    + "This is a reminder that invoice " + TOKEN_INVOICE_ID + " is due on " + TOKEN_DUE_DATE + ". "
                    + "Please review the attached invoice and arrange payment without delay.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "If payment has already been completed, please share the payment reference.\n\n"
                    + "Regards,\n" + TOKEN_SENDER_NAME;
            default -> "Dear Customer,\n\n"
                    + "I hope this email finds you well.\n\n"
                    + "This is a reminder that invoice " + TOKEN_INVOICE_ID + " is due on " + TOKEN_DUE_DATE + ". "
                    + "Please refer to the attached invoice for complete details.\n\n"
                    + TOKEN_PAYMENT_LINK
                    + "If you have already made the payment, please share the payment reference for our records.\n\n"
                    + "Best regards,\n" + TOKEN_SENDER_NAME;
        };
    }

    private Map<String, String> templateTokensFor(Invoice invoice) {
        Map<String, String> tokens = new LinkedHashMap<>();
        tokens.put(TOKEN_INVOICE_ID, String.valueOf(invoice.getId()));
        tokens.put(TOKEN_DUE_DATE, safe(invoice.getDueDate()));
        tokens.put(TOKEN_PAYMENT_LINK, buildPaymentLinkSection(invoice.getPaymentLink()));
        tokens.put(TOKEN_SENDER_NAME, resolveSenderDisplayName());
        return tokens;
    }

    private String resolveSenderDisplayName() {
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        String senderName = trimToNull(settings.fromEmail());
        String senderEmailId = trimToNull(settings.smtpUsername());
        // Backward compatibility for swapped inputs:
        // if sender name looks like an email but sender login is plain text, use the login field as display name.
        if (looksLikeEmail(senderName) && !looksLikeEmail(senderEmailId) && !isBlank(senderEmailId)) {
            return senderEmailId;
        }
        if (!isBlank(settings.fromEmail())) {
            return settings.fromEmail().trim();
        }
        if (!isBlank(settings.smtpUsername())) {
            String email = settings.smtpUsername().trim();
            int at = email.indexOf('@');
            if (at > 0) {
                return email.substring(0, at);
            }
            return email;
        }
        return "Invoice Team";
    }

    private String resolveFromAddress(NotificationSettingsService.EffectiveNotificationSettings settings) {
        String smtpLogin = resolveSmtpLogin(settings);
        if (!isBlank(smtpLogin)) {
            return smtpLogin;
        }
        throw new IllegalArgumentException("Sender email account must be a valid email address.");
    }

    private String resolveSmtpLogin(NotificationSettingsService.EffectiveNotificationSettings settings) {
        if (!isBlank(settings.smtpUsername()) && looksLikeEmail(settings.smtpUsername())) {
            return settings.smtpUsername().trim();
        }
        if (!isBlank(settings.fromEmail()) && looksLikeEmail(settings.fromEmail())) {
            return settings.fromEmail().trim();
        }
        return null;
    }

    private boolean looksLikeEmail(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        return trimmed.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String buildPaymentLinkSection(String paymentLink) {
        if (isBlank(paymentLink)) {
            return "";
        }
        return "Pay now: " + paymentLink + "\n\n";
    }

    private String applyTemplateTokens(String template, Map<String, String> tokenValues) {
        String result = template;
        for (Map.Entry<String, String> entry : tokenValues.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }
        return result;
    }

    private ComposedMessage composeInvoiceBody(
            Invoice invoice,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            boolean requireAiSuccess
    ) {
        String baseTemplate = buildInvoiceTemplate(settings.emailTone());
        Map<String, String> tokenValues = templateTokensFor(invoice);
        String baseBody = applyTemplateTokens(baseTemplate, tokenValues);
        return new ComposedMessage(baseTemplate, baseBody, baseBody, buildToneNote(settings.emailTone()));
    }

    private ComposedMessage composeReminderBody(
            Invoice invoice,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            boolean requireAiSuccess
    ) {
        String baseTemplate = buildReminderTemplate(settings.emailTone());
        Map<String, String> tokenValues = templateTokensFor(invoice);
        String baseBody = applyTemplateTokens(baseTemplate, tokenValues);
        return new ComposedMessage(baseTemplate, baseBody, baseBody, buildToneNote(settings.emailTone()));
    }

    private String buildSubject(
            Invoice invoice,
            NotificationSettingsService.EffectiveNotificationSettings settings,
            String messageType
    ) {
        String dueDate = safe(invoice.getDueDate());
        String invoiceRef = String.valueOf(invoice.getId());
        boolean reminder = "REMINDER".equalsIgnoreCase(messageType);
        return switch (normalizeEmailTone(settings.emailTone())) {
            case "FRIENDLY" -> reminder
                    ? "Friendly Reminder: Invoice " + invoiceRef + " Due " + dueDate
                    : "Invoice " + invoiceRef + " - Due " + dueDate;
            case "FIRM" -> reminder
                    ? "Payment Reminder: Invoice " + invoiceRef + " Due " + dueDate
                    : "Invoice " + invoiceRef + " - Payment Required by " + dueDate;
            default -> reminder
                    ? "Payment Reminder: Invoice " + invoiceRef + " Due " + dueDate
                    : "Invoice " + invoiceRef + " - Action Required by " + dueDate;
        };
    }

    private String buildToneNote(String tone) {
        return "Template generated using " + normalizeEmailTone(tone).toLowerCase() + " tone.";
    }

    private String normalizeEmailTone(String tone) {
        if (tone == null || tone.isBlank()) {
            return "PROFESSIONAL";
        }
        String normalized = tone.trim().toUpperCase();
        if (!NotificationSettingsService.EMAIL_TONES.contains(normalized)) {
            return "PROFESSIONAL";
        }
        return normalized;
    }

    private String normalizePreviewType(String requestedType) {
        if (requestedType == null || requestedType.isBlank()) {
            return "INVOICE";
        }
        String type = requestedType.trim().toUpperCase();
        if (!"INVOICE".equals(type) && !"REMINDER".equals(type)) {
            throw new IllegalArgumentException("Unsupported preview type. Allowed: INVOICE, REMINDER.");
        }
        return type;
    }

    private record ComposedMessage(
            String templateWithPlaceholders,
            String baseBody,
            String finalBody,
            String note
    ) {
    }

    private record ThreadingHeaders(String inReplyTo, String references) {
    }
}
