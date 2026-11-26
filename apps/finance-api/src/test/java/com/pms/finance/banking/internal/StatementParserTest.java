package com.pms.finance.banking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.error.BusinessRuleException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StatementParserTest {

    @Test
    void readsCreditAndDebitColumnsByTheirHeadings() {
        String csv = """
                Account statement for 0001
                Value Date,Narration,Reference,Debit,Credit,Balance
                23/11/2026,"TRF FROM KUMASI BUILDING SUPPLIES, INV-2026-000123",FT2611230001,,"12,450.00",1000
                23/11/2026,BANK CHARGES,,245.50,,754.50
                24-Nov-2026,MOMO SETTLEMENT,STL1,,8420,
                """;
        List<StatementParser.Line> lines = StatementParser.parse("s.csv", csv.getBytes(StandardCharsets.UTF_8), Map.of());
        assertThat(lines).hasSize(3);
        assertThat(lines.getFirst().description()).contains("INV-2026-000123");
        assertThat(lines.getFirst().amount()).isEqualByComparingTo("12450.00");
        assertThat(lines.getFirst().direction()).isEqualTo("IN");
        assertThat(lines.get(1).direction()).isEqualTo("OUT");
        assertThat(lines.get(2).date()).isEqualTo(LocalDate.of(2026, 11, 24));
    }

    @Test
    void understandsSignedAmountsAndBracketedNegatives() {
        assertThat(StatementParser.amount("(1,234.50)")).isEqualByComparingTo("-1234.50");
        assertThat(StatementParser.amount("GHS 980.00")).isEqualByComparingTo("980.00");
        assertThat(StatementParser.amount("75.00 DR")).isEqualByComparingTo("-75.00");
        assertThat(StatementParser.amount("")).isNull();
    }

    @Test
    void semicolonSeparatedFilesWork() {
        String csv = "Date;Description;Amount\n2026-11-02;Deposit;500\n2026-11-03;Fee;-12\n";
        List<StatementParser.Line> lines = StatementParser.parse("x.csv", csv.getBytes(StandardCharsets.UTF_8), Map.of());
        assertThat(lines).extracting(StatementParser.Line::direction).containsExactly("IN", "OUT");
    }

    @Test
    void saysWhatIsMissing() {
        assertThatThrownBy(() -> StatementParser.parse("x.csv", "Name,Note\na,b\n".getBytes(StandardCharsets.UTF_8), Map.of()))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("date and amount");
    }
}
