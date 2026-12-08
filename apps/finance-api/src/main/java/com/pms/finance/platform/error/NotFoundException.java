package com.pms.finance.platform.error;

/** The record asked for does not exist, or the caller may not see it (HTTP 404). */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String what) {
        super(what + " was not found");
    }

    public static NotFoundException of(String type, Object id) {
        return new NotFoundException(type + " " + id);
    }
}
