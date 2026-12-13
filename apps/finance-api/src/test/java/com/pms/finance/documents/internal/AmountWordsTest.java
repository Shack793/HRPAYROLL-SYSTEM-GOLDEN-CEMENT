package com.pms.finance.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class AmountWordsTest {

    private final AmountWords words = new AmountWords();

    @Test
    void cediAmountsReadTheWayAGhanaianReceiptWritesThem() {
        assertThat(words.ghs(new BigDecimal("150060.00"))).isEqualTo("One hundred and fifty thousand and sixty Ghana cedis only");
        assertThat(words.ghs(new BigDecimal("75180.50"))).isEqualTo("Seventy-five thousand, one hundred and eighty Ghana cedis, fifty pesewas");
        assertThat(words.ghs(new BigDecimal("1200"))).isEqualTo("One thousand, two hundred Ghana cedis only");
        assertThat(words.ghs(new BigDecimal("2000005"))).isEqualTo("Two million and five Ghana cedis only");
        assertThat(words.ghs(new BigDecimal("1"))).isEqualTo("One Ghana cedi only");
        assertThat(words.ghs(new BigDecimal("0.01"))).isEqualTo("One pesewa");
        assertThat(words.ghs(BigDecimal.ZERO)).isEqualTo("Zero Ghana cedis only");
        assertThat(words.ghs(new BigDecimal("12530.00"))).isEqualTo("Twelve thousand, five hundred and thirty Ghana cedis only");
        assertThat(words.ghs(null)).isNull();
    }
}
