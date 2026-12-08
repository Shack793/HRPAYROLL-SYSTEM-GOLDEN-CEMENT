package com.pms.finance.platform.error;

import java.util.Map;

/** A request that breaks a finance rule (HTTP 422). The message is written for the person who made it. */
public class BusinessRuleException extends RuntimeException {

    private final String code;
    private final Map<String, Object> details;

    public BusinessRuleException(String code, String message) {
        this(code, message, Map.of());
    }

    public BusinessRuleException(String code, String message, Map<String, Object> details) {
        super(message);
        this.code = code;
        this.details = details;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }
}
