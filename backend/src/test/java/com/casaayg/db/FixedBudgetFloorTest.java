package com.casaayg.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.ArrayList;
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
 * V34: los pagos fijos son el piso del presupuesto de su categoría. Se cuenta el mayor entre lo
 * escrito y lo que suman los pagos fijos, así que si ya estaban incluidos no se duplican.
 */
class FixedBudgetFloorTest extends WebTestSupport {

    static final LocalDate TODAY = LocalDate.now();

    TestData.AppUser a;
    TestData.AppUser b;
    UUID vivienda;
    UUID cuenta;

    @BeforeEach
    void seed() throws Exception {
        try (Connection su = asSuperuser()) {
            a = TestData.adminCreateUser(su, "A");
            b = TestData.adminCreateUser(su, "B");
            vivienda = TestData.categoryNamed(su, a.personalSpace(), "Vivienda");
            cuenta = TestData.newPlace(su, a.personalSpace(), a.id());
        }
    }

    @Test
    void elPresupuestoCuentaAlMenosLosPagosFijos() throws Exception {
        fixed("Alquiler", "200000");
        fixed("Agua", "50000");
        budget("80000");

        // Lo escrito (80 000) es menos que los pagos fijos (250 000): cuenta 250 000.
        assertThat(planned()).isEqualByComparingTo("250000");
        assertThat(floor()).isEqualByComparingTo("250000");

        // Si ya los incluía, no se duplican: cuenta lo escrito.
        budget("300000");
        assertThat(planned()).isEqualByComparingTo("300000");

        // B no ve el piso de A.
        mvc.perform(get(floorUrl()).with(authentication(passkeyLogin(b))).with(csrf()))
            .andExpect(status().isNotFound());
    }

    @Test
    void elAvisoDel80SeMideContraElPiso() throws Exception {
        fixed("Alquiler", "250000");
        budget("80000");
        Map<String, Object> pay = new HashMap<>(Map.of("categoryId", vivienda.toString(), "date", TODAY.toString(),
            "description", "Alquiler", "amount", "200000", "currency", "CRC", "placeId", cuenta.toString()));
        as(post(base() + "/transactions").content(toJson(pay))).andExpect(status().isCreated());

        // 200 000 de 250 000 = 80 % (contra lo escrito sería 250 %).
        assertThat(alerts()).containsExactly(a.id() + "|Vivienda|80");
    }

    // --- utilidades ----------------------------------------------------------------------

    private void fixed(String name, String amount) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("name", name, "categoryId", vivienda.toString(),
            "currency", "CRC", "notifyDaysBefore", 0, "dueDay", 1, "expectedAmount", amount));
        as(post(base() + "/recurring").content(toJson(body))).andExpect(status().isCreated());
    }

    private void budget(String amount) throws Exception {
        Map<String, Object> body = Map.of("lines", List.of(Map.of("categoryId", vivienda.toString(), "plannedAmount", amount)));
        as(put(base() + "/budgets/" + TODAY.getYear() + "/" + TODAY.getMonthValue()).content(toJson(body)))
            .andExpect(status().isOk());
    }

    @SuppressWarnings("unchecked")
    private BigDecimal planned() throws Exception {
        Map<String, Object> summary = json(as(get(base() + "/summary?year=" + TODAY.getYear() + "&month=" + TODAY.getMonthValue()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        return ((List<Map<String, Object>>) summary.get("categories")).stream()
            .filter(l -> vivienda.toString().equals(l.get("categoryId")))
            .map(l -> new BigDecimal(String.valueOf(l.get("plannedCrc"))))
            .findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private BigDecimal floor() throws Exception {
        List<Map<String, Object>> rows = JSON.readValue(as(get(floorUrl())).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(), List.class);
        return rows.stream().filter(r -> vivienda.toString().equals(r.get("categoryId")))
            .map(r -> new BigDecimal(String.valueOf(r.get("amountCrc")))).findFirst().orElseThrow();
    }

    private List<String> alerts() throws Exception {
        List<String> out = new ArrayList<>();
        try (Connection app = asApp()) {
            app.setAutoCommit(false);
            try (var ps = app.prepareStatement("SELECT user_id, category_name, level FROM casaayg.budget_alerts(?)")) {
                ps.setObject(1, TODAY);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (rs.getString(1).equals(a.id().toString())) {
                            out.add(rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getInt(3));
                        }
                    }
                }
            }
            app.commit();
        }
        return out;
    }

    private String floorUrl() {
        return base() + "/budgets/" + TODAY.getYear() + "/" + TODAY.getMonthValue() + "/fixed";
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(authentication(passkeyLogin(a))).with(csrf())
            .contentType(MediaType.APPLICATION_JSON));
    }

    private String base() {
        return "/api/spaces/" + a.personalSpace();
    }
}
