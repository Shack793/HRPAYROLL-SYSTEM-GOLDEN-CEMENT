package com.pms.finance.documents.internal;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@Service
public class DocumentService implements DocumentsApi {

    /**
     * The look documents are printed in. Raised when the templates change enough that issued documents should be printed
     * again (see {@link DocumentReprints}): 1 the first design, 2 the eagle watermark and the gold letterhead.
     */
    public static final int LAYOUT = 2;

    /**
     * Types whose own template changed after {@link #LAYOUT}, so only they print again. 3 (23 Dec 2026): the GCGL number,
     * "Issued by" and the computer-generated note, on receipts, invoices, debit notes and pro-formas.
     */
    private static final Map<String, Integer> TYPE_LAYOUT = Map.of("RECEIPT", 3, "INVOICE", 3, "DEBIT_NOTE", 3, "PROFORMA", 3);

    /** The design a document of this type is printed in now. */
    public static int layoutFor(String docType) {
        return TYPE_LAYOUT.getOrDefault(docType, LAYOUT);
    }

    /** The newest design of any type: documents printed before it may be due to print again. */
    static int newestLayout() {
        return Math.max(LAYOUT, TYPE_LAYOUT.values().stream().mapToInt(Integer::intValue).max().orElse(LAYOUT));
    }

    private final JdbcClient jdbc;
    private final TemplateEngine templates;
    private final SettingsService settings;
    private final FinanceProperties properties;
    private final Json json;
    private final ObjectProvider<StatusSource> statusSources;
    private final Path root;

    public DocumentService(JdbcClient jdbc, TemplateEngine templates, SettingsService settings,
                           FinanceProperties properties, Json json, ObjectProvider<StatusSource> statusSources) {
        this.jdbc = jdbc;
        this.templates = templates;
        this.settings = settings;
        this.properties = properties;
        this.json = json;
        this.statusSources = statusSources;
        this.root = Path.of(properties.documents().directory()).toAbsolutePath();
    }

    @Override
    @Transactional
    public StoredDocument render(RenderRequest r) {
        if (!r.newVersion()) {
            Optional<StoredDocument> existing = latest(r.docType(), r.subjectId());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        byte[] pdf = preview(r.template(), r.model(), r.verifyToken());
        int version = jdbc.sql("SELECT coalesce(max(version), 0) + 1 FROM documents.documents WHERE doc_type = :t AND subject_id = :s")
                .param("t", r.docType()).param("s", r.subjectId()).query(Integer.class).single();
        LocalDate today = LocalDate.now();
        String key = "%d/%02d/%s/%s-v%d.pdf".formatted(today.getYear(), today.getMonthValue(),
                r.docType().toLowerCase(Locale.ROOT), safe(r.docNo()), version);
        write(key, pdf);
        UUID id = Ids.newId();
        String sha = Ids.sha256Hex(pdf);
        jdbc.sql("""
                INSERT INTO documents.documents (id, doc_type, subject_id, doc_no, version, storage_key, sha256, size_bytes,
                    content_type, customer_id, verify_token, verification, layout)
                VALUES (:id, :type, :subject, :no, :v, :key, :sha, :size, 'application/pdf', :cust, :token, CAST(:verification AS jsonb), :layout)
                """)
                .param("id", id).param("type", r.docType()).param("subject", r.subjectId()).param("no", r.docNo())
                .param("v", version).param("key", key).param("sha", sha).param("size", pdf.length)
                .param("cust", r.customerId()).param("token", r.verifyToken())
                .param("verification", json.write(r.verification())).param("layout", layoutFor(r.docType()))
                .update();
        return get(id);
    }

    @Override
    public Optional<StoredDocument> latest(String docType, UUID subjectId) {
        return jdbc.sql(SELECT + " WHERE doc_type = :t AND subject_id = :s ORDER BY version DESC LIMIT 1")
                .param("t", docType).param("s", subjectId).query(StoredDocument.class).optional();
    }

    public StoredDocument get(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(StoredDocument.class).optional()
                .orElseThrow(() -> NotFoundException.of("Document", id));
    }

    public List<StoredDocument> forSubject(UUID subjectId) {
        return jdbc.sql(SELECT + " WHERE subject_id = :s ORDER BY created_at DESC").param("s", subjectId)
                .query(StoredDocument.class).list();
    }

    /**
     * The issued file, checked against the SHA-256 recorded when it was issued. A file that no longer
     * matches (changed or replaced on disk) is never served: the error is logged for the security team
     * and the caller is told the document must be reissued from the record.
     */
    @Override
    public byte[] content(UUID documentId) {
        Map<String, Object> row = jdbc.sql("SELECT storage_key, sha256 FROM documents.documents WHERE id = :id").param("id", documentId)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Document", documentId));
        String key = String.valueOf(row.get("storage_key"));
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(root.resolve(key));
        } catch (IOException e) {
            throw new NotFoundException("The stored file for this document");
        }
        if (!Ids.sha256Hex(bytes).equalsIgnoreCase(String.valueOf(row.get("sha256")))) {
            org.slf4j.LoggerFactory.getLogger(DocumentService.class)
                    .error("SECURITY: stored document {} ({}) no longer matches its recorded SHA-256", documentId, key);
            throw new com.pms.finance.platform.error.ConflictException(
                    "This document's stored file has changed since it was issued, so it can't be shown. The incident has been logged.");
        }
        return bytes;
    }

