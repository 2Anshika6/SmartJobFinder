package com.jobfinder.events;

/**
 * The message itself is wrong (unparseable, missing fields, unknown company). Retrying cannot fix it, so it is
 * excluded from retry topics and sent straight to the DLQ.
 */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
