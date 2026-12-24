package com.casaayg.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** V36: los números que no cuadraban en la auditoría del dinero (2026-12-22). */
@SuppressWarnings("unchecked")
class MoneyAuditTest extends MoneyAuditSupport {

    Map<String, Object> earmark(LocalDate due) throws Exception {
        return must(call(a, post(sp(s) + "/earmarks"), Map.of("name", "Marchamo", "parentId", cta.toString(),
            "categoryId", cat(s, "Transporte").toString(), "dueDate", due.toString(), "target", "100000", "strict", true))).m();
    }
    Map<String, Object> onlyEarmark() throws Exception {
        return ((List<Map<String, Object>>) must(call(a, get(sp(s) + "/earmarks"), null)).m().get("items")).get(0);
    }
    /** Un apartado juntado el mes pasado que vence este mes (la app solo crea desde hoy). */
    UUID carriedEarmark() throws Exception {
        UUID sobre = place(s, "Marchamo", "SOBRE", "CRC", "0", M.minusMonths(1).atDay(1), cta, false);
        tx(s, "Salario", "100000", cta, M.minusMonths(1).atDay(1));
        must(move(s, cta, sobre, "100000", M.minusMonths(1).atDay(2)));
        try (Connection su = asSuperuser(); var ps = su.prepareStatement("""
                INSERT INTO earmark (space_id, created_by, place_id, category_id, due_date, target, starts_on)
                VALUES (?, ?, ?, ?, ?, 100000, ?)""")) {
            ps.setObject(1, s);
            ps.setObject(2, a.id());
            ps.setObject(3, sobre);
            ps.setObject(4, cat(s, "Transporte"));
            ps.setObject(5, M.atEndOfMonth());
            ps.setObject(6, M.minusMonths(1).atDay(1));
            ps.executeUpdate();
        }
        return sobre;
    }

    @Test
    void loApartadoElMismoMesNoEsDineroExtraNiSeVuelveAPedirDespuesDeUsarlo() throws Exception {
        tx(s, "Salario", "500000", cta, T);
        UUID sobre = uuid(earmark(M.atEndOfMonth()).get("placeId"));
        assertThat(n(onlyEarmark().get("missing"))).isEqualByComparingTo("100000");
        must(move(s, cta, sobre, "100000", T));
        assertThat(left()).isEqualByComparingTo("500000");
        must(move(s, sobre, cta, "100000", T));
        tx(s, "Transporte", "80000", cta, T);
        assertThat(left()).isEqualByComparingTo("420000");

        Map<String, Object> e = onlyEarmark();
        assertThat(e.get("missing")).isNull();
        assertThat(e.get("recommended")).isNull();
        assertThat(n(e.get("needThisMonth"))).isEqualByComparingTo("0");
    }

    @Test
    void loDeMesesAnterioresSiSeSumaUnaSolaVez() throws Exception {
        UUID sobre = carriedEarmark();
        tx(s, "Salario", "500000", cta, T);
        assertThat(left()).isEqualByComparingTo("600000");
        must(move(s, sobre, cta, "100000", T));
        tx(s, "Transporte", "100000", cta, T);
        assertThat(left()).isEqualByComparingTo("500000");
    }

    @Test
    void dejarLoQueSobroParaLaProximaSeRestaUnaSolaVez() throws Exception {
        UUID sobre = carriedEarmark();
        tx(s, "Salario", "500000", cta, T);
        must(move(s, sobre, cta, "80000", T));
        tx(s, "Transporte", "80000", cta, T);
        assertThat(leftover()).isEqualByComparingTo("500000"); // 520 000 menos los 20 000 del marchamo
        LocalDate next = T.plusMonths(12);
        must(call(a, post(sp(s) + "/earmarks/" + onlyEarmark().get("id") + "/finish"),
            Map.of("action", "DEJAR", "nextDate", next.toString())));
        assertThat(leftover()).isEqualByComparingTo("500000");
        // Este mes: vinieron 100 000, se usaron 80 000 y 20 000 quedan apartados para el otro año.
        assertThat(n(summary(M).get("earmarkedInCrc"))).isEqualByComparingTo("100000");
        assertThat(n(summary(M).get("earmarkedOutCrc"))).isEqualByComparingTo("20000");
        assertThat(left()).isEqualByComparingTo("500000");
        assertThat(n(summary(YearMonth.from(next)).get("earmarkedInCrc"))).isEqualByComparingTo("20000");
    }

