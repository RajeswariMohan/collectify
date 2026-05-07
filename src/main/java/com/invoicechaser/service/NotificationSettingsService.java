package com.invoicechaser.service;

import com.invoicechaser.api.NotificationSettingsDto;
import com.invoicechaser.api.UpdateNotificationSettingsRequest;
import com.invoicechaser.config.AppSecurityProperties;
import com.invoicechaser.config.MailProperties;
import com.invoicechaser.config.NotificationProperties;
import com.invoicechaser.model.NotificationSettings;
import com.invoicechaser.repository.NotificationSettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Collectors;
import java.util.Set;

@Service
public class NotificationSettingsService {
    public static final int MAX_EXTRACTION_HINTS_STORED = 4000;
    public static final int MAX_EXTRACTION_HINTS_FOR_PROMPT = 2500;
    public static final int MAX_EXTRACTION_LABEL_FIELD = 500;
    public static final String DEFAULT_REMINDER_SEND_TIME = "09:00";
    private static final String DEFAULT_LABEL_DUE_DATE = "Due Date, Payment Due, Due On, Net Due Date";
    private static final String DEFAULT_LABEL_INVOICE = "Invoice #, Invoice Number, Bill Number, Document Number, Invoice No";
    private static final String DEFAULT_LABEL_AMOUNT = "Amount Due, Total Amount, Grand Total, Balance Due, Net Amount";
    public static final Set<String> EMAIL_TONES = Set.of("PROFESSIONAL", "FRIENDLY", "FIRM");

    private static final Set<String> DELIVERY_MODES = Set.of("AUTO", "SMTP", "LOG_ONLY");
    private static final String ENCRYPTION_ALG = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH = 128;
    private static final int IV_LENGTH = 12;
    private static final String PLAINTEXT_FALLBACK_PREFIX = "plain:";

    private final NotificationSettingsRepository repository;
    private final NotificationProperties notificationProperties;
    private final MailProperties mailProperties;
    private final AppSecurityProperties securityProperties;
    private final SecureRandom secureRandom = new SecureRandom();

    public NotificationSettingsService(
            NotificationSettingsRepository repository,
            NotificationProperties notificationProperties,
            MailProperties mailProperties,
            AppSecurityProperties securityProperties
    ) {
        this.repository = repository;
        this.notificationProperties = notificationProperties;
        this.mailProperties = mailProperties;
        this.securityProperties = securityProperties;
    }

    @Transactional(readOnly = true)
    public NotificationSettingsDto getSettings() {
        NotificationSettings settings = getOrCreateSettings();
        EffectiveNotificationSettings effective = toEffectiveSettings(settings);
        String extractionHints = settings.getExtractionHints() == null ? "" : settings.getExtractionHints();
        String labelDue = defaultIfBlank(settings.getExtractionLabelDueDate(), DEFAULT_LABEL_DUE_DATE);
        String labelInvoice = defaultIfBlank(settings.getExtractionLabelInvoiceNumber(), DEFAULT_LABEL_INVOICE);
        String labelAmount = defaultIfBlank(settings.getExtractionLabelAmount(), DEFAULT_LABEL_AMOUNT);
        return new NotificationSettingsDto(
                effective.fromEmail(),
                effective.emailDeliveryMode(),
                effective.reminderDaysBeforeDue(),
                effective.reminderIntervalDays(),
                effective.schedulerEnabled(),
                effective.includeOverdueInvoices(),
                effective.reminderSendTime(),
                effective.reminderTimeZone(),
                effective.paymentBaseUrl(),
                effective.smtpHost(),
                effective.smtpPort(),
                effective.smtpUsername(),
                StringUtils.hasText(effective.smtpPassword()),
                extractionHints,
                labelDue,
                labelInvoice,
                labelAmount,
                effective.emailTone()
        );
    }

