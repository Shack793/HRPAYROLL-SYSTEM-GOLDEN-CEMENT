package com.pms.finance.ledger.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.ledger.internal.LedgerAdminService.Account;
import com.pms.finance.ledger.internal.LedgerAdminService.AccountInput;
import com.pms.finance.ledger.internal.LedgerAdminService.Checklist;
import com.pms.finance.ledger.internal.LedgerAdminService.FxRate;
import com.pms.finance.ledger.internal.LedgerAdminService.ManualJournal;
import com.pms.finance.ledger.internal.LedgerAdminService.ManualJournalInput;
import com.pms.finance.ledger.internal.LedgerAdminService.Period;
import com.pms.finance.ledger.internal.LedgerQueries.AccountActivity;
import com.pms.finance.ledger.internal.LedgerQueries.EntryDetail;
import com.pms.finance.ledger.internal.LedgerQueries.EntrySummary;
import com.pms.finance.ledger.internal.LedgerQueries.TrialBalance;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.PageResult;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Ledger")
@RestController
@RequestMapping("/api/v1/ledger")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class LedgerController {

    private final LedgerAdminService admin;
    private final LedgerQueries queries;
    private final FinanceClock clock;

    public LedgerController(LedgerAdminService admin, LedgerQueries queries, FinanceClock clock) {
        this.admin = admin;
        this.queries = queries;
        this.clock = clock;
    }

    @GetMapping("/accounts")
    public List<Account> accounts(@RequestParam(defaultValue = "true") boolean balances) {
        return admin.accounts(balances);
    }

    @PostMapping("/accounts")
    @PreAuthorize("hasAuthority('PERM_LEDGER_ADMIN')")
    public Account createAccount(@RequestBody AccountInput in) {
        return admin.saveAccount(null, in, true);
    }

    @PatchMapping("/accounts/{code}")
    @PreAuthorize("hasAuthority('PERM_LEDGER_ADMIN')")
    public Account updateAccount(@PathVariable String code, @RequestBody AccountInput in) {
        return admin.saveAccount(code, in, false);
    }

    @GetMapping("/accounts/{code}/activity")
    public AccountActivity activity(@PathVariable String code,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate t = to != null ? to : clock.today();
        return queries.activity(code, from != null ? from : t.withDayOfMonth(1), t);
    }

    @GetMapping("/entries")
    public PageResult<EntrySummary> entries(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                            @RequestParam(required = false) String account,
                                            @RequestParam(required = false) String sourceType,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer size) {
        return queries.entries(from, to, account, sourceType, q, page, size);
    }

    @GetMapping("/entries/{id}")
    public EntryDetail entry(@PathVariable UUID id) {
        return queries.entry(id);
    }

    @GetMapping("/entries/by-source/{sourceId}")
    public List<EntrySummary> bySource(@PathVariable UUID sourceId) {
        return queries.forSource(null, sourceId);
    }

    @GetMapping("/trial-balance")
    public TrialBalance trialBalance(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asAt) {
        return queries.trialBalance(asAt != null ? asAt : clock.today());
    }

    @GetMapping("/periods")
    public List<Period> periods() {
        return admin.periods();
    }

    @GetMapping("/periods/{period}/checklist")
    public Checklist checklist(@PathVariable String period) {
        return admin.checklist(period);
    }

    @PostMapping("/periods/{period}/soft-close")
    @PreAuthorize("hasAuthority('PERM_PERIOD_CLOSE')")
    public Period softClose(@PathVariable String period) {
        return admin.softClose(period);
    }

    @PostMapping("/periods/{period}/close")
    @PreAuthorize("hasAuthority('PERM_PERIOD_CLOSE')")
    public Period close(@PathVariable String period, @RequestBody(required = false) Map<String, String> body) {
        return admin.close(period, body == null ? null : body.get("note"));
    }

    @PostMapping("/periods/{period}/reopen")
    @PreAuthorize("hasAuthority('PERM_PERIOD_CLOSE')")
    public ApprovalsApi.Ticket reopen(@PathVariable String period, @RequestBody Map<String, String> body) {
        return admin.requestReopen(period, body.get("reason"));
    }

    @GetMapping("/manual-journals")
    public List<ManualJournal> manualJournals() {
        return admin.manualJournals();
    }

    @GetMapping("/manual-journals/{id}")
    public ManualJournal manualJournal(@PathVariable UUID id) {
        return admin.manualJournal(id);
    }

    @PostMapping("/manual-journals")
    @PreAuthorize("hasAuthority('PERM_MANUAL_JOURNAL')")
    public ManualJournal requestManualJournal(@RequestBody ManualJournalInput in) {
        return admin.requestManualJournal(in);
    }

    @GetMapping("/fx-rates")
    public List<FxRate> rates(@RequestParam(required = false) String currency) {
        return admin.rates(currency);
    }

    @PostMapping("/fx-rates")
    @PreAuthorize("hasAuthority('PERM_LEDGER_ADMIN') or hasAuthority('PERM_PAYABLES_EDIT')")
    public FxRate saveRate(@RequestBody RateInput in) {
        return admin.saveRate(in.currency(), in.rateDate() != null ? in.rateDate() : clock.today(), in.rate(), in.source());
    }

    public record RateInput(String currency, LocalDate rateDate, BigDecimal rate, String source) {
    }
}