    @Test
    void pasarLoQueSobroAUnAhorroNoLoRestaDosVeces() throws Exception {
        UUID sobre = carriedEarmark();
        UUID ahorro = place(s, "Ahorro", "BANCO", "CRC", "0", T, null, true);
        tx(s, "Salario", "500000", cta, T);
        must(move(s, sobre, cta, "80000", T));
        tx(s, "Transporte", "80000", cta, T);
        must(call(a, post(sp(s) + "/earmarks/" + onlyEarmark().get("id") + "/finish"),
            Map.of("action", "PASAR", "toPlace", ahorro.toString())));
        assertThat(leftover()).isEqualByComparingTo("500000");
        assertThat(left()).isEqualByComparingTo("500000");
    }

    @Test
    void devolverLoQueSobroNoCuentaComoSacarDeUnApartado() throws Exception {
        UUID sobre = carriedEarmark();
        try (Connection su = asSuperuser(); var st = su.prepareStatement(
                "UPDATE earmark SET repeat_unit = 'MESES', repeat_every = 12 WHERE place_id = ?")) {
            st.setObject(1, sobre);
            st.executeUpdate();
        }
        must(move(s, sobre, cta, "80000", T));
        tx(s, "Transporte", "80000", cta, T);
        must(call(a, post(sp(s) + "/earmarks/" + onlyEarmark().get("id") + "/finish"), Map.of("action", "DEVOLVER")));
        assertThat(n(summary(M).get("earmarkedOutCrc"))).isEqualByComparingTo("0");
        assertThat(left()).isEqualByComparingTo("20000");
        assertThat(n(onlyEarmark().get("balance"))).isEqualByComparingTo("0");
    }

    @Test
    void unGastoConFechaFuturaSigueReservado() throws Exception {
        assumeThat(T).as("el último día del mes no hay fecha futura en el mes").isBefore(M.atEndOfMonth());
        tx(s, "Salario", "300000", cta, T);
        budget("Vivienda", "250000");
        assertThat(leftover()).isEqualByComparingTo("50000");
        tx(s, "Vivienda", "250000", cta, M.atEndOfMonth());
        assertThat(leftover()).isEqualByComparingTo("50000");
        // Mover a un ahorro en unos días también queda reservado.
        UUID ahorro = place(s, "Ahorro", "BANCO", "CRC", "0", T, null, true);
        must(move(s, cta, ahorro, "10000", M.atEndOfMonth()));
        assertThat(leftover()).isEqualByComparingTo("40000");
    }

    @Test
    void moverConFechaAnteriorAUnaDeLasCuentasNoPierdeDinero() throws Exception {
        UUID viejo = place(s, "Banco viejo", "BANCO", "CRC", "100000", T.minusDays(30), null, false);
        UUID nuevo = place(s, "Sobre nuevo", "SOBRE", "CRC", "0", T, null, false);
        R r = move(s, viejo, nuevo, "40000", T.minusDays(1));
        assertThat(r.st()).isEqualTo(409);
        assertThat(r.body()).contains("Sobre nuevo");
        assertThat(bal(s, viejo)).isEqualByComparingTo("100000");
        // Desde su primer día, sí; y antes de las dos fechas también (no cambia ningún saldo).
        must(move(s, viejo, nuevo, "40000", T));
        must(move(s, viejo, nuevo, "40000", T.minusDays(40)));
        assertThat(bal(s, viejo).add(bal(s, nuevo))).isEqualByComparingTo("100000");
    }

    @Test
    void unaCuentaConDineroNoSeArchiva() throws Exception {
        UUID v = place(s, "Banco viejo", "BANCO", "CRC", "100000", T.minusDays(30), null, false);
        Map<String, Object> archive = Map.of("name", "Banco viejo", "openingBalance", "100000",
            "openingDate", T.minusDays(30).toString(), "archived", true);
        assertThat(call(a, put(sp(s) + "/places/" + v), archive).st()).isEqualTo(409);
        assertThat(leftover()).isEqualByComparingTo("100000");
        must(move(s, v, cta, "100000", T));
        must(call(a, put(sp(s) + "/places/" + v), archive));
        assertThat(leftover()).isEqualByComparingTo("100000");
    }

