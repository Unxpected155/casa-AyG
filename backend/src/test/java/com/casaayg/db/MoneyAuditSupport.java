package com.casaayg.db;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Ana con su cuenta, y los pasos que comparten las pruebas del dinero (V36, V37). */
@SuppressWarnings("unchecked")
abstract class MoneyAuditSupport extends WebTestSupport {

    static final LocalDate T = LocalDate.now(ZoneId.of("America/Costa_Rica"));
    static final YearMonth M = YearMonth.from(T);
    TestData.AppUser a, b;
    UUID s, cta;

    @BeforeEach
    void seed() throws Exception {
        try (Connection su = asSuperuser()) {
            a = TestData.adminCreateUser(su, "Ana");
            b = TestData.adminCreateUser(su, "Beto");
            cta = TestData.newPlace(su, a.personalSpace(), a.id());
            try (var ps = su.prepareStatement("INSERT INTO exchange_rate (rate_date,buy,sell,source) VALUES (DATE '2020-01-01',500,500,'MANUAL') ON CONFLICT DO NOTHING")) { ps.executeUpdate(); }
        }
        s = a.personalSpace();
    }

    record R(int st, String body) { Map<String, Object> m() { return json(body); } }
    R call(TestData.AppUser u, MockHttpServletRequestBuilder r, Object body) throws Exception {
        r = r.with(authentication(passkeyLogin(u))).with(csrf()).contentType(MediaType.APPLICATION_JSON);
        if (body != null) r = r.content(toJson(body));
        var res = mvc.perform(r).andReturn().getResponse();
        res.setCharacterEncoding("UTF-8");
        return new R(res.getStatus(), res.getContentAsString());
    }
    R must(R r) { if (r.st >= 300) throw new AssertionError(r.st + " " + r.body); return r; }
    String sp(UUID x) { return "/api/spaces/" + x; }
    UUID cat(UUID x, String n) throws Exception { try (Connection su = asSuperuser()) { return TestData.categoryNamed(su, x, n); } }
    Map<String, Object> txb(UUID x, String c, String amt, UUID p, LocalDate d, Object... extra) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("categoryId", cat(x, c).toString(), "date", d.toString(), "description", c,
            "amount", amt, "currency", "CRC", "placeId", p.toString()));
        for (int i = 0; i < extra.length; i += 2) m.put((String) extra[i], extra[i + 1]);
        return m;
    }
    UUID tx(UUID x, String c, String amt, UUID p, LocalDate d, Object... extra) throws Exception {
        return uuid(must(call(a, post(sp(x) + "/transactions"), txb(x, c, amt, p, d, extra))).m().get("id"));
    }
    UUID place(UUID x, String n, String kind, String cur, String open, LocalDate d, UUID parent, boolean sav) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("name", n, "kind", kind, "currency", cur, "openingBalance", open,
            "openingDate", d.toString(), "savings", sav));
        if (parent != null) m.put("parentId", parent.toString());
        return uuid(must(call(a, post(sp(x) + "/places"), m)).m().get("id"));
    }
    R move(UUID x, UUID f, UUID t, String amt, LocalDate d) throws Exception {
        return call(a, post(sp(x) + "/transfers"), Map.of("from", f.toString(), "to", t.toString(), "date", d.toString(), "amount", amt));
    }
    Map<String, Object> health() throws Exception { return must(call(a, get(sp(s) + "/health"), null)).m(); }
    void budget(String c, String amt) throws Exception {
        must(call(a, put(sp(s) + "/budgets/" + M.getYear() + "/" + M.getMonthValue()),
            Map.of("lines", List.of(Map.of("categoryId", cat(s, c).toString(), "plannedAmount", amt)))));
    }
    /** «Te quedan» del resumen, como lo calcula la pantalla del mes. */
    BigDecimal left() throws Exception {
        Map<String, Object> m = summary(M);
        return total(m, "income").subtract(total(m, "expenses")).subtract(total(m, "saved"))
            .subtract(n(m.get("earmarkedOutCrc"))).add(n(m.get("earmarkedInCrc")));
    }
    Map<String, Object> summary(YearMonth m) throws Exception {
        return must(call(a, get(sp(s) + "/summary?year=" + m.getYear() + "&month=" + m.getMonthValue()), null)).m();
    }
    BigDecimal total(Map<String, Object> m, String k) { return n(((Map<String, Object>) m.get(k)).get("crc")); }
    BigDecimal leftover() throws Exception { return n(((Map<String, Object>) health().get("money")).get("leftover")); }
    BigDecimal n(Object o) { return new BigDecimal(String.valueOf(o)); }
    BigDecimal bal(UUID x, UUID p) throws Exception {
        List<Map<String, Object>> l = JSON.readValue(must(call(a, get(sp(x) + "/places"), null)).body, List.class);
        return l.stream().filter(q -> p.toString().equals(q.get("id"))).map(q -> n(q.get("balance"))).findFirst().orElseThrow();
    }
    UUID family() throws Exception {
        var p = must(call(a, post("/api/merge-requests"), Map.of("partnerUsername", b.username(), "familyName", "Nuestro"))).m();
        return uuid(must(call(b, post("/api/merge-requests/" + p.get("id") + "/approve"), null)).m().get("familySpaceId"));
    }
    String closeUrl(UUID f) { return sp(f) + "/household/close?year=" + M.getYear() + "&month=" + M.getMonthValue(); }
}
