package com.casaayg;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CasaAyGApplication {

    /*
     * «Hoy» es el de Costa Rica en toda la app, aunque el servidor esté en UTC: si no, desde las
     * 6 p. m. ya sería mañana. La BD usa la misma hora (connection-init-sql en application.yaml).
     */
    static {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Costa_Rica"));
    }

    public static void main(String[] args) {
        SpringApplication.run(CasaAyGApplication.class, args);
    }
}
