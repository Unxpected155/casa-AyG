package com.casaayg.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** V38: cambio de moneda, pagos fijos atrasados y cuadrar con el banco. */
@SuppressWarnings("unchecked")
class MoneyRulesTest extends MoneyAuditSupport {

    private static final String SERVICIOS = "Servicios (luz, agua, internet)";

    private List<Map<String, Object>> rows(TestData.AppUser u, String url) throws Exception {
        return JSON.readValue(must(call(u, get(url), null)).body(), List.class);
    }

    private static String period(YearMonth m) {
        return "?year=" + m.getYear() + "&month=" + m.getMonthValue();
    }

    // --- 1. Cambio de moneda ---------------------------------------------------------------

    private R exchange(UUID from, UUID to, String out, String in) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("from", from.toString(), "to", to.toString(), "date", T.toString(),
            "amount", out));
        if (in != null) {
            body.put("toAmount", in);
        }
        return call(a, post(sp(s) + "/transfers"), body);
    }

    @Test
    void cambiarDolaresGuardaLoQueSalioYLoQueEntroSinSerGastoNiIngreso() throws Exception {
        UUID usd = place(s, "Dólares", "BANCO", "USD", "100", T, null, false);
        BigDecimal before = bal(s, cta);
        R done = must(exchange(usd, cta, "40", "20123.45"));
        assertThat(done.m()).containsEntry("currency", "USD").containsEntry("toCurrency", "CRC");
        assertThat(n(done.m().get("toAmount"))).isEqualByComparingTo("20123.45");
        assertThat(bal(s, usd)).isEqualByComparingTo("60");
        assertThat(bal(s, cta).subtract(before)).isEqualByComparingTo("20123.45");
        assertThat(total(summary(M), "income")).isZero();
        assertThat(total(summary(M), "expenses")).isZero();

        // Borrarlo devuelve los dos lados.
        must(call(a, delete(sp(s) + "/transfers/" + done.m().get("id")), null));
        assertThat(bal(s, usd)).isEqualByComparingTo("100");
        assertThat(bal(s, cta)).isEqualByComparingTo(before);
    }

    @Test
    void unCambioNecesitaLosDosMontosYLaMismaMonedaSoloUno() throws Exception {
        UUID usd = place(s, "Dólares", "BANCO", "USD", "100", T, null, false);
        UUID otra = place(s, "Otra", "BANCO", "CRC", "0", T, null, false);
        assertThat(exchange(usd, cta, "40", null).st()).isEqualTo(409);
        assertThat(exchange(usd, cta, "40", "0").st()).isEqualTo(400);
        assertThat(exchange(cta, otra, "40", "40").st()).isEqualTo(400);
        // La base tampoco deja, aunque la app se equivocara.
        try (Connection su = asSuperuser()) {
            assertThatThrownBy(() -> {
                try (var ps = su.prepareStatement("INSERT INTO casaayg.transfer (space_id, created_by, from_place, to_place, "
                        + "tx_date, amount) VALUES (?, ?, ?, ?, current_date, 1)")) {
                    ps.setObject(1, s);
                    ps.setObject(2, a.id());
                    ps.setObject(3, usd);
                    ps.setObject(4, cta);
                    ps.executeUpdate();
                }
            }).isInstanceOf(SQLException.class);
        }
    }

    @Test
    void ahorrarEnDolaresRestaLosColonesQueSalieron() throws Exception {
        UUID ahorro = place(s, "Ahorro en dólares", "BANCO", "USD", "0", T, null, true);
        tx(s, "Salario", "300000", cta, T);
        must(exchange(cta, ahorro, "52000", "100"));
        assertThat(bal(s, ahorro)).isEqualByComparingTo("100");
        assertThat(total(summary(M), "saved")).isEqualByComparingTo("52000");
        assertThat(left()).isEqualByComparingTo("248000");
        // Y al volver, suman los que entraron.
        must(exchange(ahorro, cta, "50", "25000"));
        assertThat(total(summary(M), "saved")).isEqualByComparingTo("27000");
    }

    // --- 2. Pagos fijos atrasados ------------------------------------------------------------

    private UUID fixed(String name, Integer day, String amount) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", name, "categoryId", cat(s, SERVICIOS).toString(),
            "currency", "CRC", "notifyDaysBefore", 0, "expectedAmount", amount));
        if (day != null) {
            body.put("dueDay", day);
        }
        return uuid(must(call(a, post(sp(s) + "/recurring"), body)).m().get("id"));
    }

    private void since(UUID recurring, YearMonth month) throws Exception {
        try (Connection su = asSuperuser(); var ps = su.prepareStatement(
                "UPDATE casaayg.recurring_payment SET overdue_from = ? WHERE id = ?")) {
            ps.setObject(1, month.atDay(1));
            ps.setObject(2, recurring);
            ps.executeUpdate();
        }
    }

    private List<String> overdue() throws Exception {
        return rows(a, sp(s) + "/recurring/overdue").stream().map(o -> o.get("name") + " " + o.get("month")).toList();
    }

    private Object paidThisMonth(UUID recurring) throws Exception {
        return rows(a, sp(s) + "/recurring" + period(M)).stream().filter(r -> recurring.toString().equals(r.get("id")))
            .findFirst().orElseThrow().get("paidTransactionId");
    }

    @Test
    void unPagoFijoSinPagarPasaComoAtrasadoYSeRestaUnaVezPorMes() throws Exception {
        UUID luz = fixed("Luz", 31, "20000");
        assertThat(overdue()).as("recién creado no debe meses").isEmpty();
        BigDecimal before = leftover();

        since(luz, M.minusMonths(2));
        assertThat(overdue()).containsExactly("Luz " + M.minusMonths(2).atDay(1), "Luz " + M.minusMonths(1).atDay(1));
        assertThat(before.subtract(leftover())).isEqualByComparingTo("40000");
        assertThat(n(((Map<String, Object>) health().get("money")).get("overdue"))).isEqualByComparingTo("40000");

        // Pagar el más viejo hoy: ese queda al día, los demás siguen, y lo que sobra no brinca.
        BigDecimal owing = leftover();
        UUID pago = tx(s, SERVICIOS, "20000", cta, T, "recurringId", luz.toString(),
            "recurringMonth", M.minusMonths(2).atDay(1).toString());
        assertThat(overdue()).containsExactly("Luz " + M.minusMonths(1).atDay(1));
        assertThat(paidThisMonth(luz)).as("el de este mes sigue pendiente").isNull();
        assertThat(leftover()).isEqualByComparingTo(owing);

        // Corregirle el monto no cambia qué mes paga; soltarlo lo devuelve a atrasado.
        must(call(a, put(sp(s) + "/transactions/" + pago), txb(s, SERVICIOS, "21000", cta, T)));
        assertThat(overdue()).hasSize(1);
        Map<String, Object> none = new HashMap<>();
        none.put("recurringId", null);
        must(call(a, put(sp(s) + "/transactions/" + pago + "/recurring"), none));
        assertThat(overdue()).hasSize(2);

        // Sin decir el mes, paga el mes del gasto (como siempre).
        must(call(a, put(sp(s) + "/transactions/" + pago + "/recurring"), Map.of("recurringId", luz.toString())));
        assertThat(paidThisMonth(luz)).isEqualTo(pago.toString());
        assertThat(overdue()).hasSize(2);
    }

    @Test
    void quitarUnAtrasadoSoloQuitaEseMes() throws Exception {
        UUID gas = fixed("Gas", null, "8000"); // sin día fijo también puede quedar atrasado
        BigDecimal before = leftover();
        since(gas, M.minusMonths(2));
        YearMonth old = M.minusMonths(2);
        Map<String, Object> month = Map.of("year", old.getYear(), "month", old.getMonthValue());
        must(call(a, post(sp(s) + "/recurring/" + gas + "/skip"), month));
        assertThat(overdue()).containsExactly("Gas " + M.minusMonths(1).atDay(1));
        assertThat(before.subtract(leftover())).isEqualByComparingTo("8000");
        assertThat(call(a, post(sp(s) + "/recurring/" + gas + "/skip"), month).st()).isEqualTo(409);
        // El de este mes no se quita por aquí.
        assertThat(call(a, post(sp(s) + "/recurring/" + gas + "/skip"),
            Map.of("year", M.getYear(), "month", M.getMonthValue())).st()).isEqualTo(409);
        // Beto no ve ni toca lo de Ana.
        assertThat(call(b, get(sp(s) + "/recurring/overdue"), null).st()).isEqualTo(404);
        assertThat(call(b, post(sp(s) + "/recurring/" + gas + "/skip"), month).st()).isEqualTo(404);
    }

    @Test
    void pausarYReanudarNoCobraLosMesesEnPausa() throws Exception {
        UUID gym = fixed("Gimnasio", 31, "15000");
        since(gym, M.minusMonths(3));
        Map<String, Object> body = new HashMap<>(Map.of("name", "Gimnasio", "categoryId", cat(s, SERVICIOS).toString(),
            "currency", "CRC", "notifyDaysBefore", 0, "expectedAmount", "15000", "dueDay", 31, "active", false));
        must(call(a, put(sp(s) + "/recurring/" + gym), body));
        assertThat(overdue()).isEmpty();
        body.put("active", true);
        must(call(a, put(sp(s) + "/recurring/" + gym), body));
        assertThat(overdue()).isEmpty();
    }

    // --- 3. Cuadrar con el banco -------------------------------------------------------------

    private R reconcile(TestData.AppUser u, UUID space, UUID place, String balance) throws Exception {
        return call(u, post(sp(space) + "/places/" + place + "/reconcile"), Map.of("balance", balance));
    }

    @Test
    void elAjusteCuadraElSaldoSinSerGastoNiIngreso() throws Exception {
        UUID bco = place(s, "BCO", "BANCO", "CRC", "100000", T, null, false);
        BigDecimal before = leftover();
        R down = must(reconcile(a, s, bco, "97500.50"));
        assertThat(n(down.m().get("amount"))).isEqualByComparingTo("-2499.50");
        assertThat(bal(s, bco)).isEqualByComparingTo("97500.50");
        assertThat(leftover().subtract(before)).isEqualByComparingTo("-2499.50");
        assertThat(total(summary(M), "income")).isZero();
        assertThat(total(summary(M), "expenses")).isZero();
        assertThat(reconcile(a, s, bco, "97500.50").st()).as("ya cuadra").isEqualTo(409);
        assertThat(rows(a, sp(s) + "/adjustments" + period(M))).hasSize(1);

        assertThat(reconcile(b, s, bco, "1").st()).isEqualTo(404);
        assertThat(call(b, get(sp(s) + "/adjustments" + period(M)), null).st()).isEqualTo(404);
        assertThat(call(b, delete(sp(s) + "/adjustments/" + down.m().get("id")), null).st()).isEqualTo(404);
        must(call(a, delete(sp(s) + "/adjustments/" + down.m().get("id")), null));
        assertThat(bal(s, bco)).isEqualByComparingTo("100000");
    }

    @Test
    void unaCuentaConSobresSeComparaConElTotalDelBanco() throws Exception {
        UUID bco = place(s, "BCO", "BANCO", "CRC", "100000", T, null, false);
        UUID sobre = place(s, "Comida", "SOBRE", "CRC", "30000", T, bco, false);
        must(reconcile(a, s, bco, "131000"));
        assertThat(bal(s, bco)).isEqualByComparingTo("101000");
        assertThat(bal(s, sobre)).isEqualByComparingTo("30000");
    }

    @Test
    void ajustarUnApartadoNoCambiaLoQueQuedaDelMes() throws Exception {
        UUID sobre = place(s, "Marchamo", "SOBRE", "CRC", "0", T, null, false);
        must(call(a, post(sp(s) + "/earmarks"), Map.of("placeId", sobre.toString(), "categoryId", cat(s, "Transporte").toString(),
            "dueDate", M.plusMonths(3).atDay(10).toString(), "strict", true)));
        must(move(s, cta, sobre, "50000", T));
        BigDecimal before = left();
        must(reconcile(a, s, sobre, "45000"));
        assertThat(left()).isEqualByComparingTo(before);
    }

    @Test
    void enLaCasaQuedaQuienBorroElAjusteYSeExporta() throws Exception {
        UUID casa = family();
        UUID cuenta = place(casa, "Conjunta", "BANCO", "CRC", "1000", T, null, false);
        Object id = must(reconcile(a, casa, cuenta, "1500")).m().get("id");
        Map<String, Object> export = must(call(a, get(sp(casa) + "/export"), null)).m();
        assertThat((List<Map<String, Object>>) export.get("adjustments")).hasSize(1);
        assertThat(export).containsKey("recurringSkips");
        must(call(b, delete(sp(casa) + "/adjustments/" + id), null));
        Map<String, Object> change = rows(a, sp(casa) + "/changes?limit=5").get(0);
        assertThat(change).containsEntry("entity", "AJUSTE").containsEntry("action", "BORRO");
        assertThat(change.get("before").toString()).contains("Ajuste de Conjunta");
    }

    @Test
    void laBaseNoDejaQueBetoEscribaEnLoDeAna() throws Exception {
        UUID luz = fixed("Luz", 31, "20000");
        try (Connection app = asApp()) {
            app.setAutoCommit(false);
            for (String sql : List.of(
                    "INSERT INTO casaayg.place_adjustment (space_id, created_by, place_id, tx_date, amount) VALUES ('"
                        + s + "', '" + b.id() + "', '" + cta + "', current_date, 5)",
                    "INSERT INTO casaayg.recurring_skip (space_id, created_by, recurring_id, month) VALUES ('"
                        + s + "', '" + b.id() + "', '" + luz + "', DATE '" + LocalDate.of(2026, 1, 1) + "')")) {
                TestData.actAs(app, b.id());
                assertThatThrownBy(() -> {
                    try (var st = app.createStatement()) {
                        st.executeUpdate(sql);
                    }
                }).hasMessageContaining("row-level security");
                app.rollback();
            }
        }
    }
}