    @Transactional
    public NotificationSettingsDto updateSettings(UpdateNotificationSettingsRequest request) {
        NotificationSettings settings = getOrCreateSettings();

        if (request.fromEmail() != null) {
            String fromEmail = trimToNull(request.fromEmail());
            settings.setFromEmail(fromEmail);
        }

        if (request.emailDeliveryMode() != null) {
            String mode = request.emailDeliveryMode().trim().toUpperCase();
            if (!DELIVERY_MODES.contains(mode)) {
                throw new IllegalArgumentException("Unsupported emailDeliveryMode. Allowed: AUTO, SMTP, LOG_ONLY.");
            }
            settings.setEmailDeliveryMode(mode);
        }

        if (request.reminderDaysBeforeDue() != null) {
            int days = request.reminderDaysBeforeDue();
            if (days < 0 || days > 90) {
                throw new IllegalArgumentException("reminderDaysBeforeDue must be between 0 and 90.");
            }
            settings.setReminderDaysBeforeDue(days);
        }

        if (request.reminderIntervalDays() != null) {
            int interval = request.reminderIntervalDays();
            if (interval < 0 || interval > 30) {
                throw new IllegalArgumentException("reminderIntervalDays must be between 0 and 30.");
            }
            settings.setReminderIntervalDays(interval);
        }

        settings.setSchedulerEnabled(true);
        settings.setIncludeOverdueInvoices(false);
        if (request.reminderSendTime() != null) {
            settings.setReminderSendTime(normalizeReminderSendTime(request.reminderSendTime()));
        }
        if (request.reminderTimeZone() != null) {
            settings.setReminderTimeZone(normalizeReminderTimeZone(request.reminderTimeZone()));
        }
        if (request.paymentBaseUrl() != null) {
            String paymentBaseUrl = trimToNull(request.paymentBaseUrl());
            if (paymentBaseUrl != null && !paymentBaseUrl.matches("^https?://.+")) {
                throw new IllegalArgumentException("paymentBaseUrl must start with http:// or https://");
            }
            settings.setPaymentBaseUrl(paymentBaseUrl);
        }

        if (request.smtpHost() != null) {
            settings.setSmtpHost(trimToNull(request.smtpHost()));
        }
        if (request.smtpPort() != null) {
            int port = request.smtpPort();
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("smtpPort must be between 1 and 65535.");
            }
            settings.setSmtpPort(port);
        }
        if (request.smtpUsername() != null) {
            settings.setSmtpUsername(trimToNull(request.smtpUsername()));
        }
        if (Boolean.TRUE.equals(request.clearSmtpPassword())) {
            settings.setSmtpPasswordEncrypted(null);
        }
        if (request.smtpPassword() != null && !request.smtpPassword().isBlank()) {
            settings.setSmtpPasswordEncrypted(encrypt(request.smtpPassword()));
        }

        if (request.extractionLabelDueDate() != null) {
            settings.setExtractionLabelDueDate(normalizeShortLabelField(request.extractionLabelDueDate()));
        }
        if (request.extractionLabelInvoiceNumber() != null) {
            settings.setExtractionLabelInvoiceNumber(normalizeShortLabelField(request.extractionLabelInvoiceNumber()));
        }
        if (request.extractionLabelAmount() != null) {
            settings.setExtractionLabelAmount(normalizeShortLabelField(request.extractionLabelAmount()));
        }

        if (request.extractionHints() != null) {
            String normalized = normalizeExtractionHintsForStorage(request.extractionHints());
            if (normalized != null && normalized.length() > MAX_EXTRACTION_HINTS_STORED) {
                throw new IllegalArgumentException(
                        "extractionHints must be at most " + MAX_EXTRACTION_HINTS_STORED + " characters."
                );
            }
            settings.setExtractionHints(normalized);
        }
        if (request.emailTone() != null) {
            String tone = request.emailTone().trim().toUpperCase();
            if (!EMAIL_TONES.contains(tone)) {
                throw new IllegalArgumentException("Unsupported emailTone. Allowed: PROFESSIONAL, FRIENDLY, FIRM.");
            }
            settings.setAiMessageTone(tone);
        }

