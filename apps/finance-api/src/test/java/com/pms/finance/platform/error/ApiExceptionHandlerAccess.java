package com.pms.finance.platform.error;

import org.springframework.dao.DataAccessException;
import org.springframework.http.ProblemDetail;

/** Lets tests in other packages call the package-private handlers. */
public final class ApiExceptionHandlerAccess {

    private static final ApiExceptionHandler HANDLER = new ApiExceptionHandler();

    private ApiExceptionHandlerAccess() {
    }

    public static ProblemDetail database(DataAccessException e) {
        return HANDLER.database(e);
    }

    public static ProblemDetail unexpected(Exception e) {
        return HANDLER.unexpected(e);
    }
}
