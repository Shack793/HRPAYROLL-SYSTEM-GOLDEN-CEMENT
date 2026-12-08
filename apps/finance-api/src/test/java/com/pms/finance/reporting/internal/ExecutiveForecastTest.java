package com.pms.finance.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;

class ExecutiveForecastTest {
    @Test void delaysMoveOverdueCollectionsWithoutMovingSupplierObligations() {
        var today=LocalDate.of(2026,11,26);
        var in=List.<Map<String,Object>>of(Map.of("due",today.minusDays(10),"amount",new BigDecimal("200")),Map.of("due",today.plusDays(8),"amount",new BigDecimal("400")));
        var out=List.<Map<String,Object>>of(Map.of("due",today.minusDays(1),"amount",new BigDecimal("50")));
        var base=ExecutiveService.forecastWeeks(today,new BigDecimal("1000"),in,out,0,100);
        var delayed=ExecutiveService.forecastWeeks(today,new BigDecimal("1000"),in,out,7,50);
        assertThat(base).hasSize(13);
        assertThat(base.getFirst().get("closing")).isEqualTo(new BigDecimal("1150.00"));
        assertThat(delayed.getFirst().get("closing")).isEqualTo(new BigDecimal("950"));
        assertThat(delayed.get(1).get("inflow")).isEqualTo(new BigDecimal("100.00"));
        assertThat(delayed.get(2).get("inflow")).isEqualTo(new BigDecimal("200.00"));
        assertThat(delayed.getLast().get("closing")).isEqualTo(new BigDecimal("1250.00"));
    }
    @Test void receivablesOutsideTheHorizonAreNotInventedAsCash() {
        var today=LocalDate.of(2026,11,26);
        var rows=ExecutiveService.forecastWeeks(today,BigDecimal.ZERO,List.of(Map.of("due",today.plusDays(100),"amount",new BigDecimal("900"))),List.of(Map.of("due",today,"amount",new BigDecimal("100"))),30,100);
        assertThat(rows.getLast().get("closing")).isEqualTo(new BigDecimal("-100"));
    }
}