        settings.setUpdatedAt(LocalDateTime.now());
        repository.save(settings);
        return getSettings();
    }

    @Transactional(readOnly = true)
    public EffectiveNotificationSettings getEffectiveSettings() {
        return toEffectiveSettings(getOrCreateSettings());
    }

    /**
     * Structured document labels plus optional free-text hints for invoice field extraction.
     */
    @Transactional(readOnly = true)
    public String getExtractionHintsForPrompt() {
        NotificationSettings settings = getOrCreateSettings();
        String structured = buildStructuredLabelGuidance(settings);
        String free = settings.getExtractionHints();
        if (StringUtils.hasText(free)) {
            free = free.trim();
        } else {
            free = "";
        }
        StringBuilder combined = new StringBuilder();
        if (StringUtils.hasText(structured)) {
            combined.append(structured);
        }
        if (!free.isEmpty()) {
            if (combined.length() > 0) {
                combined.append("\n\n");
            }
            combined.append("Additional guidance:\n").append(free);
        }
        String result = combined.toString().trim();
        if (result.isEmpty()) {
            return "";
        }
        if (result.length() <= MAX_EXTRACTION_HINTS_FOR_PROMPT) {
            return result;
        }
        return result.substring(0, MAX_EXTRACTION_HINTS_FOR_PROMPT);
    }

    private static String buildStructuredLabelGuidance(NotificationSettings settings) {
        String due = trimToDisplay(defaultIfBlank(settings.getExtractionLabelDueDate(), DEFAULT_LABEL_DUE_DATE));
        String invoice = trimToDisplay(defaultIfBlank(settings.getExtractionLabelInvoiceNumber(), DEFAULT_LABEL_INVOICE));
        String amount = trimToDisplay(defaultIfBlank(settings.getExtractionLabelAmount(), DEFAULT_LABEL_AMOUNT));
        if (!StringUtils.hasText(due) && !StringUtils.hasText(invoice) && !StringUtils.hasText(amount)) {
            return "";
        }
        StringBuilder sb = new StringBuilder(512);
        sb.append("Document label hints (your invoices use these phrases or column titles; map to the JSON keys above):\n");
        appendStructuredLabelHint(sb, "dueDate (yyyy-MM-dd)", "find the payment due date using labels such as", due);
        appendStructuredLabelHint(sb, "invoiceNumber", "find the invoice reference using labels such as", invoice);
        appendStructuredLabelHint(sb, "amount", "find the final payable amount using labels such as", amount);
        return sb.toString();
    }

    private static void appendStructuredLabelHint(StringBuilder sb, String key, String prefix, String rawLabelText) {
        if (!StringUtils.hasText(rawLabelText)) {
            return;
        }
        String aliases = Arrays.stream(rawLabelText.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.joining(" | "));
        if (!StringUtils.hasText(aliases)) {
            return;
        }
        sb.append("- ").append(key).append(": ").append(prefix).append(": ").append(aliases).append('\n');
    }

    private static String trimToDisplay(String value) {
        if (value == null) {
            return "";
        }
        return value.trim();
    }

    private static String defaultIfBlank(String value, String fallback) {
        if (!StringUtils.hasText(value)) {
            return fallback;
        }
        return value.trim();
    }

    private static String normalizeShortLabelField(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(Math.min(t.length(), MAX_EXTRACTION_LABEL_FIELD));
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r' || cp == '\n') {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != ' ') {
                    sb.append(' ');
                }
            } else if (cp == '\t' || (!Character.isISOControl(cp) && cp != 0x7F)) {
                sb.appendCodePoint(cp);
            }
        }
        String collapsed = sb.toString().trim().replaceAll(" +", " ");
        if (collapsed.isEmpty()) {
            return null;
        }
        return collapsed.length() <= MAX_EXTRACTION_LABEL_FIELD
                ? collapsed
                : collapsed.substring(0, MAX_EXTRACTION_LABEL_FIELD);
    }

    private static String normalizeExtractionHintsForStorage(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r') {
                sb.append('\n');
            } else if (cp == '\n' || cp == '\t') {
                sb.appendCodePoint(cp);
            } else if (!Character.isISOControl(cp) && cp != 0x7F) {
                sb.appendCodePoint(cp);
            }
        }
        String normalized = sb.toString().replace("\n\n\n", "\n\n");
        return normalized.isBlank() ? null : normalized;
    }

    private EffectiveNotificationSettings toEffectiveSettings(NotificationSettings settings) {
        String fromEmail = firstNonBlank(settings.getFromEmail(), notificationProperties.getFromEmail());
        String mode = firstNonBlank(settings.getEmailDeliveryMode(), notificationProperties.getEmailDeliveryMode());
        int reminderDaysBeforeDue = firstNonNull(settings.getReminderDaysBeforeDue(), notificationProperties.getReminderDaysBeforeDue());
        int reminderIntervalDays = firstNonNull(settings.getReminderIntervalDays(), 1);
        boolean schedulerEnabled = true;
        boolean includeOverdueInvoices = false;
        String reminderSendTime = normalizeReminderSendTime(
                firstNonBlank(settings.getReminderSendTime(), notificationProperties.getReminderSendTime())
        );
        String reminderTimeZone = normalizeReminderTimeZone(
                firstNonBlank(settings.getReminderTimeZone(), notificationProperties.getReminderTimeZone())
        );
        String paymentBaseUrl = firstNonBlank(settings.getPaymentBaseUrl(), notificationProperties.getPaymentBaseUrl());
        String smtpHost = firstNonBlank(settings.getSmtpHost(), mailProperties.getHost());
        Integer smtpPort = firstNonNull(settings.getSmtpPort(), mailProperties.getPort());
        String smtpUsername = firstNonBlank(settings.getSmtpUsername(), mailProperties.getUsername());
        String smtpPassword = StringUtils.hasText(settings.getSmtpPasswordEncrypted())
                ? decrypt(settings.getSmtpPasswordEncrypted())
                : mailProperties.getPassword();
        String emailTone = firstNonBlank(settings.getAiMessageTone(), "PROFESSIONAL");
        if (emailTone == null || !EMAIL_TONES.contains(emailTone.toUpperCase())) {
            emailTone = "PROFESSIONAL";
        }
        return new EffectiveNotificationSettings(
                fromEmail,
                mode == null ? "AUTO" : mode.toUpperCase(),
                reminderDaysBeforeDue,
                reminderIntervalDays,
                schedulerEnabled,
                includeOverdueInvoices,
                reminderSendTime,
                reminderTimeZone,
                paymentBaseUrl,
                smtpHost,
                smtpPort,
                smtpUsername,
                smtpPassword,
                emailTone.toUpperCase()
        );
    }

    private NotificationSettings getOrCreateSettings() {
        return repository.findById(1L).orElseGet(() -> {
            NotificationSettings created = new NotificationSettings();
            created.setId(1L);
            created.setUpdatedAt(LocalDateTime.now());
            return repository.save(created);
        });
    }

    private String encrypt(String plaintext) {
        SecretKeySpec key = resolveEncryptionKey();
        if (key == null) {
            // Local fallback when encryption key is absent.
            // Stores base64-encoded value so Save works in desktop setups without env configuration.
            return PLAINTEXT_FALLBACK_PREFIX + Base64.getEncoder().encodeToString(plaintext.getBytes(StandardCharsets.UTF_8));
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ENCRYPTION_ALG);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(iv) + ":" + Base64.getEncoder().encodeToString(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt SMTP password for storage.", e);
        }
    }

    private String decrypt(String ciphertext) {
        if (ciphertext != null && ciphertext.startsWith(PLAINTEXT_FALLBACK_PREFIX)) {
            String encoded = ciphertext.substring(PLAINTEXT_FALLBACK_PREFIX.length());
            try {
                return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Stored email password format is invalid.", e);
            }
        }
        SecretKeySpec key = resolveEncryptionKey();
        if (key == null) {
            throw new IllegalStateException(
                    "Secure settings encryption key is missing. Cannot decrypt existing encrypted email password. "
                            + "Enter a new email password and Save once."
            );
        }
        try {
            String[] parts = ciphertext.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Encrypted payload format is invalid.");
            }
            byte[] iv = Base64.getDecoder().decode(parts[0]);
            byte[] encrypted = Base64.getDecoder().decode(parts[1]);
            Cipher cipher = Cipher.getInstance(ENCRYPTION_ALG);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt stored SMTP password.", e);
        }
    }

    private SecretKeySpec resolveEncryptionKey() {
        String encoded = firstNonBlank(securityProperties.getSettingsEncryptionKey(), System.getenv("INVOICE_SETTINGS_ENCRYPTION_KEY"));
        if (!StringUtils.hasText(encoded)) {
            return null;
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(encoded.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("INVOICE_SETTINGS_ENCRYPTION_KEY must be valid base64.", e);
        }
        if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
            throw new IllegalStateException("INVOICE_SETTINGS_ENCRYPTION_KEY must decode to 16, 24, or 32 bytes.");
        }
        return new SecretKeySpec(keyBytes, "AES");
    }

    private String firstNonBlank(String first, String fallback) {
        return StringUtils.hasText(first) ? first.trim() : trimToNull(fallback);
    }

    private <T> T firstNonNull(T first, T fallback) {
        return first != null ? first : fallback;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String normalizeReminderSendTime(String raw) {
        String candidate = trimToNull(raw);
        if (candidate == null) {
            return DEFAULT_REMINDER_SEND_TIME;
        }
        try {
            return LocalTime.parse(candidate).withSecond(0).withNano(0).toString();
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("reminderSendTime must be a valid 24h time in HH:mm format.");
        }
    }

    private String normalizeReminderTimeZone(String raw) {
        String candidate = trimToNull(raw);
        if (candidate == null) {
            return ZoneId.systemDefault().getId();
        }
        try {
            return ZoneId.of(candidate).getId();
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("reminderTimeZone must be a valid IANA timezone (e.g. Asia/Kolkata).");
        }
    }

    public record EffectiveNotificationSettings(
            String fromEmail,
            String emailDeliveryMode,
            int reminderDaysBeforeDue,
            int reminderIntervalDays,
            boolean schedulerEnabled,
            boolean includeOverdueInvoices,
            String reminderSendTime,
            String reminderTimeZone,
            String paymentBaseUrl,
            String smtpHost,
            Integer smtpPort,
            String smtpUsername,
            String smtpPassword,
            String emailTone
    ) {
    }
}
