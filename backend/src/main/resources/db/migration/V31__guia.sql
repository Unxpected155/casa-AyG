-- V31: la guía del primer uso (decisión del 2026-11-30). Lo que cada persona ya vio o dejó para
-- después: el asistente de bienvenida y los globos cortos. Se guarda por persona en el servidor
-- (la app no guarda nada en el navegador), así que no se repite en otro dispositivo.
ALTER TABLE app_user ADD COLUMN hints_seen text[] NOT NULL DEFAULT '{}'
    CHECK (hints_seen <@ ARRAY['BIENVENIDA', 'ANOTAR', 'VOY_BIEN', 'CERRAR_MES']::text[]);
GRANT UPDATE (hints_seen) ON app_user TO casaayg_app;
