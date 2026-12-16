// Checks an uploaded file by its content and name: real type, size, no double extension and no hidden active content.
package com.pms.finance.platform.files;

import com.pms.finance.platform.error.BusinessRuleException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FileGuard {

    private static final Set<String> KNOWN = Set.of("php", "php3", "php4", "php5", "php6", "php7", "php8", "phtml", "phar", "pht",
            "exe", "dll", "com", "bat", "cmd", "sh", "bash", "ps1", "vbs", "js", "mjs", "jar", "war", "jsp", "asp", "aspx", "cgi",
            "pl", "py", "rb", "html", "htm", "xhtml", "svg", "xml", "htaccess", "msi", "scr", "apk", "pdf", "jpg", "jpeg", "png",
            "gif", "webp", "heic", "heif", "bmp", "tif", "tiff", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "txt", "zip",
            "rar", "7z", "gz", "tar");

    private static final Map<String, String> TYPE_OF_EXTENSION = Map.ofEntries(
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"), Map.entry("png", "image/png"),
            Map.entry("webp", "image/webp"), Map.entry("heic", "image/heic"), Map.entry("heif", "image/heic"),
            Map.entry("pdf", "application/pdf"), Map.entry("gif", "image/gif"), Map.entry("bmp", "image/bmp"),
            Map.entry("tif", "image/tiff"), Map.entry("tiff", "image/tiff"));

    private static final Set<String> HEIC_BRANDS = Set.of("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1");

    private static final List<byte[]> ANYWHERE = List.of("<?php", "<script", "<html", "<iframe", "javascript:", "vbscript:",
            "onerror=", "onload=").stream().map(s -> s.getBytes(StandardCharsets.US_ASCII)).toList();

    private static final List<byte[]> IN_PDF = List.of("/javascript", "/launch", "/embeddedfile", "/richmedia").stream()
            .map(s -> s.getBytes(StandardCharsets.US_ASCII)).toList();

    private static final List<int[]> SIGNATURES = List.of(new int[]{'M', 'Z'}, new int[]{0x7F, 'E', 'L', 'F'},
            new int[]{0xCA, 0xFE, 0xBA, 0xBE}, new int[]{0xFE, 0xED, 0xFA, 0xCE}, new int[]{0xFE, 0xED, 0xFA, 0xCF},
            new int[]{'P', 'K', 3, 4}, new int[]{'R', 'a', 'r', '!'}, new int[]{'7', 'z', 0xBC, 0xAF, 0x27, 0x1C});

    private FileGuard() {
    }

    public static String detect(byte[] b) {
        if (b == null) {
            return null;
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && startsWith(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "image/png";
        }
        if (b.length >= 12 && startsWith(b, 'R', 'I', 'F', 'F') && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p'
                && HEIC_BRANDS.contains(new String(b, 8, 4, StandardCharsets.ISO_8859_1))) {
            return "image/heic";
        }
        if (b.length >= 5 && startsWith(b, '%', 'P', 'D', 'F', '-')) {
            return "application/pdf";
        }
        return null;
    }

    public static void check(String fileName, byte[] bytes, Set<String> allowedTypes, long maxBytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessRuleException("FILE_EMPTY", "The file is empty.");
        }
        if (bytes.length > maxBytes) {
            throw new BusinessRuleException("FILE_TOO_BIG", "The file is too large.");
        }
        String type = detect(bytes);
        if (type == null || !allowedTypes.contains(type)) {
            throw new BusinessRuleException("FILE_TYPE", "This kind of file is not accepted.");
        }
        if (fileName != null) {
            checkName(fileName, type);
        }
        if (hasActiveContent(bytes, type)) {
            throw new BusinessRuleException("FILE_CONTENT", "The file contains active content and is not accepted.");
        }
    }

    private static void checkName(String fileName, String type) {
        for (int i = 0; i < fileName.length(); i++) {
            char c = fileName.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                throw new BusinessRuleException("FILE_NAME", "The file name contains characters that are not accepted.");
            }
        }
        String base = fileName.replaceAll(".*[/\\\\]", "");
        String[] parts = base.split("\\.", -1);
        for (int i = 1; i < parts.length - 1; i++) {
            if (KNOWN.contains(parts[i].toLowerCase(java.util.Locale.ROOT))) {
                throw new BusinessRuleException("FILE_NAME", "Rename the file: names with two extensions (like report.pdf.exe) are not accepted.");
            }
        }
        if (parts.length > 1) {
            String declared = TYPE_OF_EXTENSION.get(parts[parts.length - 1].toLowerCase(java.util.Locale.ROOT));
            if (declared != null && !declared.equals(type)) {
                throw new BusinessRuleException("FILE_NAME", "The file's name does not match its content.");
            }
        }
    }

    private static boolean hasActiveContent(byte[] b, String type) {
        for (int[] sig : SIGNATURES) {
            if (startsWith(b, sig)) {
                return true;
            }
        }
        for (byte[] marker : ANYWHERE) {
            if (indexOf(b, marker, 0) >= 0) {
                return true;
            }
        }
        byte[] svg = "<svg".getBytes(StandardCharsets.US_ASCII);
        for (int at = indexOf(b, svg, 0); at >= 0; at = indexOf(b, svg, at + 1)) {
            int next = at + svg.length;
            if (next < b.length && (b[next] == '>' || b[next] == '/' || b[next] == ' ' || (b[next] >= 9 && b[next] <= 13))) {
                return true;
            }
        }
        if ("application/pdf".equals(type)) {
            for (byte[] marker : IN_PDF) {
                if (indexOf(b, marker, 0) >= 0) {
                    return true;
                }
            }
            byte[] js = "/js".getBytes(StandardCharsets.US_ASCII);
            for (int at = indexOf(b, js, 0); at >= 0; at = indexOf(b, js, at + 1)) {
                int next = at + js.length;
                if (next < b.length && (b[next] == '(' || b[next] == '<' || b[next] == '[' || b[next] == '/' || b[next] == '>'
                        || b[next] == ' ' || (b[next] >= 9 && b[next] <= 13))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean startsWith(byte[] b, int... prefix) {
        if (b.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((b[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static int indexOf(byte[] b, byte[] lowerMarker, int from) {
        int last = b.length - lowerMarker.length;
        for (int i = from; i <= last; i++) {
            int j = 0;
            while (j < lowerMarker.length && lower(b[i + j]) == lowerMarker[j]) {
                j++;
            }
            if (j == lowerMarker.length) {
                return i;
            }
        }
        return -1;
    }

    private static byte lower(byte c) {
        return c >= 'A' && c <= 'Z' ? (byte) (c + 32) : c;
    }
}