    @Test
    void losDosLadosDeUnAporteSeCorrigenYSeBorranJuntos() throws Exception {
        UUID f = family();
        UUID casa = place(f, "Conjunta", "BANCO", "CRC", "0", T.minusDays(5), null, false);
        UUID mia = place(s, "Mia", "BANCO", "CRC", "100000", T.minusDays(5), null, false);
        Map<String, Object> aporte = Map.of("fromPlace", mia.toString(), "toPlace", casa.toString(), "amount", "50000",
            "date", T.toString());
        must(call(a, post(sp(f) + "/household/contributions"), aporte));
        Map<String, Object> mine = onlyTx(a, s);
        Map<String, Object> home = onlyTx(a, f);
        assertThat(mine.get("contributionId")).isNotNull().isEqualTo(home.get("contributionId"));

        // Beto lo ve en la casa, pero no lo cambia ni lo borra: el otro lado es de Ana.
        String homeUrl = sp(f) + "/transactions/" + home.get("id");
        assertThat(call(b, delete(homeUrl), null).st()).isEqualTo(409);
        assertThat(call(b, put(homeUrl), txb(f, "Aportes", "1", casa, T)).st()).isEqualTo(409);
        assertThat(bal(f, casa)).isEqualByComparingTo("50000");

        // Ana corrige el lado de la casa: cambia también en lo suyo.
        must(call(a, put(homeUrl), txb(f, "Aportes", "30000", casa, T.minusDays(1), "nextMonth", true)));
        assertThat(bal(s, mia)).isEqualByComparingTo("70000");
        assertThat(bal(f, casa)).isEqualByComparingTo("30000");
        // No puede volverse un gasto de la casa.
        assertThat(call(a, put(homeUrl), txb(f, "Supermercado", "30000", casa, T)).st()).isEqualTo(409);

        // Lo borra desde lo personal: se va de los dos lados.
        must(call(a, delete(sp(s) + "/transactions/" + mine.get("id")), null));
        assertThat(bal(s, mia)).isEqualByComparingTo("100000");
        assertThat(bal(f, casa)).isEqualByComparingTo("0");
    }

    /** Los aportes de antes de V36 se unen con la última sentencia de la migración. */
    @Test
    void laMigracionUneLosAportesDeAntesSoloSiCuadran() throws Exception {
        UUID f = family();
        UUID casa = place(f, "Conjunta", "BANCO", "CRC", "0", T.minusDays(5), null, false);
        UUID mia = place(s, "Mia", "BANCO", "CRC", "100000", T.minusDays(5), null, false);
        must(call(a, post(sp(f) + "/household/contributions"), Map.of("fromPlace", mia.toString(),
            "toPlace", casa.toString(), "amount", "50000", "date", T.toString())));
        String sql = new String(getClass().getResourceAsStream("/db/migration/V36__numeros_del_dinero.sql").readAllBytes(),
            java.nio.charset.StandardCharsets.UTF_8);
        String join = sql.substring(sql.lastIndexOf("WITH pair AS"));
        UUID home = uuid(onlyTx(a, f).get("id"));
        try (Connection su = asSuperuser(); var st = su.createStatement()) {
            st.execute("SET search_path = casaayg");
            // Corregido solo en la casa: no se sabe cuál lado es el bueno, no se une.
            st.execute("UPDATE transaction SET contribution_id = NULL WHERE contribution_id IS NOT NULL");
            setAmount(su, home, "40000");
            st.execute(join);
            assertThat(onlyTx(a, f).get("contributionId")).isNull();
            setAmount(su, home, "50000");
            st.execute(join);
        }
        assertThat(onlyTx(a, f).get("contributionId")).isNotNull().isEqualTo(onlyTx(a, s).get("contributionId"));
    }

    static void setAmount(Connection su, UUID id, String amount) throws Exception {
        try (var ps = su.prepareStatement("UPDATE transaction SET amount = ? WHERE id = ?")) {
            ps.setBigDecimal(1, new BigDecimal(amount));
            ps.setObject(2, id);
            ps.executeUpdate();
        }
    }

    Map<String, Object> onlyTx(TestData.AppUser u, UUID x) throws Exception {
        List<Map<String, Object>> items = (List<Map<String, Object>>) must(call(u, get(sp(x) + "/transactions?year="
            + M.getYear() + "&month=" + M.getMonthValue()), null)).m().get("items");
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    @Test
    void loQueEntraDirectoAlAhorroDeLaCasaNoSeReparte() throws Exception {
        UUID f = family();
        UUID conjunta = place(f, "Conjunta", "BANCO", "CRC", "0", T.minusDays(1), null, false);
        UUID ahorro = place(f, "Ahorro casa", "BANCO", "CRC", "0", T.minusDays(1), null, true);
        tx(f, "Salario", "800000", conjunta, T);
        tx(f, "Otros ingresos", "200000", ahorro, T);
        Map<String, Object> close = must(call(a, get(closeUrl(f)), null)).m();
        assertThat(n(close.get("saved"))).isEqualByComparingTo("200000");
        assertThat(n(close.get("surplus"))).isEqualByComparingTo("800000");
        // Pagar algo desde el ahorro baja lo ahorrado, no lo que se reparte.
        tx(f, "Supermercado", "50000", ahorro, T);
        close = must(call(a, get(closeUrl(f)), null)).m();
        assertThat(n(close.get("saved"))).isEqualByComparingTo("150000");
        assertThat(n(close.get("surplus"))).isEqualByComparingTo("800000");
    }
}
