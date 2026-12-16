// Tests that FileGuard detects real types, refuses double extensions and hidden payloads, and passes random image data.
package com.pms.finance.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.files.FileGuard;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FileGuardTest {

    private static final Set<String> ALLOWED = Set.of("image/jpeg", "image/png", "image/webp", "image/heic", "application/pdf");
    private static final long MAX = 6L * 1024 * 1024;

    private static byte[] jpeg(String tail) {
        byte[] head = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0};
        byte[] t = tail.getBytes(StandardCharsets.ISO_8859_1);
        byte[] out = new byte[head.length + t.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(t, 0, out, head.length, t.length);
        return out;
    }

    private static byte[] pdf(String body) {
        return ("%PDF-1.7\n" + body + "\n%%EOF").getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String code(String name, byte[] bytes) {
        return org.junit.jupiter.api.Assertions.assertThrows(BusinessRuleException.class, () -> FileGuard.check(name, bytes, ALLOWED, MAX)).code();
    }

    @Test
    void doubleExtensionsAreRefused() {
        assertThat(code("report.pdf.exe", pdf("x"))).isEqualTo("FILE_NAME");
        assertThat(code("photo.jpg.php", jpeg(""))).isEqualTo("FILE_NAME");
        assertThat(code("shell.php.jpg", jpeg(""))).isEqualTo("FILE_NAME");
    }

    @Test
    void ordinaryNamesPassAndMismatchedOnesDoNot() {
        assertThatCode(() -> FileGuard.check("Q1.2026 minutes.pdf", pdf("hello"), ALLOWED, MAX)).doesNotThrowAnyException();
        assertThatCode(() -> FileGuard.check(null, jpeg("data"), ALLOWED, MAX)).doesNotThrowAnyException();
        assertThat(code("photo.png", pdf("hello"))).isEqualTo("FILE_NAME");
        assertThat(code("bad\u0007name.pdf", pdf("hello"))).isEqualTo("FILE_NAME");
    }

    @Test
    void emptyLargeAndUnknownFilesAreRefused() {
        assertThat(code("a.pdf", new byte[0])).isEqualTo("FILE_EMPTY");
        assertThat(code("a.txt", "hello".getBytes(StandardCharsets.US_ASCII))).isEqualTo("FILE_TYPE");
        assertThatThrownBy(() -> FileGuard.check("a.pdf", pdf("x"), ALLOWED, 5)).isInstanceOf(BusinessRuleException.class)
                .extracting(e -> ((BusinessRuleException) e).code()).isEqualTo("FILE_TOO_BIG");
    }

    @Test
    void hiddenPayloadsAreRefused() {
        assertThat(code("photo.jpg", jpeg("<?php system($_GET['c']); ?>"))).isEqualTo("FILE_CONTENT");
        assertThat(code("photo.jpg", jpeg("<SCRIPT>alert(1)</SCRIPT>"))).isEqualTo("FILE_CONTENT");
        assertThat(code("photo.jpg", jpeg("<svg onload=x>"))).isEqualTo("FILE_CONTENT");
        assertThat(code("a.pdf", pdf("<< /S /JavaScript /JS (app.alert(1)) >>"))).isEqualTo("FILE_CONTENT");
        assertThat(code("a.pdf", pdf("<< /Type /Launch >>"))).isEqualTo("FILE_CONTENT");
        assertThatCode(() -> FileGuard.check("a.pdf", pdf("<< /Type /Catalog /JSON 1 >>"), ALLOWED, MAX)).doesNotThrowAnyException();
    }

    @Test
    void randomImageDataIsNotMistakenForAPayload() {
        Random random = new Random(20261214L);
        for (int i = 0; i < 40; i++) {
            byte[] data = new byte[5 * 1024 * 1024];
            random.nextBytes(data);
            data[0] = (byte) 0xFF;
            data[1] = (byte) 0xD8;
            data[2] = (byte) 0xFF;
            assertThatCode(() -> FileGuard.check("p.jpg", data, ALLOWED, MAX)).doesNotThrowAnyException();
        }
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        for (int i = 0; i < 10; i++) {
            byte[] data = new byte[5 * 1024 * 1024];
            random.nextBytes(data);
            System.arraycopy(signature, 0, data, 0, signature.length);
            assertThatCode(() -> FileGuard.check("p.png", data, ALLOWED, MAX)).doesNotThrowAnyException();
        }
    }

    @Test
    void heicIsDetected() {
        byte[] heic = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0, 0, 0, 0};
        assertThat(FileGuard.detect(heic)).isEqualTo("image/heic");
        assertThat(FileGuard.detect(jpeg(""))).isEqualTo("image/jpeg");
        assertThat(FileGuard.detect(pdf(""))).isEqualTo("application/pdf");
        assertThat(FileGuard.detect(new byte[]{1, 2, 3})).isNull();
    }
}
