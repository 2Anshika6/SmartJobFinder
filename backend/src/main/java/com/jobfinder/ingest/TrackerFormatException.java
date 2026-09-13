package com.jobfinder.ingest;

/** The workbook isn't a tracker we can read. Mapped to 400 by the API exception handler. */
public class TrackerFormatException extends IllegalArgumentException {

    public TrackerFormatException(String message) {
        super(message);
    }

    public TrackerFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
