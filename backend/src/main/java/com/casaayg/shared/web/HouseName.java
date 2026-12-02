package com.casaayg.shared.web;

import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * El nombre con que se ve la app en ESTA instalación: en la pantalla de inicio del teléfono, en
 * la pestaña, en la portada de entrada, en la passkey y en las notificaciones. Cada casa del
 * servidor tiene el suyo (CASA_NOMBRE en su archivo de entorno, ver docs/casas-en-mi-servidor.md);
 * sin configurar, «Casa A&G».
 *
 * <p>Solo letras, números, espacios y unos pocos signos: así no hay forma de que el nombre rompa
 * el HTML, el JSON del manifiesto ni el archivo de entorno.
 */
@Component
public class HouseName {

    public static final String DEFAULT = "Casa A&G";
    public static final int MAX = 24;
    private static final Pattern ALLOWED = Pattern.compile("[\\p{L}\\p{N} &.\\-]{2," + MAX + "}");

    private final String value;

    public HouseName(@Value("${casaayg.house-name:" + DEFAULT + "}") String configured) {
        this.value = validate(configured);
    }

    public String value() {
        return value;
    }

    /** Recortado y con un solo espacio entre palabras; si no sirve, la app no arranca. */
    static String validate(String raw) {
        String name = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            return DEFAULT;
        }
        if (!ALLOWED.matcher(name).matches()) {
            throw new IllegalStateException("CASA_NOMBRE no es válido: de 2 a " + MAX
                + " letras, números, espacios, «&», «.» o «-».");
        }
        return name;
    }
}
