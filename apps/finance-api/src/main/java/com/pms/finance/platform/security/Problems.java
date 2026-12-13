package com.pms.finance.platform.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;

/** RFC 9457 problem documents written by servlet filters, in the same shape as the controller errors. */
public final class Problems {

    private Problems() {
    }

    public static void write(HttpServletResponse response, int status, String title, String detail, String code) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        String requestId = MDC.get("requestId");
        response.getWriter().write("{\"type\":\"https://pms.local/problems/" + code.toLowerCase().replace('_', '-') + "\","
                + "\"title\":" + quote(title) + ",\"status\":" + status + ",\"detail\":" + quote(detail) + ",\"code\":" + quote(code)
                + (requestId == null ? "" : ",\"requestId\":" + quote(requestId)) + "}");
    }

    private static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
