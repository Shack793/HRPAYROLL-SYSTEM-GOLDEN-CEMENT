package com.pms.finance.platform.error;

/** The record changed since the caller read it, or someone else is changing it (HTTP 409). */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
