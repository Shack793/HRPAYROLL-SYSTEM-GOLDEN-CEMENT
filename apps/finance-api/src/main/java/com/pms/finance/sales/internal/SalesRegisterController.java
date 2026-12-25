package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.NotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every sale made: the list, its figures, one sale, its invoice and an export. Officers see their own distributors only. */
@RestController
@RequestMapping("/api/v1/sales/register")
@PreAuthorize("hasAuthority('PERM_SALES_APPROVE') or hasAuthority('PERM_EXECUTIVE_VIEW') or hasAuthority('PERM_SALES_ORDERS')")
public class SalesRegisterController {

    private final SalesRegister register;
    private final FinanceClock clock;

    public SalesRegisterController(SalesRegister register, FinanceClock clock) {
        this.register = register;
        this.clock = clock;
    }

    @Operation(summary = "Every sale (one per tax invoice for cement), newest first, with totals for what is shown")
    @GetMapping
    public Map<String, Object> salesRegister(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(required = false) String q, @RequestParam(required = false) String product,
                                    @RequestParam(required = false) String region, @RequestParam(required = false) String officer,
                                    @RequestParam(required = false) String payment, @RequestParam(required = false) String transport,
                                    @RequestParam(required = false) String paid, @RequestParam(required = false) UUID customerId,
                                    @RequestParam(required = false) Integer hour, @RequestParam(required = false) String sort,
                                    @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return plain(register.list(new SalesRegister.Filter(from, to, q, product, region, officer, payment, transport, paid, customerId, hour, sort),
                page, size));
    }

    @Operation(summary = "The figures for a period: cards, the comparison, the chart, the breakdowns and the newest sales")
    @GetMapping("/summary")
    public Map<String, Object> salesRegisterSummary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) String q, @RequestParam(required = false) String product,
                                       @RequestParam(required = false) String region, @RequestParam(required = false) String officer,
                                       @RequestParam(required = false) String payment, @RequestParam(required = false) String transport,
                                       @RequestParam(required = false) String paid, @RequestParam(required = false) UUID customerId,
                                       @RequestParam(required = false) Integer hour) {
        return plain(register.summary(new SalesRegister.Filter(from, to, q, product, region, officer, payment, transport, paid, customerId, hour, null)));
    }

    @Operation(summary = "The sales list as a PDF (format=pdf, first 3,000 rows with totals for all), CSV or spreadsheet (up to 50,000 rows)")
    @GetMapping("/export")
    public ResponseEntity<byte[]> salesRegisterExport(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) String q, @RequestParam(required = false) String product,
                                         @RequestParam(required = false) String region, @RequestParam(required = false) String officer,
                                         @RequestParam(required = false) String payment, @RequestParam(required = false) String transport,
                                         @RequestParam(required = false) String paid, @RequestParam(required = false) UUID customerId,
                                         @RequestParam(required = false) Integer hour,
                                         @RequestParam(defaultValue = "xlsx") String format) {
        boolean csv = "csv".equalsIgnoreCase(format);
        SalesRegister.Filter f = new SalesRegister.Filter(from, to, q, product, region, officer, payment, transport, paid, customerId, hour, null);
        LocalDate a = from == null ? clock.today() : from;
        LocalDate b = to == null ? a : to;
        if ("pdf".equalsIgnoreCase(format)) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename("sales-" + a + (a.equals(b) ? "" : "-to-" + b) + ".pdf").build().toString())
                    .body(register.exportPdf(f));
        }
        return ResponseEntity.ok()
                .contentType(csv ? MediaType.parseMediaType("text/csv; charset=utf-8")
                        : MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("sales-" + a + (a.equals(b) ? "" : "-to-" + b) + (csv ? ".csv" : ".xlsx")).build().toString())
                .body(register.export(f, csv));
    }

    @Operation(summary = "One sale: its lines, its journey from order to payment, and its documents")
    @GetMapping("/{id}")
    public Map<String, Object> salesRegisterSale(@PathVariable UUID id) {
        return plain(register.sale(id));
    }

    @Operation(summary = "The sale's tax invoice PDF")
    @GetMapping("/{id}/invoice.pdf")
    public ResponseEntity<byte[]> salesRegisterInvoicePdf(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean download) {
        byte[] pdf = register.invoicePdf(id).orElseThrow(() -> NotFoundException.of("Invoice PDF", id));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                        .filename(register.invoiceNo(id) + ".pdf").build().toString())
                .body(pdf);
    }

    /** Database dates leave as plain days (2026-12-24), not as midnight timestamps, so pages read them as the day they are. */
    @SuppressWarnings("unchecked")
    static <T> T plain(T value) {
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new java.util.LinkedHashMap<>();
            map.forEach((k, v) -> out.put(k, plain(v)));
            return (T) out;
        }
        if (value instanceof java.util.List<?> list) {
            return (T) list.stream().map(SalesRegisterController::plain).collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        }
        if (value instanceof java.sql.Date d) return (T) d.toLocalDate();
        return value;
    }
}
