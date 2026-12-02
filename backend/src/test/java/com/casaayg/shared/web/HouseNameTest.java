package com.casaayg.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Cada casa del servidor se ve con su propio nombre (CASA_NOMBRE). */
class HouseNameTest {

    @Test
    void sinNombreEsCasaAyG() {
        assertThat(HouseName.validate(null)).isEqualTo("Casa A&G");
        assertThat(HouseName.validate("  ")).isEqualTo("Casa A&G");
    }

    @Test
    void seAceptanTildesYSeLimpianLosEspacios() {
        assertThat(HouseName.validate("  Casa de   Mamá ")).isEqualTo("Casa de Mamá");
        assertThat(HouseName.validate("Casa Ramírez-Solís")).isEqualTo("Casa Ramírez-Solís");
    }

    @Test
    void unNombreQuePodriaRomperAlgoNoArranca() {
        for (String bad : new String[] {"<script>", "Casa \"X\"", "Casa 'X'", "Casa $HOME", "X",
                "Un nombre larguísimo de más de 24"}) {
            assertThatThrownBy(() -> HouseName.validate(bad)).as(bad).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void laPaginaYElManifiestoLlevanElNombre() throws IOException {
        Path frontend = Path.of("..", "frontend");
        String html = HouseNamePages.page(Files.readString(frontend.resolve("index.html")), "Casa P&G");
        assertThat(html)
            .doesNotContain(HouseNamePages.PAGE_TOKEN)
            .contains("<title>Casa P&amp;G</title>")
            .contains("<meta name=\"apple-mobile-web-app-title\" content=\"Casa P&amp;G\">")
            .contains("<meta name=\"application-name\" content=\"Casa P&amp;G\">");

        String json = HouseNamePages.manifest(
            Files.readString(frontend.resolve("public/manifest.webmanifest")), "Casa de Mamá");
        assertThat(json).contains("\"name\":\"Casa de Mamá\"", "\"short_name\":\"Casa de Mamá\"", "\"start_url\":\"/\"");
    }
}
