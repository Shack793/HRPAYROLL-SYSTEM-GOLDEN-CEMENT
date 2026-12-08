package com.pms.finance.ledger;

import com.pms.finance.platform.Amounts;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One journal entry to post. {@code account} on a line is either an account code ("1100") or an
 * {@link AccountPurpose} ("receivables"). Zero lines are dropped; debits must equal credits.
 */
public record JournalRequest(LocalDate date, String sourceType, UUID sourceId, String sourceNo, String memo,
                             List<JournalLine> lines, UUID reversalOf) {

    public record JournalLine(String account, BigDecimal debit, BigDecimal credit, UUID customerId, UUID supplierId,
                       String sku, String costCentre, String memo, String txnCurrency, BigDecimal txnAmount,
                       BigDecimal fxRate) {
    }

    public static Builder on(LocalDate date) {
        return new Builder(date);
    }

    public static final class Builder {

        private final LocalDate date;
        private String sourceType = "manual";
        private UUID sourceId;
        private String sourceNo;
        private String memo;
        private UUID reversalOf;
        private final List<JournalLine> lines = new ArrayList<>();

        private Builder(LocalDate date) {
            this.date = date;
        }

        public Builder source(String type, UUID id, String no) {
            this.sourceType = type;
            this.sourceId = id;
            this.sourceNo = no;
            return this;
        }

        public Builder memo(String memo) {
            this.memo = memo;
            return this;
        }

        public Builder reversalOf(UUID entryId) {
            this.reversalOf = entryId;
            return this;
        }

        public Builder debit(String account, BigDecimal amount) {
            lines.add(new JournalLine(account, Amounts.money(amount), Amounts.ZERO, null, null, null, null, null, null, null, null));
            return this;
        }

        public Builder credit(String account, BigDecimal amount) {
            lines.add(new JournalLine(account, Amounts.ZERO, Amounts.money(amount), null, null, null, null, null, null, null, null));
            return this;
        }

        /** Adds a line whose side follows the sign: positive debits, negative credits. */
        public Builder signed(String account, BigDecimal amount) {
            return amount.signum() >= 0 ? debit(account, amount) : credit(account, amount.negate());
        }

        public Builder line(JournalLine line) {
            lines.add(line);
            return this;
        }

        public Builder customer(UUID customerId) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), customerId, l.supplierId(), l.sku(),
                    l.costCentre(), l.memo(), l.txnCurrency(), l.txnAmount(), l.fxRate()));
        }

        public Builder supplier(UUID supplierId) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), l.customerId(), supplierId, l.sku(),
                    l.costCentre(), l.memo(), l.txnCurrency(), l.txnAmount(), l.fxRate()));
        }

        public Builder sku(String sku) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), l.customerId(), l.supplierId(), sku,
                    l.costCentre(), l.memo(), l.txnCurrency(), l.txnAmount(), l.fxRate()));
        }

        public Builder costCentre(String costCentre) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), l.customerId(), l.supplierId(), l.sku(),
                    costCentre, l.memo(), l.txnCurrency(), l.txnAmount(), l.fxRate()));
        }

        public Builder lineMemo(String memo) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), l.customerId(), l.supplierId(), l.sku(),
                    l.costCentre(), memo, l.txnCurrency(), l.txnAmount(), l.fxRate()));
        }

        public Builder foreign(String currency, BigDecimal amount, BigDecimal rate) {
            return amendLast(l -> new JournalLine(l.account(), l.debit(), l.credit(), l.customerId(), l.supplierId(), l.sku(),
                    l.costCentre(), l.memo(), currency, amount, rate));
        }

        private Builder amendLast(java.util.function.UnaryOperator<JournalLine> fn) {
            if (lines.isEmpty()) {
                throw new IllegalStateException("Add a line first");
            }
            lines.set(lines.size() - 1, fn.apply(lines.getLast()));
            return this;
        }

        public JournalRequest build() {
            return new JournalRequest(date, sourceType, sourceId, sourceNo, memo, List.copyOf(lines), reversalOf);
        }
    }
}
