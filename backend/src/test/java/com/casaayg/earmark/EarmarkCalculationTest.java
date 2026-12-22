package com.casaayg.earmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.casaayg.domain.Money;
import com.casaayg.earmark.EarmarkService.EarmarkView;
import com.casaayg.earmark.EarmarkService.Repeat;
import com.casaayg.earmark.EarmarkService.RepeatUnit;
import com.casaayg.earmark.EarmarkService.Row;

/** La recomendación del mes y la fecha de la siguiente repetición (PRODUCT.md «Apartados»). */
class EarmarkCalculationTest {

    static final YearMonth DIC = YearMonth.of(2026, 12);

    @Test
    void cuarentaMilEnCuatroMesesSonDiezMilAlMes() {
        EarmarkView e = one(row(true, LocalDate.of(2027, 4, 15), "40000", "0", "0"), "100000");
        assertThat(e.needThisMonth()).isEqualByComparingTo("10000");
        assertThat(e.recommended()).isEqualByComparingTo("10000");
        assertThat(e.notEnough()).isFalse();
    }

    @Test
    void siYaSeApartoAlgoEsteMesSoloFaltaElResto() {
        EarmarkView e = one(row(true, LocalDate.of(2027, 4, 15), "40000", "4000", "4000"), "100000");
        assertThat(e.needThisMonth()).isEqualByComparingTo("6000");
    }

    @Test
    void siLaFechaEsEsteMesTocaTodoLoQueFalta() {
        EarmarkView e = one(row(true, LocalDate.of(2026, 12, 20), "8000", "0", "0"), "100000");
        assertThat(e.needThisMonth()).isEqualByComparingTo("8000");
    }

    @Test
    void siNoAlcanzaNoSeRecomiendaNada() {
        EarmarkView e = one(row(true, LocalDate.of(2027, 4, 15), "40000", "0", "0"), "6000");
        assertThat(e.recommended()).isNull();
        assertThat(e.notEnough()).isTrue();
    }

    @Test
    void losEstrictosVanPrimero() {
        Row flexible = row(false, LocalDate.of(2027, 1, 5), "10000", "0", "0");
        Row strict = row(true, LocalDate.of(2027, 3, 5), "30000", "0", "0");
        List<EarmarkView> out = EarmarkService.recommend(List.of(flexible, strict), DIC, new BigDecimal("12000"), null);
        assertThat(out.get(0).recommended()).isNull();           // el flexible, aunque vence antes
        assertThat(out.get(1).recommended()).isEqualByComparingTo("10000");
    }

    @Test
    void sinMetaNoHayRecomendacion() {
        EarmarkView e = one(row(true, LocalDate.of(2027, 4, 15), null, "0", "0"), "100000");
        assertThat(e.needThisMonth()).isNull();
        assertThat(e.recommended()).isNull();
    }

    @Test
    void siguientesFechas() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        assertThat(EarmarkService.nextDate(LocalDate.of(2026, 12, 1),
            new Repeat(RepeatUnit.SEMANAS, 2, null), today)).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(EarmarkService.nextDate(LocalDate.of(2026, 12, 15),
            new Repeat(RepeatUnit.MESES, 12, null), today)).isEqualTo(LocalDate.of(2027, 12, 15));
        assertThat(EarmarkService.nextDate(LocalDate.of(2027, 1, 31),
            new Repeat(RepeatUnit.MESES, 1, null), today)).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(EarmarkService.nextDate(LocalDate.of(2027, 1, 15),
            new Repeat(RepeatUnit.MESES_FIJOS, null, List.of(7, 1)), today)).isEqualTo(LocalDate.of(2027, 7, 15));
    }

    private static EarmarkView one(Row r, String leftover) {
        return EarmarkService.recommend(List.of(r), DIC, new BigDecimal(leftover), null).get(0);
    }

    private static Row row(boolean strict, LocalDate due, String target, String balance, String added) {
        return new Row(UUID.randomUUID(), UUID.randomUUID(), "Sobre", UUID.randomUUID(), Money.Currency.CRC,
            new BigDecimal(balance), UUID.randomUUID(), "Súper", due, target == null ? null : new BigDecimal(target),
            strict, null, null, null, new BigDecimal(added), BigDecimal.ZERO);
    }
}
