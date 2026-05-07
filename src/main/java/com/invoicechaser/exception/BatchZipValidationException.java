package com.invoicechaser.exception;

import java.util.List;

/**
 * Raised when a batch ZIP contains entries that are not allowed invoice file types.
 * The API returns {@code invalidEntries} (a capped sample) and {@code totalInvalidEntries} for UI display.
 */
public class BatchZipValidationException extends RuntimeException {

    private final List<String> invalidEntries;
    private final int totalInvalidEntries;

    public BatchZipValidationException(String message, List<String> invalidEntriesSample, int totalInvalidEntries) {
        super(message);
        this.invalidEntries = List.copyOf(invalidEntriesSample);
        this.totalInvalidEntries = totalInvalidEntries;
    }

    public List<String> getInvalidEntries() {
        return invalidEntries;
    }

    public int getTotalInvalidEntries() {
        return totalInvalidEntries;
    }
}
