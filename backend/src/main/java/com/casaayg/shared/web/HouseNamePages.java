package com.casaayg.shared.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.UnaryOperator;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sirve index.html y el manifiesto de la PWA con el nombre de esta casa ({@link HouseName}).
 * Los archivos vienen del build del frontend con «Casa A&G»; aquí solo se cambia el nombre.
 * Se leen una vez: no cambian mientras la app corre.
 */
@RestController
class HouseNamePages {

    /** Como lo escribe el build en index.html (título, título en iPhone y application-name). */
    static final String PAGE_TOKEN = "Casa A&amp;G";
    private static final MediaType MANIFEST = MediaType.parseMediaType("application/manifest+json");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Optional<String> page;
    private final Optional<String> manifest;

    HouseNamePages(HouseName name) {
        this.page = read("static/index.html", html -> page(html, name.value()));
        this.manifest = read("static/manifest.webmanifest", json -> manifest(json, name.value()));
    }

    @GetMapping(value = "/index.html", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> index() {
        return page.map(html -> ResponseEntity.ok().cacheControl(CacheControl.noCache())
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8)).body(html))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/manifest.webmanifest")
    ResponseEntity<String> manifest() {
        return manifest.map(json -> ResponseEntity.ok().cacheControl(CacheControl.noCache())
                .contentType(MANIFEST).body(json))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    static String page(String html, String name) {
        return html.replace(PAGE_TOKEN, HtmlUtils.htmlEscape(name, StandardCharsets.UTF_8.name()));
    }

    static String manifest(String json, String name) {
        ObjectNode node = (ObjectNode) JSON.readTree(json);
        node.put("name", name);
        node.put("short_name", name);
        return JSON.writeValueAsString(node);
    }

    /** Sin build del frontend (los tests del backend), simplemente no hay página. */
    private static Optional<String> read(String path, UnaryOperator<String> transform) {
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) {
            return Optional.empty();
        }
        try (InputStream in = resource.getInputStream()) {
            return Optional.of(transform.apply(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new IllegalStateException("No pude leer " + path, e);
        }
    }
}
