package com.casaayg.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** V37: los mensajes que confundían en la auditoría del dinero (2026-12-22). */
@SuppressWarnings("unchecked")
class MoneyMessagesTest extends MoneyAuditSupport {

    @Autowired
    JdbcClient jdbc;

    /** Una deuda de ₡120 000 con cuota de ₡10 000, y sus abonos de los dos meses pasados. */
    private UUID debt(int installmentDay) throws Exception {
        Map<String, Object> d = new HashMap<>(Map.of("creditor", "Mamá", "concept", "Préstamo", "amount", "120000",
            "currency", "CRC", "borrowedOn", M.minusMonths(2).atDay(1).toString(),
            // 12 cuotas: dos meses pasados, este y nueve más.
            "dueDate", M.plusMonths(9).atEndOfMonth().toString(), "installment", "10000", "installmentDay", installmentDay));
        UUID id = uuid(must(call(a, post(sp(s) + "/debts"), d)).m().get("id"));
        tx(s, "Pago de deudas", "10000", cta, M.minusMonths(2).atDay(1), "debtId", id.toString());
        tx(s, "Pago de deudas", "10000", cta, M.minusMonths(1).atDay(1), "debtId", id.toString());
        return id;
    }

    private Map<String, Object> debtHealth() throws Exception {
        return ((List<Map<String, Object>>) ((Map<String, Object>) health().get("debts")).get("items")).get(0);
    }

    @Test
    void unaDeudaAlDiaNoSaleAtrasadaAntesDeQueVenzaLaCuota() throws Exception {
        UUID id = debt(31); // el último día del mes: hoy todavía no se pasó
        assertThat(n(debtHealth().get("monthlyAverage"))).isEqualByComparingTo("10000");
        assertThat(n(debtHealth().get("monthlyNeeded"))).isEqualByComparingTo("10000"); // 100 000 en 10 cuotas
        assertThat(debtHealth().get("status")).isEqualTo("A_TIEMPO");

        tx(s, "Pago de deudas", "10000", cta, T, "debtId", id.toString());
        assertThat(n(debtHealth().get("monthlyAverage"))).isEqualByComparingTo("10000");
        assertThat(n(debtHealth().get("monthlyNeeded"))).isEqualByComparingTo("10000"); // 90 000 en 9
        assertThat(debtHealth().get("status")).isEqualTo("A_TIEMPO");
    }

