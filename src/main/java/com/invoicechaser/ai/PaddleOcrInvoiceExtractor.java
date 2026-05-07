package com.invoicechaser.ai;

import io.github.hzkitty.RapidOCR;
import io.github.hzkitty.entity.OcrConfig;
import io.github.hzkitty.entity.OcrResult;
import io.github.hzkitty.entity.RecResult;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class PaddleOcrInvoiceExtractor {
    private static final Logger log = LoggerFactory.getLogger(PaddleOcrInvoiceExtractor.class);
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "tif", "tiff");
    private static final float PDF_RENDER_DPI = 300f;
    private static final int MAX_PDF_OCR_PAGES = 3;
    private static final double MIN_REVIEW_CONFIDENCE = 0.85d;
    private static final int MIN_EMBEDDED_TEXT_CHARS = 40;
    private static final String MODEL_ROOT = "models/paddleocr/";
    private static final List<DateTimeFormatter> DATE_FORMATTERS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d/M/uuuu"),
            DateTimeFormatter.ofPattern("M/d/uuuu"),
            DateTimeFormatter.ofPattern("d-M-uuuu"),
            DateTimeFormatter.ofPattern("M-d-uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"),
            DateTimeFormatter.ofPattern("M.d.uuuu"),
            DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("MMMM d, uuuu", Locale.ENGLISH)
    );
    private static final List<String> INVOICE_LABELS = List.of(
            "invoice number", "invoice no", "invoice #", "invoice id", "bill number", "document number"
    );
    private static final List<String> DUE_DATE_LABELS = List.of(
            "due date", "payment due", "due on", "net due date", "pay by"
    );
    private static final List<String> AMOUNT_LABELS = List.of(
            "amount due", "balance due", "grand total", "total amount", "net amount", "total"
    );
    private static final List<String> CUSTOMER_NAME_LABELS = List.of(
            "customer name", "client name", "bill to", "sold to", "ship to"
    );
    private static final Pattern DATE_PATTERN = Pattern.compile(
            "\\b(\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{1,2}[.]\\d{1,2}[.]\\d{2,4}|\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4}|[A-Za-z]{3,9}\\s+\\d{1,2},?\\s+\\d{4})\\b"
    );
    private static final Pattern AMOUNT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9])(?:[$€£₹]\\s*)?([0-9]{1,3}(?:[,\\s][0-9]{3})*(?:[.]\\d{2})|[0-9]+(?:[.]\\d{2})?)(?![A-Za-z0-9])"
    );

    private volatile RapidOCR rapidOCR;

    public InvoiceExtractionResult extract(String filePath) {
        Path invoicePath = normalizeExistingPath(filePath);
        ExtractedText extractedText = isPdf(invoicePath)
                ? extractFromPdf(invoicePath)
                : extractFromImage(invoicePath);
        return extractFields(extractedText);
    }

    private ExtractedText extractFromPdf(Path pdfPath) {
        String embeddedText = extractPdfText(pdfPath);
        if (embeddedText.trim().length() >= MIN_EMBEDDED_TEXT_CHARS) {
            return new ExtractedText(embeddedText, 1.0d, "PDF_TEXT");
        }
        try (PDDocument document = Loader.loadPDF(pdfPath.toFile())) {
            PDFRenderer renderer = new PDFRenderer(document);
            int pages = Math.min(document.getNumberOfPages(), MAX_PDF_OCR_PAGES);
            List<ExtractedText> pageTexts = new ArrayList<>();
            for (int page = 0; page < pages; page++) {
                BufferedImage pageImage = renderer.renderImageWithDPI(page, PDF_RENDER_DPI);
                pageTexts.add(runOcr(preprocessForOcr(pageImage)));
            }
            return merge(pageTexts, "PADDLE_OCR_PDF");
        } catch (IOException e) {
            throw new IllegalStateException("Unable to render PDF for OCR: " + pdfPath, e);
        }
    }

    private ExtractedText extractFromImage(Path imagePath) {
        try {
            BufferedImage image = ImageIO.read(imagePath.toFile());
            if (image != null) {
                return runOcr(preprocessForOcr(image));
            }
            return runOcr(imagePath);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to read invoice image: " + imagePath, e);
        }
    }

    private ExtractedText runOcr(BufferedImage image) {
        try {
            return fromOcrResult(ocr().run(image), "PADDLE_OCR_IMAGE");
        } catch (Exception e) {
            throw new IllegalStateException("PaddleOCR failed to read invoice image.", e);
        }
    }

    private ExtractedText runOcr(Path imagePath) {
        try {
            return fromOcrResult(ocr().run(imagePath), "PADDLE_OCR_IMAGE");
        } catch (Exception e) {
            throw new IllegalStateException("PaddleOCR failed to read invoice image: " + imagePath, e);
        }
    }

    private RapidOCR ocr() {
        RapidOCR local = rapidOCR;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (rapidOCR == null) {
                rapidOCR = RapidOCR.create(buildOcrConfig());
            }
            return rapidOCR;
        }
    }

    private OcrConfig buildOcrConfig() {
        Path modelDir = prepareModelDirectory();
        OcrConfig config = new OcrConfig();
        config.getGlobal().setTextScore(0.35f);
        config.getGlobal().setMaxSideLen(2400);
        config.getGlobal().setMinSideLen(30);
        config.getGlobal().setUseCls(true);
        config.getDet().setModelPath(modelDir.resolve("ch_PP-OCRv4_det_infer.onnx").toString());
        config.getCls().setModelPath(modelDir.resolve("ch_ppocr_mobile_v2.0_cls_infer.onnx").toString());
        config.getRec().setModelPath(modelDir.resolve("ch_PP-OCRv4_rec_infer.onnx").toString());
        config.getRec().setRecKeysPath(modelDir.resolve("ppocr_keys_v1.txt").toString());
        config.getRec().setRecBatchNum(1);
        config.getDet().setUseArena(false);
        config.getCls().setUseArena(false);
        config.getRec().setUseArena(false);
        return config;
    }

    private Path prepareModelDirectory() {
        try {
            Path targetDir = Paths.get(System.getProperty("java.io.tmpdir"), "invoicechaser-paddleocr-models");
            Files.createDirectories(targetDir);
            copyModel("ch_PP-OCRv4_det_infer.onnx", targetDir);
            copyModel("ch_ppocr_mobile_v2.0_cls_infer.onnx", targetDir);
            copyModel("ch_PP-OCRv4_rec_infer.onnx", targetDir);
            copyModel("ppocr_keys_v1.txt", targetDir);
            return targetDir;
        } catch (IOException e) {
            throw new IllegalStateException("Unable to prepare PaddleOCR model files.", e);
        }
    }

    private void copyModel(String fileName, Path targetDir) throws IOException {
        Path target = targetDir.resolve(fileName);
        if (Files.exists(target) && Files.size(target) > 0) {
            return;
        }
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(MODEL_ROOT + fileName)) {
            if (in == null) {
                throw new IllegalStateException("Missing PaddleOCR model resource: " + MODEL_ROOT + fileName);
            }
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private ExtractedText fromOcrResult(OcrResult result, String source) {
        List<RecResult> lines = result.getRecRes() == null ? List.of() : result.getRecRes();
        String text = lines.stream()
                .filter(line -> line.getText() != null && !line.getText().isBlank())
                .sorted(Comparator.comparingDouble(this::topY).thenComparingDouble(this::leftX))
                .map(RecResult::getText)
                .collect(Collectors.joining("\n"));
        double confidence = lines.stream()
                .filter(line -> line.getText() != null && !line.getText().isBlank())
                .mapToDouble(RecResult::getConfidence)
                .average()
                .orElse(0.0d);
        if (text.isBlank() && result.getStrRes() != null) {
            text = result.getStrRes();
        }
        return new ExtractedText(text, confidence, source);
    }

    private double topY(RecResult result) {
        if (result.getDtBoxes() == null || result.getDtBoxes().length == 0) {
            return 0d;
        }
        return java.util.Arrays.stream(result.getDtBoxes()).mapToDouble(point -> point.y).min().orElse(0d);
    }

    private double leftX(RecResult result) {
        if (result.getDtBoxes() == null || result.getDtBoxes().length == 0) {
            return 0d;
        }
        return java.util.Arrays.stream(result.getDtBoxes()).mapToDouble(point -> point.x).min().orElse(0d);
    }

    private ExtractedText merge(List<ExtractedText> pageTexts, String source) {
        String text = pageTexts.stream()
                .map(ExtractedText::text)
                .filter(value -> value != null && !value.isBlank())
                .collect(Collectors.joining("\n"));
        double confidence = pageTexts.stream()
                .filter(value -> value.confidence() > 0)
                .mapToDouble(ExtractedText::confidence)
                .average()
                .orElse(0d);
        return new ExtractedText(text, confidence, source);
    }

    private InvoiceExtractionResult extractFields(ExtractedText extractedText) {
        List<String> lines = textLines(extractedText.text());
        String invoiceNumber = findValueAfterLabel(lines, INVOICE_LABELS, this::looksLikeInvoiceNumber)
                .or(() -> findByRegex(extractedText.text(), Pattern.compile("(?i)invoice\\s*(?:number|no|#)?\\s*[:#-]?\\s*([A-Z0-9][A-Z0-9._/-]{2,})")))
                .orElse(null);
        LocalDate dueDate = findDateAfterLabel(lines, DUE_DATE_LABELS)
                .or(() -> findFirstDate(extractedText.text()))
                .orElse(null);
        BigDecimal amount = findAmountAfterLabel(lines, AMOUNT_LABELS)
                .or(() -> findCurrencyAmount(extractedText.text()))
                .orElse(null);
        String customerName = findValueAfterLabel(lines, CUSTOMER_NAME_LABELS, this::looksLikeCustomerName)
                .orElse(null);
        String vendor = findVendor(lines).orElse("Unknown Vendor");
        String reviewReason = buildReviewReason(extractedText, amount, dueDate);
        return new InvoiceExtractionResult(
                trimToNull(customerName),
                trimToNull(invoiceNumber),
                vendor,
                amount,
                dueDate,
                extractedText.confidence(),
                reviewReason
        );
    }

    private String buildReviewReason(ExtractedText extractedText, BigDecimal amount, LocalDate dueDate) {
        List<String> reasons = new ArrayList<>();
        if (extractedText.text() == null || extractedText.text().isBlank()) {
            reasons.add("No text could be extracted from the invoice.");
        }
        if (!"PDF_TEXT".equals(extractedText.source()) && extractedText.confidence() < MIN_REVIEW_CONFIDENCE) {
            reasons.add("OCR confidence is below 85% (" + Math.round(extractedText.confidence() * 100) + "%).");
        }
        if (amount == null) {
            reasons.add("Amount due could not be identified confidently.");
        }
        if (dueDate == null) {
            reasons.add("Due date could not be identified confidently.");
        }
        if (reasons.isEmpty()) {
            return null;
        }
        return "Manual review required: " + String.join(" ", reasons);
    }

    private Optional<String> findVendor(List<String> lines) {
        return lines.stream()
                .map(this::cleanValue)
                .filter(value -> value.length() >= 3)
                .filter(value -> !containsAny(value.toLowerCase(Locale.ROOT), List.of("invoice", "tax invoice", "bill to", "sold to")))
                .findFirst();
    }

    private boolean looksLikeCustomerName(String value) {
        String cleaned = cleanValue(value);
        if (cleaned.length() < 2 || cleaned.length() > 120) {
            return false;
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        return !containsAny(lower, List.of("invoice", "amount", "total", "date", "due", "tax", "email", "@"));
    }

    private Optional<String> findValueAfterLabel(List<String> lines, List<String> labels) {
        return findValueAfterLabel(lines, labels, this::isUsefulValue);
    }

    private Optional<String> findValueAfterLabel(List<String> lines, List<String> labels, java.util.function.Predicate<String> validator) {
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String lower = normalizeLabel(line);
            String compactLine = compactLabel(line);
            for (String label : labels) {
                if (lower.contains(label) || compactLine.contains(compactLabel(label))) {
                    String inline = valueAfterLabel(line, label);
                    if (validator.test(inline)) {
                        return Optional.of(cleanValue(inline));
                    }
                    if (i + 1 < lines.size() && !looksLikeAnyKnownLabel(lines.get(i + 1)) && validator.test(lines.get(i + 1))) {
                        return Optional.of(cleanValue(lines.get(i + 1)));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private Optional<LocalDate> findDateAfterLabel(List<String> lines, List<String> labels) {
        return findValueAfterLabel(lines, labels).flatMap(this::parseDateFromText);
    }

    private Optional<BigDecimal> findAmountAfterLabel(List<String> lines, List<String> labels) {
        return findValueAfterLabel(lines, labels).flatMap(this::parseAmountFromText);
    }

    private Optional<LocalDate> findFirstDate(String text) {
        return parseDateFromText(text);
    }

    private Optional<BigDecimal> findCurrencyAmount(String text) {
        Pattern currencyAmount = Pattern.compile("[$€£₹]\\s*([0-9]{1,3}(?:[,\\s][0-9]{3})*(?:[.]\\d{2})|[0-9]+(?:[.]\\d{2})?)");
        Matcher matcher = currencyAmount.matcher(text == null ? "" : text);
        BigDecimal best = null;
        while (matcher.find()) {
            Optional<BigDecimal> amount = parseAmount(matcher.group(1));
            if (amount.isPresent() && (best == null || amount.get().compareTo(best) > 0)) {
                best = amount.get();
            }
        }
        return Optional.ofNullable(best);
    }

    private Optional<String> findByRegex(String text, Pattern pattern) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        return matcher.find() ? Optional.of(cleanValue(matcher.group(1))) : Optional.empty();
    }

    private Optional<LocalDate> parseDateFromText(String text) {
        Matcher matcher = DATE_PATTERN.matcher(text == null ? "" : text);
        while (matcher.find()) {
            String raw = matcher.group(1).replace(",", "").trim();
            for (DateTimeFormatter formatter : DATE_FORMATTERS) {
                try {
                    return Optional.of(LocalDate.parse(raw, formatter));
                } catch (DateTimeParseException ignored) {
                    // try next format
                }
            }
        }
        return Optional.empty();
    }

    private Optional<BigDecimal> parseAmountFromText(String text) {
        Matcher matcher = AMOUNT_PATTERN.matcher(text == null ? "" : text);
        BigDecimal last = null;
        while (matcher.find()) {
            Optional<BigDecimal> amount = parseAmount(matcher.group(1));
            if (amount.isPresent()) {
                last = amount.get();
            }
        }
        return Optional.ofNullable(last);
    }

    private Optional<BigDecimal> parseAmount(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.replaceAll("[^0-9.,-]", "").replace(" ", "");
        if (normalized.isBlank()) {
            return Optional.empty();
        }
        ParsePosition pos = new ParsePosition(0);
        Number parsed = NumberFormat.getNumberInstance(Locale.US).parse(normalized, pos);
        if (parsed == null || pos.getIndex() == 0) {
            normalized = normalized.replace(",", "");
        } else {
            normalized = parsed.toString();
        }
        try {
            return Optional.of(new BigDecimal(normalized.replace(",", "")));
        } catch (NumberFormatException e) {
            log.debug("Unable to parse invoice amount from '{}'", raw);
            return Optional.empty();
        }
    }

    private String extractPdfText(Path pdfPath) {
        try (PDDocument document = Loader.loadPDF(pdfPath.toFile())) {
            String text = new PDFTextStripper().getText(document);
            return text == null ? "" : text;
        } catch (IOException e) {
            throw new IllegalStateException("Unable to extract text from PDF: " + pdfPath, e);
        }
    }

    private BufferedImage preprocessForOcr(BufferedImage source) {
        int targetWidth = Math.max(source.getWidth(), 1200);
        int targetHeight = Math.max(source.getHeight(), Math.round(source.getHeight() * (targetWidth / (float) source.getWidth())));
        BufferedImage grayscale = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D grayGraphics = grayscale.createGraphics();
        try {
            grayGraphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            grayGraphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            grayGraphics.dispose();
        }
        BufferedImage rgb = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D rgbGraphics = rgb.createGraphics();
        try {
            rgbGraphics.drawImage(grayscale, 0, 0, null);
        } finally {
            rgbGraphics.dispose();
        }
        return rgb;
    }

    private List<String> textLines(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return text.lines()
                .map(String::trim)
                .filter(line -> !line.isBlank())
                .collect(Collectors.toList());
    }

    private String valueAfterLabel(String line, String label) {
        String cleanedLine = line == null ? "" : line.trim();
        Pattern labelPattern = Pattern.compile("(?i)" + Pattern.quote(label).replace("\\ ", "\\s*") + "\\s*[:#-]?\\s*(.*)");
        Matcher matcher = labelPattern.matcher(cleanedLine);
        if (matcher.find()) {
            return matcher.group(1);
        }
        int colon = cleanedLine.indexOf(':');
        if (colon >= 0 && colon + 1 < cleanedLine.length()) {
            return cleanedLine.substring(colon + 1);
        }
        return "";
    }

    private boolean containsAny(String value, List<String> candidates) {
        return candidates.stream().anyMatch(value::contains);
    }

    private boolean isUsefulValue(String value) {
        String cleaned = cleanValue(value);
        return cleaned.length() >= 2 && !containsAny(cleaned.toLowerCase(Locale.ROOT), List.of("invoice", "amount", "date"));
    }

    private boolean looksLikeInvoiceNumber(String value) {
        String cleaned = cleanValue(value);
        if (!isUsefulValue(cleaned) || looksLikeAnyKnownLabel(cleaned)) {
            return false;
        }
        return cleaned.matches("(?i)[A-Z0-9][A-Z0-9._/-]{2,}");
    }

    private boolean looksLikeAnyKnownLabel(String value) {
        String lower = normalizeLabel(value);
        String compact = compactLabel(value);
        return java.util.stream.Stream.of(INVOICE_LABELS, DUE_DATE_LABELS, AMOUNT_LABELS, CUSTOMER_NAME_LABELS)
                .flatMap(List::stream)
                .anyMatch(label -> lower.contains(label) || compact.contains(compactLabel(label)));
    }

    private String normalizeLabel(String line) {
        return line == null ? "" : line.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private String compactLabel(String line) {
        return line == null ? "" : line.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9#]+", "");
    }

    private String cleanValue(String value) {
        return value == null ? "" : value.replaceAll("^[\\s:#-]+|[\\s:#-]+$", "").trim();
    }

    private String trimToNull(String value) {
        String cleaned = cleanValue(value);
        return cleaned.isBlank() ? null : cleaned;
    }

    private Path normalizeExistingPath(String filePath) {
        Path invoicePath = Paths.get(filePath).toAbsolutePath().normalize();
        if (!Files.exists(invoicePath)) {
            throw new IllegalArgumentException("Invoice file does not exist: " + invoicePath);
        }
        String ext = extension(invoicePath);
        if (!isPdf(invoicePath) && !IMAGE_EXTENSIONS.contains(ext)) {
            throw new IllegalArgumentException("Unsupported file type. Supported types: PDF, JPG, JPEG, PNG, WEBP, TIF, TIFF.");
        }
        return invoicePath;
    }

    private boolean isPdf(Path path) {
        return "pdf".equals(extension(path));
    }

    private String extension(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private record ExtractedText(String text, double confidence, String source) {
    }
}
