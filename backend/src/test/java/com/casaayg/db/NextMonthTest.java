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
 * V32, «Es para el mes siguiente»: el salario del último día hábil cuenta en el presupuesto del
 * mes siguiente; los movimientos siguen en su fecha real (y el saldo con ellos).
 */
class NextMonthTest extends WebTestSupport {

    static final LocalDate PAYDAY = LocalDate.of(2026, 11, 27);

    TestData.AppUser a;
    UUID salario;
    UUID vivienda;
    UUID supermercado;
    UUID cuenta;

    @BeforeEach
    void seed() throws Exception {
        try (Connection su = asSuperuser()) {
            a = TestData.adminCreateUser(su, "A");
            salario = TestData.categoryNamed(su, a.personalSpace(), "Salario");
            vivienda = TestData.categoryNamed(su, a.personalSpace(), "Vivienda");
            supermercado = TestData.categoryNamed(su, a.personalSpace(), "Supermercado");
            cuenta = TestData.newPlace(su, a.personalSpace(), a.id());
        }
    }

    @Test
    void elSalarioDeFinDeMesCuentaEnElMesSiguiente() throws Exception {
        Map<String, Object> salary = tx(salario, PAYDAY, "Salario", "1000000", true);
        assertThat(salary).containsEntry("nextMonth", true).containsEntry("budgetMonth", "2026-12-01");
        tx(supermercado, LocalDate.of(2026, 11, 10), "Súper", "40000", false);

        assertThat(total(summary(11), "income")).isEqualByComparingTo("0");
        assertThat(total(summary(11), "expenses")).isEqualByComparingTo("40000");
        assertThat(total(summary(12), "income")).isEqualByComparingTo("1000000");

        // En Movimientos sigue en su fecha real, noviembre.
        assertThat(movements(11)).anyMatch(m -> uuid(m.get("id")).equals(uuid(salary.get("id"))));
        assertThat(movements(12)).isEmpty();

        // Quitar la casilla lo devuelve a noviembre.
        Map<String, Object> body = body(salario, PAYDAY, "Salario", "1000000", false);
        as(put(base() + "/transactions/" + salary.get("id")).content(toJson(body))).andExpect(status().isOk());
        assertThat(total(summary(11), "income")).isEqualByComparingTo("1000000");
        assertThat(total(summary(12), "income")).isEqualByComparingTo("0");
    }

    @Test
    void elAlquilerPagadoAntesQuedaPagadoEnSuMes() throws Exception {
        Map<String, Object> rent = new HashMap<>(Map.of("name", "Alquiler", "categoryId", vivienda.toString(),
            "currency", "CRC", "notifyDaysBefore", 1, "dueDay", 1, "expectedAmount", "250000"));
        UUID alquiler = uuid(json(as(post(base() + "/recurring").content(toJson(rent)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id"));

        Map<String, Object> pay = body(vivienda, LocalDate.of(2026, 11, 30), "Alquiler", "250000", true);
        pay.put("recurringId", alquiler.toString());
        as(post(base() + "/transactions").content(toJson(pay))).andExpect(status().isCreated());

        assertThat(recurring(12)).anyMatch(r -> alquiler.toString().equals(r.get("id")) && r.get("paidTransactionId") != null);
        assertThat(recurring(11)).anyMatch(r -> alquiler.toString().equals(r.get("id")) && r.get("paidTransactionId") == null);
        assertThat(total(summary(12), "expenses")).isEqualByComparingTo("250000");
        assertThat(total(summary(11), "expenses")).isEqualByComparingTo("0");
    }

    // --- utilidades ----------------------------------------------------------------------

    private Map<String, Object> body(UUID category, LocalDate date, String description, String amount, boolean next) {
        return new HashMap<>(Map.of("categoryId", category.toString(), "date", date.toString(),
            "description", description, "amount", amount, "currency", "CRC", "placeId", cuenta.toString(),
            "nextMonth", next));
    }

    private Map<String, Object> tx(UUID category, LocalDate date, String description, String amount, boolean next)
            throws Exception {
        return json(as(post(base() + "/transactions").content(toJson(body(category, date, description, amount, next))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private Map<String, Object> summary(int month) throws Exception {
        return json(as(get(base() + "/summary?year=2026&month=" + month)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());
    }

    @SuppressWarnings("unchecked")
    private static BigDecimal total(Map<String, Object> summary, String key) {
        return new BigDecimal(String.valueOf(((Map<String, Object>) summary.get(key)).get("crc")));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> movements(int month) throws Exception {
        return (List<Map<String, Object>>) json(as(get(base() + "/transactions?year=2026&month=" + month))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> recurring(int month) throws Exception {
        return JSON.readValue(as(get(base() + "/recurring?year=2026&month=" + month)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(), List.class);
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(authentication(passkeyLogin(a))).with(csrf())
            .contentType(MediaType.APPLICATION_JSON));
    }

    private String base() {
        return "/api/spaces/" + a.personalSpace();
    }
}