    @Test
    void unaCuotaQueYaSePasoSiSeNota() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(T.getDayOfMonth() > 1, "el día 1 ninguna cuota se ha pasado");
        debt(1);
        assertThat(n(debtHealth().get("monthlyAverage"))).isEqualByComparingTo("6666.67");
        assertThat(debtHealth().get("status")).isEqualTo("ATRASADA");
    }

    private UUID emergency() throws Exception {
        UUID fondo = place(s, "Fondo", "SOBRE", "CRC", "0", T, null, true);
        must(call(a, post(sp(s) + "/goals"), Map.of("name", "Fondo de emergencia", "kind", "EMERGENCIA",
            "emergencyMonths", 3, "currency", "CRC", "placeIds", List.of(fondo.toString()))));
        return fondo;
    }

    private Map<String, Object> goal() throws Exception {
        return ((List<Map<String, Object>>) JSON.readValue(must(call(a, get(sp(s) + "/goals"), null)).body(), List.class)).get(0);
    }

    @Test
    void elFondoDeEmergenciaUsaLosPagosFijosSiNoHayPresupuesto() throws Exception {
        emergency();
        must(call(a, post(sp(s) + "/recurring"), Map.of("name", "Alquiler", "categoryId", cat(s, "Supermercado").toString(),
            "currency", "CRC", "notifyDaysBefore", 0, "dueDay", 28, "expectedAmount", "200000")));
        assertThat(n(goal().get("target"))).isEqualByComparingTo("600000");
        // El presupuesto escrito en la misma categoría no se suma dos veces: cuenta el mayor.
        budget("Supermercado", "250000");
        assertThat(n(goal().get("target"))).isEqualByComparingTo("750000");
        // Un mes pasado con solo ingresos no deja la meta en cero.
        tx(s, "Salario", "500000", cta, M.minusMonths(1).atDay(1));
        assertThat(n(goal().get("target"))).isEqualByComparingTo("750000");
    }

    @Test
    void unFondoCompletoSigueSaliendoYSeVeCuandoSeUsa() throws Exception {
        UUID fondo = emergency();
        budget("Supermercado", "100000");
        tx(s, "Salario", "500000", cta, T);
        must(move(s, cta, fondo, "300000", T));
        must(call(a, put(sp(s) + "/goals/" + goal().get("id") + "/status"), Map.of("status", "CUMPLIDA")));
        Map<String, Object> e = (Map<String, Object>) health().get("emergency");
        assertThat(e).isNotNull();
        assertThat(n(e.get("monthsCovered"))).isEqualByComparingTo("3");
        must(move(s, fondo, cta, "100000", T));
        assertThat(n(((Map<String, Object>) health().get("emergency")).get("monthsCovered"))).isEqualByComparingTo("2");
        assertThat(n(goal().get("remaining"))).isEqualByComparingTo("100000");
    }

    @Test
    void laCuentaDeUnaMetaNoDejaDeSerDeAhorro() throws Exception {
        UUID fondo = emergency();
        Map<String, Object> change = new HashMap<>(Map.of("name", "Fondo", "openingBalance", "0", "openingDate", T.toString(),
            "archived", false, "savings", false));
        R refused = call(a, put(sp(s) + "/places/" + fondo), change);
        assertThat(refused.st()).isEqualTo(409);
        assertThat(refused.body()).contains("Fondo de emergencia");
        must(call(a, put(sp(s) + "/goals/" + goal().get("id") + "/status"), Map.of("status", "ARCHIVADA")));
        must(call(a, put(sp(s) + "/places/" + fondo), change));
    }

    private BigDecimal tithe(String currency) throws Exception {
        return ((List<Map<String, Object>>) health().get("tithe")).stream().filter(t -> currency.equals(t.get("currency")))
            .map(t -> n(t.get("pending"))).findFirst().orElse(null);
    }

    @Test
    void elDiezmoEnDolaresSePuedeDarEnColones() throws Exception {
        UUID usd = place(s, "Dólares", "BANCO", "USD", "0", M.minusMonths(1).atDay(1), null, false);
        // $1 000 → $100 por dar; ₡100 000 → ₡10 000 por dar. El tipo de cambio de la prueba es 500.
        tx(s, "Salario", "1000", usd, T, "currency", "USD", "tithe", true);
        tx(s, "Salario", "100000", cta, T, "tithe", true);
        BigDecimal rate = rate();
        tx(s, "Diezmo", "10000", cta, T); // solo cubre lo de colones
        assertThat(tithe("CRC")).isEqualByComparingTo("0");
        assertThat(tithe("USD")).isEqualByComparingTo("100");
        tx(s, "Diezmo", rate.multiply(new BigDecimal("60")).toPlainString(), cta, T); // $60 en colones
        assertThat(tithe("USD")).isEqualByComparingTo("40");
        tx(s, "Diezmo", "40", usd, T, "currency", "USD");
        assertThat(tithe("USD")).isEqualByComparingTo("0");
        assertThat(tithe("CRC")).isEqualByComparingTo("0");
    }

    @Test
    void elDiezmoSoloEnDolaresTambienSeCubreConColones() throws Exception {
        UUID usd = place(s, "Dólares", "BANCO", "USD", "0", M.minusMonths(1).atDay(1), null, false);
        tx(s, "Diezmo", "50000", cta, T.minusDays(1)); // antes del primer ingreso marcado: no cuenta
        tx(s, "Salario", "1000", usd, T, "currency", "USD", "tithe", true);
        assertThat(tithe("USD")).isEqualByComparingTo("100");
        tx(s, "Diezmo", rate().multiply(new BigDecimal("100")).toPlainString(), cta, T);
        assertThat(tithe("USD")).isEqualByComparingTo("0");
    }

    private BigDecimal rate() throws Exception {
        try (Connection su = asSuperuser(); var ps = su.prepareStatement("SELECT casaayg.usd_sell_rate(?)")) {
            ps.setObject(1, T);
            try (var rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1).setScale(2);
            }
        }
    }

    @Test
    void hoyEsElDeCostaRicaEnLaAppYEnLaBase() {
        assertThat(TimeZone.getDefault().getID()).isEqualTo("America/Costa_Rica");
        assertThat(jdbc.sql("SELECT current_setting('TimeZone')").query(String.class).single()).isEqualTo("America/Costa_Rica");
        assertThat(jdbc.sql("SELECT current_date").query(LocalDate.class).single()).isEqualTo(LocalDate.now());
    }
}