    @Override
    public byte[] preview(String template, Map<String, Object> model, String verifyToken) {
        Map<String, Object> vars = new HashMap<>(model);
        vars.put("company", company());
        vars.put("words", WORDS);
        if (verifyToken != null) {
            String url = properties.publicBaseUrl() + "/verify/" + verifyToken;
            vars.put("verifyUrl", url);
            vars.put("qr", qrDataUri(url));
        }
        Context ctx = new Context(Locale.UK, vars);
        String html = templates.process("documents/" + template, ctx);
        return toPdf(html);
    }

    @Override
    public byte[] pageImage(byte[] pdf, int dpi) {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            java.awt.image.BufferedImage page = new org.apache.pdfbox.rendering.PDFRenderer(doc)
                    .renderImageWithDPI(0, Math.max(48, Math.min(300, dpi)), org.apache.pdfbox.rendering.ImageType.RGB);
            javax.imageio.ImageIO.write(page, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The public check: document facts plus the current status from the owning module. */
    public Map<String, Object> verify(String token) {
        Map<String, Object> row = jdbc.sql("""
                SELECT doc_type, subject_id, doc_no, sha256, verification::text AS verification, created_at
                FROM documents.documents WHERE verify_token = :t ORDER BY version DESC LIMIT 1
                """).param("t", token).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new NotFoundException("A document with this code"));
        Map<String, Object> out = new HashMap<>(json.readMap((String) row.get("verification")));
        String type = (String) row.get("doc_type");
        UUID subject = (UUID) row.get("subject_id");
        out.put("sha256", row.get("sha256"));
        out.put("issuedBy", statusSources.orderedStream().filter(s -> s.supports(type)).findFirst()
                .flatMap(s -> s.issuer(type, subject)).orElseGet(() -> settings.text(SettingKey.COMPANY_NAME)));
        out.put("status", statusSources.orderedStream().filter(s -> s.supports(type)).findFirst()
                .flatMap(s -> s.status(type, subject)).orElse("ON_RECORD"));
        out.put("valid", true);
        return out;
    }

    /** The Golden Cement wordmark printed at the top of every document (a transparent PNG; PDFs can't use SVG here). */
    private static final String LOGO = pngDataUri("brand/golden-cement-letterhead.png");

    /**
     * The eagle printed faintly behind every page (scripts/brand/build-watermark.mjs): one gold ink, its faintness baked
     * into the image and flattened onto white (no transparency), so text over it stays crisp in any viewer and on any printer.
     */
    public static final String WATERMARK = dataUri("brand/golden-cement-watermark.jpg", "image/jpeg");

    /** Amounts in words, for templates: {@code ${words.ghs(receipt.settledAmount)}}. */
    static final AmountWords WORDS = new AmountWords();

    static String pngDataUri(String resource) {
        return dataUri(resource, "image/png");
    }

    static String dataUri(String resource, String type) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return "data:" + type + ";base64," + Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (IOException e) {
            return null;
        }
    }

    private Map<String, Object> company() {
        Map<String, Object> c = new HashMap<>();
        c.put("logo", LOGO);
        c.put("watermark", WATERMARK);
        c.put("name", settings.text(SettingKey.COMPANY_NAME));
        c.put("tin", settings.text(SettingKey.COMPANY_TIN));
        c.put("vatNumber", settings.text(SettingKey.COMPANY_VAT_NUMBER));
        c.put("address", settings.text(SettingKey.COMPANY_ADDRESS));
        c.put("phone", settings.text(SettingKey.COMPANY_PHONE));
        c.put("email", settings.text(SettingKey.COMPANY_EMAIL));
        c.put("bankDetails", settings.text(SettingKey.COMPANY_BANK_DETAILS));
        return c;
    }

    static byte[] toPdf(String html) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            registerFont(builder, "fonts/Geist-Regular.ttf", 400);
            registerFont(builder, "fonts/Geist-SemiBold.ttf", 600);
            registerFont(builder, "fonts/GeistMono-Regular.ttf", 400, "Geist Mono");
            builder.withHtmlContent(html, new ClassPathResource("templates/documents/").getURL().toExternalForm());
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void registerFont(PdfRendererBuilder builder, String path, int weight) {
        registerFont(builder, path, weight, "Geist");
    }

    private static void registerFont(PdfRendererBuilder builder, String path, int weight, String family) {
        ClassPathResource font = new ClassPathResource(path);
        if (font.exists()) {
            builder.useFont(() -> {
                try {
                    InputStream in = font.getInputStream();
                    return in;
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, family, weight, PdfRendererBuilder.FontStyle.NORMAL, true);
        }
    }

    static String qrDataUri(String text) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 220, 220,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 0));
            MatrixToImageWriter.writeToStream(matrix, "PNG", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("Could not draw the QR code", e);
        }
    }

    /**
     * Writes the file whole or not at all (temporary file, then an atomic rename). The database row
     * is the record of a document: a file at this key with no committed row is left over from an
     * attempt that rolled back, so it is replaced rather than blocking every retry.
     */
    private void write(String key, byte[] bytes) {
        Path file = root.resolve(key);
        Path temp = null;
        try {
            Files.createDirectories(file.getParent());
            temp = Files.createTempFile(file.getParent(), ".pending-", ".pdf");
            Files.write(temp, bytes, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            file.toFile().setWritable(false, false); // issued documents are read-only on disk
        } catch (IOException e) {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // best effort; the next write uses a new temporary name
                }
            }
            throw new UncheckedIOException(e);
        }
    }

    private static String safe(String s) {
        return s == null ? "document" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static final String SELECT = """
            SELECT id, doc_type, subject_id, doc_no, version, sha256, size_bytes AS size, customer_id, verify_token, created_at
            FROM documents.documents""";
}
