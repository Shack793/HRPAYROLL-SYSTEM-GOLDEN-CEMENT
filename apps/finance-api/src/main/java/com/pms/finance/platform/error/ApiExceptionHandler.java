package com.pms.finance.platform.error;

import java.net.URI;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Every error is an RFC 9457 problem document with a stable {@code code} the frontend and other
 * modules can act on, and the request id to quote to support. Messages raised by database triggers
 * (closed period, unbalanced entry, locked document) reach the caller as 422s with the trigger's own
 * wording; anything else from the database, and any unexpected failure, is reported in fixed words
 * while the detail goes to the log only.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(BusinessRuleException.class)
    ProblemDetail businessRule(BusinessRuleException e) {
        ProblemDetail p = problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request not allowed", e.getMessage(), e.code());
        if (!e.details().isEmpty()) {
            p.setProperty("details", e.details());
        }
        return p;
    }

    @ExceptionHandler(NotFoundException.class)
    ProblemDetail notFound(NotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Not found", e.getMessage(), "NOT_FOUND");
    }

    @ExceptionHandler(ConflictException.class)
    ProblemDetail conflict(ConflictException e) {
        return problem(HttpStatus.CONFLICT, "Conflict", e.getMessage(), "CONFLICT");
    }

    @ExceptionHandler({AccessDeniedException.class, AuthorizationDeniedException.class})
    ProblemDetail denied(RuntimeException e) {
        if (!(e instanceof AuthorizationDeniedException)) {
            log.warn("Access denied (request {}): {}", MDC.get("requestId"), e.getMessage());
        }
        return problem(HttpStatus.FORBIDDEN, "Not permitted", "Your role does not allow this action.", "FORBIDDEN");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalid(MethodArgumentNotValidException e) {
        Map<String, String> fields = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors().forEach(f -> fields.putIfAbsent(f.getField(), f.getDefaultMessage()));
        ProblemDetail p = problem(HttpStatus.BAD_REQUEST, "Check the highlighted fields",
                "Some fields are missing or invalid.", "VALIDATION");
        p.setProperty("fields", fields);
        return p;
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ProblemDetail missingHeader(MissingRequestHeaderException e) {
        return problem(HttpStatus.BAD_REQUEST, "Bad request", "The " + e.getHeaderName() + " header is missing.", "BAD_REQUEST");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail typeMismatch(MethodArgumentTypeMismatchException e) {
        return problem(HttpStatus.BAD_REQUEST, "Bad request", "The value given for " + e.getName() + " isn't valid.", "BAD_REQUEST");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        log.debug("Bad request", e);
        return problem(HttpStatus.BAD_REQUEST, "Bad request", "The request has a value that isn't valid.", "BAD_REQUEST");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpMessageNotReadableException e) {
        log.debug("Unreadable request body", e);
        return problem(HttpStatus.BAD_REQUEST, "Bad request", "The request body could not be read. Check that it is valid JSON.", "BAD_REQUEST");
    }

    /**
     * Anything not handled above. Spring's own errors (not found, method not allowed, missing parameter)
     * keep their status; everything else is a 500 in fixed words, with the detail in the log.
     */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        if (e instanceof AsyncRequestNotUsableException) {
            return null; // the browser went away (a closed live stream): nothing to answer
        }
        if (e instanceof ErrorResponse known) {
            ProblemDetail body = known.getBody();
            body.setProperty("code", known.getStatusCode().value() == 404 ? "NOT_FOUND" : "BAD_REQUEST");
            withRequestId(body);
            return body;
        }
        log.error("Unexpected error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Server error",
                "Something went wrong on our side. Quote the request id if you contact support.", "SERVER_ERROR");
    }

    /** Deferred database rules (an unbalanced entry) fail at commit, wrapped in a TransactionSystemException. */
    @ExceptionHandler(org.springframework.transaction.TransactionSystemException.class)
    ProblemDetail commitRefused(org.springframework.transaction.TransactionSystemException e) {
        SQLException sql = findSql(e);
        if (sql != null && "P0001".equals(sql.getSQLState())) {
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request not allowed", serverMessage(sql), "DATABASE_RULE");
        }
        if (sql != null && sql.getSQLState() != null && sql.getSQLState().startsWith("23")) {
            log.warn("Data rule refused the change at commit: {}", serverMessage(sql));
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request not allowed",
                    "This change breaks one of the data rules, so nothing was saved.", "DATABASE_RULE");
        }
        log.error("Commit failed", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Server error", "The change could not be saved.", "SERVER_ERROR");
    }

    @ExceptionHandler(DataAccessException.class)
    ProblemDetail database(DataAccessException e) {
        SQLException sql = findSql(e);
        String state = sql != null ? sql.getSQLState() : null;
        String message = sql != null ? serverMessage(sql) : e.getMostSpecificCause().getMessage();
        if ("23505".equals(state)) {
            return problem(HttpStatus.CONFLICT, "Already exists",
                    "This record already exists or was just created by someone else.", "DUPLICATE");
        }
        if ("40001".equals(state) || "40P01".equals(state)) {
            return problem(HttpStatus.CONFLICT, "Busy", "Someone else changed these records at the same time. Try again.",
                    "CONCURRENT_UPDATE");
        }
        if ("P0001".equals(state)) {
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request not allowed", message, "DATABASE_RULE");
        }
        if (state != null && state.startsWith("23")) {
            log.warn("Data rule refused the change: {}", message);
            return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Request not allowed",
                    "This change breaks one of the data rules, so nothing was saved.", "DATABASE_RULE");
        }
        log.error("Database error", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Server error", "The request could not be completed.",
                "SERVER_ERROR");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail, String code) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(title);
        p.setType(URI.create("https://pms.local/problems/" + code.toLowerCase().replace('_', '-')));
        p.setProperty("code", code);
        withRequestId(p);
        return p;
    }

    private static void withRequestId(ProblemDetail p) {
        String requestId = MDC.get("requestId");
        if (requestId != null) {
            p.setProperty("requestId", requestId);
        }
    }

    private static SQLException findSql(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s) {
                return s;
            }
        }
        return null;
    }

    private static String serverMessage(SQLException e) {
        String m = e.getMessage();
        if (m == null) {
            return "The database refused the change.";
        }
        int at = m.indexOf("ERROR: ");
        String s = at >= 0 ? m.substring(at + 7) : m;
        int nl = s.indexOf('\n');
        return (nl > 0 ? s.substring(0, nl) : s).trim();
    }
}
