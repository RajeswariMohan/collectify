package com.invoicechaser.ai;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class AiCustomerResponseClassifierService {
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "PROMISE_TO_PAY", "INFO", "DISPUTE", "QUERY", "EXCUSE", "OTHER"
    );
    private static final Pattern QUOTED_REPLY_SPLIT = Pattern.compile("(?im)^\\s*(on .+ wrote:|[-_]{6,}|from:\\s|sent:\\s)");
    private static final Pattern PROMISE_TO_PAY = Pattern.compile(
            "\\b(will\\s+pay|pay\\s+(by|on|tomorrow|today)|payment\\s+(will\\s+be|is\\s+scheduled|scheduled)|transfer\\s+(on|by)|settle\\s+(on|by)|clear\\s+(by|on))\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern INFO = Pattern.compile(
            "\\b(already\\s+paid|paid\\s+(yesterday|today|already)|payment\\s+(done|made|sent|completed|processed)|remittance|utr|transaction\\s+id|receipt\\s+attached)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DISPUTE = Pattern.compile(
            "\\b(dispute|incorrect|wrong\\s+(invoice|amount|price)|already\\s+paid\\s+this\\s+invoice|not\\s+received|never\\s+received|duplicate|credit\\s+note|not\\s+ours)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern QUERY = Pattern.compile(
            "\\b(send\\s+(copy|details)|share\\s+(copy|details)|what\\s+is\\s+this|please\\s+clarify|need\\s+(copy|details|po)|purchase\\s+order|invoice\\s+copy)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern EXCUSE = Pattern.compile(
            "\\b(cash\\s+flow|delay|delayed|cannot\\s+pay|can't\\s+pay|unable\\s+to\\s+pay|waiting\\s+on|shortly|next\\s+week|month\\s+end)\\b",
            Pattern.CASE_INSENSITIVE
    );

    public Classification classify(String subject, String body, LocalDate dueDate, LocalDate receivedDate) {
        String latestReply = latestReply(subject, body).toLowerCase(Locale.ROOT);
        if (matches(INFO, latestReply)) {
            return new Classification("INFO");
        }
        if (matches(DISPUTE, latestReply)) {
            return new Classification("DISPUTE");
        }
        if (matches(QUERY, latestReply)) {
            return new Classification("QUERY");
        }
        if (matches(PROMISE_TO_PAY, latestReply)) {
            return new Classification("PROMISE_TO_PAY");
        }
        if (matches(EXCUSE, latestReply)) {
            return new Classification("EXCUSE");
        }
        return new Classification("OTHER");
    }

    private boolean matches(Pattern pattern, String value) {
        return pattern.matcher(value).find();
    }

    private String latestReply(String subject, String body) {
        String combined = safe(subject) + "\n" + safe(body);
        String[] parts = QUOTED_REPLY_SPLIT.split(combined, 2);
        return parts.length == 0 ? combined : parts[0];
    }

    private String safe(Object value) {
        return value == null ? "" : value.toString();
    }

    public record Classification(String responseType) {
        public Classification {
            String normalized = responseType == null ? "OTHER" : responseType.trim().toUpperCase(Locale.ROOT);
            responseType = ALLOWED_TYPES.contains(normalized) ? normalized : "OTHER";
        }
    }
}
