// Excel sheets from a title, column headings and rows (numbers stay numbers, text is never a formula), one or several to a workbook, and the download response that carries it.
package com.pms.finance.platform;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

public final class Excel {

    public static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final ZoneId ACCRA = ZoneId.of("Africa/Accra");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter MOMENT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final int MAX_ROWS = 100_000;

    private Excel() {
    }

    public record Sheet(String name, String title, List<String> headings, List<List<Object>> rows) {
    }

    public static byte[] sheet(String title, List<String> headings, List<List<Object>> rows) {
        return workbook(List.of(new Sheet(title.split(",", 2)[0], title, headings, rows)));
    }

    public static byte[] workbook(List<Sheet> sheets) {
        for (Sheet s : sheets) {
            if (s.rows().size() > MAX_ROWS) {
                throw new IllegalArgumentException("Too many rows for one sheet: " + s.rows().size());
            }
        }
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            for (Sheet s : sheets) {
                String name = s.name().replaceAll("[\\\\/?*\\[\\]:]", " ").strip();
                SXSSFSheet sheet = wb.createSheet(name.length() > 31 ? name.substring(0, 31) : name);
                sheet.trackAllColumnsForAutoSizing();
                Row titleRow = sheet.createRow(0);
                titleRow.createCell(0).setCellValue(s.title());
                titleRow.getCell(0).setCellStyle(head);
                Row headRow = sheet.createRow(2);
                for (int i = 0; i < s.headings().size(); i++) {
                    Cell c = headRow.createCell(i);
                    c.setCellValue(s.headings().get(i));
                    c.setCellStyle(head);
                }
                int r = 3;
                for (List<Object> values : s.rows()) {
                    Row row = sheet.createRow(r++);
                    for (int i = 0; i < values.size(); i++) {
                        write(row.createCell(i), values.get(i));
                    }
                }
                for (int i = 0; i < s.headings().size(); i++) {
                    sheet.autoSizeColumn(i);
                }
                sheet.createFreezePane(0, 3);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static Download download(String fileName, String title, List<String> headings, List<List<Object>> rows) {
        return new Download(safeName(fileName), sheet(title, headings, rows));
    }

    public static Download download(String fileName, List<Sheet> sheets) {
        return new Download(safeName(fileName), workbook(sheets));
    }

    private static String safeName(String fileName) {
        return fileName.replaceAll("[^A-Za-z0-9._-]", "-") + ".xlsx";
    }

    public record Download(String fileName, byte[] body) {

        public ResponseEntity<byte[]> response() {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(CONTENT_TYPE))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName).build().toString())
                    .body(body);
        }
    }

    private static void write(Cell cell, Object value) {
        switch (value) {
            case null -> cell.setBlank();
            case BigDecimal n -> cell.setCellValue(n.doubleValue());
            case Number n -> cell.setCellValue(n.doubleValue());
            case Boolean b -> cell.setCellValue(b ? "Yes" : "No");
            case LocalDate d -> cell.setCellValue(d.format(DAY));
            case OffsetDateTime t -> cell.setCellValue(t.atZoneSameInstant(ACCRA).format(MOMENT));
            default -> cell.setCellValue(String.valueOf(value));
        }
    }
}
