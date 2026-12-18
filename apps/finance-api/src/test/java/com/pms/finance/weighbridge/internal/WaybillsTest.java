package com.pms.finance.weighbridge.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class WaybillsTest {
    @Test
    void theNetIsSpelledDigitByDigitAsOnAWeighbridgeTicket() {
        assertThat(Waybills.digitsInWords(new BigDecimal("12560.0"))).isEqualTo("ONE TWO FIVE SIX ZERO KILOGRAMS");
        assertThat(Waybills.digitsInWords(new BigDecimal("30000"))).isEqualTo("THREE ZERO ZERO ZERO ZERO KILOGRAMS");
        assertThat(Waybills.digitsInWords(new BigDecimal("904.6"))).as("whole kilograms").isEqualTo("NINE ZERO FIVE KILOGRAMS");
    }

    @Test
    void weightsAndTimesReadAsPeopleSayThem() {
        assertThat(Waybills.kg(new BigDecimal("18680.0"))).isEqualTo("18,680");
        assertThat(Waybills.duration(Duration.ofSeconds(40))).isEqualTo("under a minute");
        assertThat(Waybills.duration(Duration.ofMinutes(106))).isEqualTo("1 h 46 min");
        assertThat(Waybills.duration(Duration.ofMinutes(120))).isEqualTo("2 h");
        assertThat(Waybills.duration(Duration.ofMinutes(3 * 1440 + 185))).isEqualTo("3 days 3 h");
    }
}
