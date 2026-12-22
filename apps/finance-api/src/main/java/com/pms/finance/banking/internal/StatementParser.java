package com.pms.finance.banking.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.error.BusinessRuleException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * Reads bank and mobile-money statements exported as CSV or Excel. Columns are found by their
 * headings (or a saved mapping): date, description, reference, and either credit/debit columns or a
 * single signed amount.
 */
final class StatementParser {

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"), DateTimeFormatter.ofPattern("d-M-uuuu"),
            DateTimeFormatter.ofPattern("d.M.uuuu"), DateTimeFormatter.ofPattern("d-MMM-uuuu", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH), DateTimeFormatter.ofPattern("d/M/uu"),
            DateTimeFormatter.ofPattern("d-MMM-uu", Locale.ENGLISH), DateTimeFormatter.ofPattern("uuuu/M/d"));

    record Line(LocalDate date, String description, String reference, BigDecimal amount, String direction) {
    }

    private StatementParser() {
    }

    static List<Line> parse(String fileName, byte[] content, Map<String, String> mapping) {
        List<List<String>> rows = isExcel(fileName, content) ? excelRows(content) : csvRows(new String(stripBom(content), StandardCharsets.UTF_8));
        if (rows.size() < 2) {
            throw new BusinessRuleException("EMPTY_STATEMENT", "The statement has no lines.");
        }
        int headerRow = findHeader(rows);
        List<String> head = rows.get(headerRow).stream().map(h -> h.toLowerCase(Locale.ROOT).trim()).toList();
        int cDate = column(head, mapping, "date", "value date", "transaction date", "txn date", "posting date", "date");
        int cDesc = column(head, mapping, "description", "narration", "description", "details", "particulars", "remarks", "transaction details");
        int cRef = column(head, mapping, "reference", "reference", "ref", "transaction id", "txn id", "cheque", "external id");
        int cCredit = column(head, mapping, "credit", "credit", "money in", "deposit", "cr", "amount in", "received");
        int cDebit = column(head, mapping, "debit", "debit", "money out", "withdrawal", "dr", "amount out", "paid");
        int cAmount = column(head, mapping, "amount", "amount", "value");
        if (cDate < 0 || (cCredit < 0 && cDebit < 0 && cAmount < 0)) {
            throw new BusinessRuleException("COLUMNS_NOT_FOUND",
                    "Could not find the date and amount (credit, debit or signed amount) columns. Save a column mapping for this bank.");
        }
        List<Line> out = new ArrayList<>();
        for (List<String> r : rows.subList(headerRow + 1, rows.size())) {
            if (r.stream().allMatch(v -> v == null || v.isBlank())) {
                continue;
            }
            LocalDate date = date(cell(r, cDate));
            if (date == null) {
                continue;
            }
            BigDecimal credit = cCredit >= 0 ? amount(cell(r, cCredit)) : null;
            BigDecimal debit = cDebit >= 0 ? amount(cell(r, cDebit)) : null;
            BigDecimal amount;
            String direction;
            if (credit != null && credit.signum() != 0) {
                amount = credit.abs();
                direction = "IN";
            } else if (debit != null && debit.signum() != 0) {
                amount = debit.abs();
                direction = "OUT";
            } else if (cAmount >= 0) {
                BigDecimal a = amount(cell(r, cAmount));
                if (a == null || a.signum() == 0) {
                    continue;
                }
                amount = a.abs();
                direction = a.signum() > 0 ? "IN" : "OUT";
            } else {
                continue;
            }
            String desc = cDesc >= 0 ? cell(r, cDesc) : "";
            out.add(new Line(date, desc == null || desc.isBlank() ? "(no description)" : truncate(desc.trim(), 255),
                    cRef >= 0 ? truncate(blank(cell(r, cRef)), 120) : null, Amounts.money(amount), direction));
        }
        if (out.isEmpty()) {
            throw new BusinessRuleException("NO_LINES", "No dated money lines were found in the statement.");
        }
        return out;
    }

    private static int findHeader(List<List<String>> rows) {
        for (int i = 0; i < Math.min(rows.size(), 15); i++) {
            String joined = String.join("|", rows.get(i)).toLowerCase(Locale.ROOT);
            if (joined.contains("date") && (joined.contains("credit") || joined.contains("amount") || joined.contains("money in")
                    || joined.contains("deposit") || joined.contains("debit") || joined.contains("money out"))) {
                return i;
            }
        }
        return 0;
    }

    private static int column(List<String> head, Map<String, String> mapping, String key, String... names) {
        if (mapping != null && mapping.get(key) != null) {
            String want = mapping.get(key).toLowerCase(Locale.ROOT).trim();
            for (int i = 0; i < head.size(); i++) {
                if (head.get(i).equals(want)) {
                    return i;
                }
            }
        }
        for (String n : names) {
            for (int i = 0; i < head.size(); i++) {
                if (head.get(i).equals(n)) {
                    return i;
                }
            }
        }
        for (String n : names) {
            if (n.length() < 3) {
                continue;
            }
            for (int i = 0; i < head.size(); i++) {
                if (head.get(i).contains(n)) {
                    return i;
                }
            }
        }
        return -1;
    }

    static LocalDate date(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        if (s.length() > 10 && s.charAt(10) == 'T' || s.length() > 10 && s.charAt(10) == ' ') {
            s = s.substring(0, 10);
        }
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(s, f);
            } catch (DateTimeParseException ignored) {
                // try the next format
            }
        }
        return null;
    }

    static BigDecimal amount(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replaceAll("(?i)ghs|gh₵|₵|cedis|,|\\s", "");
        boolean negative = s.startsWith("(") && s.endsWith(")") || s.endsWith("-") || s.endsWith("DR") || s.endsWith("dr");
        s = s.replaceAll("[()]|(?i)dr$|(?i)cr$|-$", "");
        if (s.isEmpty()) {
            return null;
        }
        try {
            BigDecimal v = new BigDecimal(s);
            return negative ? v.negate() : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<List<String>> excelRows(byte[] content) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter(Locale.UK);
            List<List<String>> rows = new ArrayList<>();
            for (Row row : sheet) {
                List<String> cells = new ArrayList<>();
                for (int c = 0; c < Math.max(row.getLastCellNum(), 0); c++) {
                    Cell cell = row.getCell(c);
                    if (cell == null) {
                        cells.add("");
                    } else if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                        cells.add(cell.getLocalDateTimeCellValue().toLocalDate().toString());
                    } else if (cell.getCellType() == CellType.NUMERIC) {
                        cells.add(BigDecimal.valueOf(cell.getNumericCellValue()).toPlainString());
                    } else {
                        cells.add(fmt.formatCellValue(cell));
                    }
                }
                rows.add(cells);
            }
            return rows;
        } catch (IOException e) {
            throw new BusinessRuleException("BAD_FILE", "The Excel file could not be read.");
        }
    }

    static List<List<String>> csvRows(String text) {
        char sep = text.lines().findFirst().map(l -> l.chars().filter(ch -> ch == ';').count() > l.chars().filter(ch -> ch == ',').count() ? ';' : ',')
                .orElse(',');
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == sep) {
                row.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(ch);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    private static boolean isExcel(String name, byte[] content) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return n.endsWith(".xlsx") || n.endsWith(".xls") || (content.length > 4 && content[0] == 'P' && content[1] == 'K');
    }

    private static byte[] stripBom(byte[] b) {
        return b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF
                ? java.util.Arrays.copyOfRange(b, 3, b.length) : b;
    }

    private static String cell(List<String> row, int i) {
        return i >= 0 && i < row.size() ? row.get(i) : null;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
