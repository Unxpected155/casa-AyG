package com.casaayg.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * V35, «Apartados»: lo que se junta en un sobre para un gasto de un mes que viene se resta de lo
 * que sobra hoy y se suma al presupuesto de su categoría en el mes de su fecha.
 */
class EarmarkTest extends WebTestSupport {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("America/Costa_Rica"));
    static final YearMonth NEXT = YearMonth.from(TODAY).plusMonths(1);

    TestData.AppUser a;
    TestData.AppUser b;
    UUID super_;
    UUID cuenta;

    @BeforeEach
    void seed() throws Exception {
        try (Connection su = asSuperuser()) {
            a = TestData.adminCreateUser(su, "A");
            b = TestData.adminCreateUser(su, "B");
            super_ = TestData.categoryNamed(su, a.personalSpace(), "Vivienda");
            UUID sueldo = TestData.newCategory(su, a.personalSpace(), a.id(), "Sueldo", "INGRESO");
            cuenta = TestData.newPlace(su, a.personalSpace(), a.id());
            Map<String, Object> pay = new HashMap<>(Map.of("categoryId", sueldo.toString(), "date", TODAY.toString(),
                "description", "Salario", "amount", "200000", "currency", "CRC", "placeId", cuenta.toString()));
            as(post(base() + "/transactions").content(toJson(pay))).andExpect(status().isCreated());
        }
    }

    @Test
    void loApartadoSaleDeLoQueSobraYSeSumaAlPresupuestoDelMesDeSuFecha() throws Exception {
        BigDecimal before = leftover();
        Map<String, Object> e = create(Map.of("name", "Súper de enero", "parentId", cuenta.toString(),
            "categoryId", super_.toString(), "dueDate", NEXT.atDay(10).toString(), "target", "80000", "strict", true));
        UUID sobre = uuid(e.get("placeId"));
        // La fecha es el mes que viene: toca apartar todo este mes, y alcanza.
        assertThat(new BigDecimal(String.valueOf(e.get("needThisMonth")))).isEqualByComparingTo("80000");
        Map<String, Object> list = json(as(get(base() + "/earmarks")).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        assertThat(list.get("dueThisMonth")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> item = ((List<Map<String, Object>>) list.get("items")).get(0);
        assertThat(new BigDecimal(String.valueOf(item.get("recommended")))).isEqualByComparingTo("80000");

        move(cuenta, sobre, "80000");

        // Sigue disponible, pero ya no sobra.
        assertThat(leftover()).isEqualByComparingTo(before.subtract(new BigDecimal("80000")));
        assertThat(new BigDecimal(String.valueOf(summary(YearMonth.from(TODAY)).get("earmarkedOutCrc")))).isEqualByComparingTo("80000");

        // En el mes de la fecha: lo escrito (30 000) MÁS lo apartado (80 000).
        Map<String, Object> body = Map.of("lines", List.of(Map.of("categoryId", super_.toString(), "plannedAmount", "30000")));
        as(put(base() + "/budgets/" + NEXT.getYear() + "/" + NEXT.getMonthValue()).content(toJson(body)))
            .andExpect(status().isOk());
        assertThat(planned(NEXT)).isEqualByComparingTo("110000");
        assertThat(new BigDecimal(String.valueOf(summary(NEXT).get("earmarkedInCrc")))).isEqualByComparingTo("80000");

        // Otra persona no lo ve.
        mvc.perform(get(base() + "/earmarks").with(authentication(passkeyLogin(b))).with(csrf()))
            .andExpect(status().isNotFound());

        // Volver a ser un sobre normal antes de su mes: ya no se suma ni se resta.
        as(delete(base() + "/earmarks/" + e.get("id"))).andExpect(status().isNoContent());
        assertThat(planned(NEXT)).isEqualByComparingTo("30000");
        assertThat(leftover()).isEqualByComparingTo(before);
    }

    @Test
    void unApartadoNoVaEnUnSobreDeAhorroNiEnUnaCategoriaDeIngreso() throws Exception {
        Map<String, Object> place = new HashMap<>(Map.of("name", "Ahorro", "kind", "SOBRE", "currency", "CRC",
            "openingBalance", "0", "openingDate", TODAY.toString(), "parentId", cuenta.toString(), "savings", true));
        UUID ahorro = uuid(json(as(post(base() + "/places").content(toJson(place))).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString()).get("id"));
        as(post(base() + "/earmarks").content(toJson(Map.of("placeId", ahorro.toString(), "categoryId", super_.toString(),
            "dueDate", NEXT.atDay(1).toString(), "strict", true)))).andExpect(status().isConflict());

        Map<String, Object> e = create(Map.of("name", "Marchamo", "parentId", cuenta.toString(),
            "categoryId", super_.toString(), "dueDate", NEXT.atDay(1).toString(), "strict", false,
            "repeat", Map.of("unit", "MESES", "every", 12)));
        // Un apartado no se vuelve de ahorro.
        Map<String, Object> update = new HashMap<>(Map.of("name", "Marchamo", "openingBalance", "0",
            "openingDate", TODAY.toString(), "parentId", cuenta.toString(), "archived", false, "savings", true));
        assertThat(as(put(base() + "/places/" + e.get("placeId")).content(toJson(update))).andReturn().getResponse()
            .getStatus()).isBetween(400, 499);
        // Una fecha pasada no.
        as(post(base() + "/earmarks").content(toJson(Map.of("name", "Viejo", "parentId", cuenta.toString(),
            "categoryId", super_.toString(), "dueDate", TODAY.minusMonths(2).toString(), "strict", true))))
            .andExpect(status().isBadRequest());
    }

    // --- utilidades ----------------------------------------------------------------------

    private Map<String, Object> create(Map<String, Object> body) throws Exception {
        return json(as(post(base() + "/earmarks").content(toJson(body))).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString());
    }

    private void move(UUID from, UUID to, String amount) throws Exception {
        as(post(base() + "/transfers").content(toJson(Map.of("from", from.toString(), "to", to.toString(),
            "date", TODAY.toString(), "amount", amount)))).andExpect(status().isCreated());
    }

    @SuppressWarnings("unchecked")
    private BigDecimal leftover() throws Exception {
        Map<String, Object> h = json(as(get(base() + "/health")).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
        return new BigDecimal(String.valueOf(((Map<String, Object>) h.get("money")).get("leftover")));
    }

    private Map<String, Object> summary(YearMonth m) throws Exception {
        return json(as(get(base() + "/summary?year=" + m.getYear() + "&month=" + m.getMonthValue()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @SuppressWarnings("unchecked")
    private BigDecimal planned(YearMonth m) throws Exception {
        return ((List<Map<String, Object>>) summary(m).get("categories")).stream()
            .filter(l -> super_.toString().equals(l.get("categoryId")))
            .map(l -> new BigDecimal(String.valueOf(l.get("plannedCrc"))))
            .findFirst().orElseThrow();
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(authentication(passkeyLogin(a))).with(csrf())
            .contentType(MediaType.APPLICATION_JSON));
    }

    private String base() {
        return "/api/spaces/" + a.personalSpace();
    }
}
