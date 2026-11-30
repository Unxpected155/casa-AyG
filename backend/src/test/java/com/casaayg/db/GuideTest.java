package com.casaayg.db;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** La guía del primer uso (V31): lo que cada persona ya vio, sin repetir y solo lo suyo. */
class GuideTest extends WebTestSupport {

    TestData.AppUser a;
    TestData.AppUser b;

    @BeforeEach
    void seed() throws Exception {
        try (Connection su = asSuperuser()) {
            a = TestData.adminCreateUser(su, "A");
            b = TestData.adminCreateUser(su, "B");
        }
    }

    @Test
    void cadaQuienMarcaLoQueVioSinRepetirYPuedeVolverAVerlo() throws Exception {
        as(a, get("/api/me")).andExpect(jsonPath("$.hintsSeen.length()").value(0));
        as(a, post("/api/me/hints/ANOTAR")).andExpect(status().isNoContent());
        as(a, post("/api/me/hints/ANOTAR")).andExpect(status().isNoContent());
        as(a, post("/api/me/hints/BIENVENIDA")).andExpect(status().isNoContent());
        as(a, get("/api/me")).andExpect(jsonPath("$.hintsSeen.length()").value(2))
            .andExpect(jsonPath("$.hintsSeen[0]").value("ANOTAR"));
        // Lo de A no toca a B.
        as(b, get("/api/me")).andExpect(jsonPath("$.hintsSeen.length()").value(0));

        as(a, post("/api/me/hints/OTRA_COSA")).andExpect(status().isNotFound());
        as(a, delete("/api/me/hints")).andExpect(status().isNoContent());
        as(a, get("/api/me")).andExpect(jsonPath("$.hintsSeen.length()").value(0));
        mvc.perform(post("/api/me/hints/ANOTAR").with(csrf())).andExpect(status().isUnauthorized());
    }

    @Test
    void lasPaginasDeLaGuiaSeSirven() throws Exception {
        mvc.perform(get("/bienvenida")).andExpect(status().isOk());
        mvc.perform(get("/guia")).andExpect(status().isOk());
    }

    private ResultActions as(TestData.AppUser user, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(authentication(passkeyLogin(user))).with(csrf())
            .contentType(MediaType.APPLICATION_JSON));
    }
}
