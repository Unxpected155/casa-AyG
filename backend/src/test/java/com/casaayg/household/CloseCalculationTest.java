package com.casaayg.household;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.YearMonth;

import org.junit.jupiter.api.Test;

/** El bono es un % de lo que queda DESPUÉS de gastos y ahorros (decisión de la pareja). */
class CloseCalculationTest {

    @Test
    void loAhorradoSaleAntesDelBono() {
        HouseholdService.ClosePreview p = HouseholdService.calculate(YearMonth.of(2026, 9),
            new BigDecimal("1000000"), new BigDecimal("300000"), new BigDecimal("200000"), BigDecimal.ZERO,
            new BigDecimal("30000"), new BigDecimal("2.5"), 2, null);
        assertThat(p.surplus()).isEqualByComparingTo("500000");
        assertThat(p.bonus()).isEqualByComparingTo("12500");
        assertThat(p.perPerson()).isEqualByComparingTo("42500");
    }

    @Test
    void loApartadoParaOtroMesNoSeReparteYLoQueVieneSi() {
        // Diciembre: entró 1 000 000, se gastó 300 000 y se apartaron 80 000 para enero.
        HouseholdService.ClosePreview dic = HouseholdService.calculate(YearMonth.of(2026, 12),
            new BigDecimal("1000000"), new BigDecimal("300000"), BigDecimal.ZERO, new BigDecimal("80000"),
            BigDecimal.ZERO, new BigDecimal("2"), 2, null);
        assertThat(dic.surplus()).isEqualByComparingTo("620000");
        // Enero: entró 30 000, se gastó 110 000 y vinieron 80 000 de diciembre: no sobró ni faltó.
        HouseholdService.ClosePreview ene = HouseholdService.calculate(YearMonth.of(2027, 1),
            new BigDecimal("30000"), new BigDecimal("110000"), BigDecimal.ZERO, new BigDecimal("-80000"),
            BigDecimal.ZERO, new BigDecimal("2"), 2, null);
        assertThat(ene.surplus()).isEqualByComparingTo("0");
    }
}
