package com.pms.finance.payables.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/** Joining PDFs for voucher packs: files that are PDFs go in as they are, pictures one to an A4 page. */
final class VoucherPacks {

    private VoucherPacks() {
    }

    static byte[] asPdf(String contentType, byte[] content) {
        if (content == null || contentType == null) {
            return null;
        }
        if (contentType.equals("application/pdf")) {
            return content;
        }
        if (!contentType.startsWith("image/")) {
            return null;
        }
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDImageXObject img = PDImageXObject.createFromByteArray(doc, content, "file");
            PDRectangle a4 = PDRectangle.A4;
            PDPage page = new PDPage(a4);
            doc.addPage(page);
            float margin = 36;
            float scale = Math.min((a4.getWidth() - 2 * margin) / img.getWidth(), (a4.getHeight() - 2 * margin) / img.getHeight());
            float w = img.getWidth() * Math.min(scale, 1f);
            float h = img.getHeight() * Math.min(scale, 1f);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(img, (a4.getWidth() - w) / 2, (a4.getHeight() - h) / 2, w, h);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static byte[] merge(List<byte[]> parts) {
        if (parts.size() == 1) {
            return parts.getFirst();
        }
        List<PDDocument> open = new ArrayList<>();
        try (PDDocument out = new PDDocument(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            PDFMergerUtility merger = new PDFMergerUtility();
            for (byte[] p : parts) {
                try {
                    PDDocument d = Loader.loadPDF(p);
                    open.add(d);
                    merger.appendDocument(out, d);
                } catch (IOException e) {
                    // A file that isn't a readable PDF is left out of the pack rather than spoiling it.
                }
            }
            out.save(bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            for (PDDocument d : open) {
                try {
                    d.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

}
