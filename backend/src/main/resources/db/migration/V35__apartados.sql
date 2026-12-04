-- V35: «Apartados» (PRODUCT.md, definido el 2026-12-04). Un sobre ligado a una FECHA y a una
-- CATEGORÍA de gasto, donde se junta poco a poco el dinero de un gasto futuro. No es ahorro: el
-- sobre no es «de ahorro», así que no cuenta en la tasa de ahorro ni en las metas.
--
--  * Antes del mes de su fecha, lo que tiene el sobre se resta de «Te sobra» y no se reparte al
--    cerrar el mes (earmark_reserved_crc, earmark_moved_crc).
--  * En el mes de su fecha se SUMA al presupuesto de su categoría (earmark_budget): el saldo del
--    sobre al empezar el mes más lo que se le metió durante ese mes.
--  * Cada repetición es una fila nueva; las cerradas se quedan para que los meses pasados sigan
--    dando los mismos números.

CREATE TABLE earmark (
    id            uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    space_id      uuid          NOT NULL REFERENCES space (id),
    created_by    uuid          NOT NULL REFERENCES app_user (id),
    place_id      uuid          NOT NULL,
    category_id   uuid          NOT NULL,
    due_date      date          NOT NULL CHECK (due_date >= DATE '2000-01-01'),
    -- Monto a juntar (opcional), en la moneda del sobre.
    target        numeric(14,2) CHECK (target > 0),
    -- Estricta: tiene que estar ese día. Flexible: se puede aplazar.
    strict        boolean       NOT NULL DEFAULT true,
    repeat_unit   text          CHECK (repeat_unit IN ('SEMANAS', 'MESES', 'MESES_FIJOS')),
    repeat_every  smallint,
    repeat_months smallint[],
    -- Desde cuándo lo que entra al sobre cuenta como apartado.
    starts_on     date          NOT NULL DEFAULT current_date,
    status        text          NOT NULL DEFAULT 'ACTIVO' CHECK (status IN ('ACTIVO', 'CERRADO')),
    closed_at     timestamptz,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    UNIQUE (id, space_id),
    CHECK ((repeat_unit IS NULL AND repeat_every IS NULL AND repeat_months IS NULL)
        OR (repeat_unit IN ('SEMANAS', 'MESES') AND repeat_every BETWEEN 1 AND 52 AND repeat_months IS NULL)
        OR (repeat_unit = 'MESES_FIJOS' AND repeat_every IS NULL AND cardinality(repeat_months) BETWEEN 1 AND 12
            AND repeat_months <@ ARRAY[1,2,3,4,5,6,7,8,9,10,11,12]::smallint[])),
    CHECK ((status = 'CERRADO') = (closed_at IS NOT NULL)),
    -- El sobre y la categoría son del MISMO espacio (FK compuestas, como en V1 y V6).
    FOREIGN KEY (place_id, space_id)    REFERENCES place (id, space_id),
    FOREIGN KEY (category_id, space_id) REFERENCES category (id, space_id)
);
-- Un sobre tiene a lo sumo un apartado activo (la siguiente repetición nace al cerrar la anterior).
CREATE UNIQUE INDEX earmark_one_active_idx ON earmark (place_id) WHERE status = 'ACTIVO';
CREATE INDEX earmark_space_due_idx ON earmark (space_id, due_date);

GRANT SELECT, INSERT, DELETE ON earmark TO casaayg_app;
GRANT UPDATE (category_id, due_date, target, strict, repeat_unit, repeat_every, repeat_months, status, closed_at)
    ON earmark TO casaayg_app;

ALTER TABLE earmark ENABLE ROW LEVEL SECURITY;
CREATE POLICY earmark_read ON earmark FOR SELECT TO casaayg_app
    USING (space_id IN (SELECT my_space_ids()));
CREATE POLICY earmark_insert ON earmark FOR INSERT TO casaayg_app
    WITH CHECK (space_id IN (SELECT my_writable_space_ids()) AND created_by = current_app_user());
CREATE POLICY earmark_update ON earmark FOR UPDATE TO casaayg_app
    USING (space_id IN (SELECT my_writable_space_ids()))
    WITH CHECK (space_id IN (SELECT my_writable_space_ids()));
CREATE POLICY earmark_delete ON earmark FOR DELETE TO casaayg_app
    USING (space_id IN (SELECT my_writable_space_ids()));

-- Tiempo real (V26): un cambio en un apartado avisa a la otra persona.
CREATE TRIGGER earmark_notify AFTER INSERT OR UPDATE OR DELETE ON earmark
    FOR EACH ROW EXECUTE FUNCTION notify_space_change();

-- Un apartado vive en un sobre que NO es de ahorro: si no, lo apartado contaría como ahorro.
CREATE FUNCTION earmark_place_check() RETURNS trigger
    LANGUAGE plpgsql SET search_path = casaayg, pg_temp AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM place WHERE id = NEW.place_id AND space_id = NEW.space_id
                                        AND kind = 'SOBRE' AND NOT savings) THEN
        RAISE EXCEPTION 'un apartado vive en un sobre que no es de ahorro' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM category WHERE id = NEW.category_id AND category_group = 'INGRESO') THEN
        RAISE EXCEPTION 'un apartado es para una categoría de gasto' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER earmark_place_check BEFORE INSERT OR UPDATE OF place_id, category_id ON earmark
    FOR EACH ROW EXECUTE FUNCTION earmark_place_check();

-- Y al revés: un sobre con un apartado activo no se vuelve de ahorro (tampoco al ligarlo a una meta).
CREATE FUNCTION place_earmark_not_savings() RETURNS trigger
    LANGUAGE plpgsql SET search_path = casaayg, pg_temp AS $$
BEGIN
    IF NEW.savings AND NOT OLD.savings
       AND EXISTS (SELECT 1 FROM earmark WHERE place_id = NEW.id AND status = 'ACTIVO') THEN
        RAISE EXCEPTION 'este sobre es un apartado: no puede ser de ahorro' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER place_earmark_not_savings BEFORE UPDATE OF savings ON place
    FOR EACH ROW EXECUTE FUNCTION place_earmark_not_savings();

-- Lo apartado para cada categoría en un mes, en colones: por cada sobre con un apartado que vence
-- ese mes, su saldo al empezar el mes más lo que entró al sobre durante el mes (lo que se saca ese
-- mes es usarlo, no baja el presupuesto). Si un sobre tiene dos repeticiones en el mismo mes
-- (cada semana), su dinero cuenta una sola vez. Los dólares, al tipo de cambio del día 1 (o de
-- hoy, si el mes no ha empezado). SECURITY INVOKER: desde la app respeta RLS.
CREATE FUNCTION earmark_budget(p_space uuid, p_month date)
    RETURNS TABLE (category_id uuid, amount_crc numeric)
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH m AS (
        SELECT date_trunc('month', p_month)::date AS d0,
               (date_trunc('month', p_month) + interval '1 month')::date AS d1
    ), e AS (
        SELECT DISTINCT ON (e.place_id) e.place_id, e.category_id, p.currency
          FROM earmark e
          JOIN place p ON p.id = e.place_id AND p.space_id = e.space_id, m
         WHERE e.space_id = p_space AND e.due_date >= m.d0 AND e.due_date < m.d1
         ORDER BY e.place_id, e.due_date
    ), amt AS (
        SELECT e.category_id, e.currency,
               GREATEST(place_balance(e.place_id, m.d0 - 1), 0)
               + COALESCE((SELECT sum(x.amount) FROM transfer x
                            WHERE x.to_place = e.place_id AND x.tx_date >= m.d0 AND x.tx_date < m.d1), 0) AS amount,
               usd_sell_rate(LEAST(current_date, m.d0)) AS rate
          FROM e, m
    )
    SELECT category_id,
           round(sum(CASE WHEN currency = 'CRC' THEN amount ELSE COALESCE(amount * rate, 0) END), 2)
      FROM amt
     GROUP BY category_id
$$;
REVOKE ALL ON FUNCTION earmark_budget(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION earmark_budget(uuid, date) TO casaayg_app;

-- Lo que tienen hoy los apartados activos de meses que vienen, en colones: se resta de «Te sobra».
-- Desde el mes de su fecha ya no, porque entonces es parte del presupuesto.
CREATE FUNCTION earmark_reserved_crc(p_space uuid, p_day date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT COALESCE(round(sum(CASE WHEN p.currency = 'CRC' THEN GREATEST(place_balance(p.id, p_day), 0)
                                   ELSE COALESCE(GREATEST(place_balance(p.id, p_day), 0) * usd_sell_rate(p_day), 0)
                              END), 2), 0)
      FROM earmark e
      JOIN place p ON p.id = e.place_id AND p.space_id = e.space_id AND NOT p.archived
     WHERE e.space_id = p_space AND e.status = 'ACTIVO'
       AND e.due_date >= (date_trunc('month', p_day) + interval '1 month')::date
$$;
REVOKE ALL ON FUNCTION earmark_reserved_crc(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION earmark_reserved_crc(uuid, date) TO casaayg_app;

-- Lo que se apartó NETO en un período para meses que vienen, en colones: lo movido a un sobre
-- con un apartado de un mes posterior, menos lo que se sacó de él antes de ese mes. Es la línea
-- «Apartado para…» del resumen y del cierre del mes.
CREATE FUNCTION earmark_moved_crc(p_space uuid, p_from date, p_to date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH x AS (
        SELECT x.tx_date, x.amount, p.currency,
               (EXISTS (SELECT 1 FROM earmark e WHERE e.place_id = x.to_place AND e.starts_on <= x.tx_date
                           AND e.due_date >= (date_trunc('month', x.tx_date) + interval '1 month')::date))::int
             - (EXISTS (SELECT 1 FROM earmark e WHERE e.place_id = x.from_place AND e.starts_on <= x.tx_date
                           AND e.due_date >= (date_trunc('month', x.tx_date) + interval '1 month')::date))::int AS sign
          FROM transfer x
          JOIN place p ON p.id = x.to_place AND p.space_id = x.space_id
         WHERE x.space_id = p_space AND x.tx_date >= p_from AND x.tx_date < p_to
    )
    SELECT COALESCE(round(sum(sign * CASE WHEN currency = 'CRC' THEN amount
                                          ELSE COALESCE(amount * usd_sell_rate(tx_date), 0) END), 2), 0)
      FROM x WHERE sign <> 0
$$;
REVOKE ALL ON FUNCTION earmark_moved_crc(uuid, date, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION earmark_moved_crc(uuid, date, date) TO casaayg_app;

-- Avisos del 80 % y 100 %: contra el presupuesto con su piso de pagos fijos MÁS lo apartado.
CREATE OR REPLACE FUNCTION budget_alerts(p_day date)
    RETURNS TABLE (user_id uuid, category_name text, level smallint, family boolean)
    LANGUAGE plpgsql VOLATILE SECURITY DEFINER SET search_path = casaayg, pg_temp AS $$
DECLARE
    r       record;
    reached smallint;
    y       smallint := extract(year FROM p_day);
    m       smallint := extract(month FROM p_day);
BEGIN
    FOR r IN
        WITH written AS (
            SELECT bl.space_id, bl.category_id, bl.planned_amount
              FROM budget b
              JOIN budget_line bl ON bl.budget_id = b.id AND bl.space_id = b.space_id
             WHERE b.year = y AND b.month = m),
        floor AS (
            SELECT s.id AS space_id, f.category_id, f.amount_crc
              FROM space s, fixed_budget_floor(s.id, date_trunc('month', p_day)::date) f
             WHERE s.archived_at IS NULL),
        earmarked AS (
            SELECT s.id AS space_id, e.category_id, e.amount_crc
              FROM space s, earmark_budget(s.id, date_trunc('month', p_day)::date) e
             WHERE s.archived_at IS NULL),
        base AS (
            SELECT COALESCE(w.space_id, f.space_id) AS space_id, COALESCE(w.category_id, f.category_id) AS category_id,
                   GREATEST(COALESCE(w.planned_amount, 0), COALESCE(f.amount_crc, 0)) AS planned_amount
              FROM written w
              FULL JOIN floor f ON f.space_id = w.space_id AND f.category_id = w.category_id),
        planned AS (
            SELECT COALESCE(b.space_id, e.space_id) AS space_id, COALESCE(b.category_id, e.category_id) AS category_id,
                   COALESCE(b.planned_amount, 0) + COALESCE(e.amount_crc, 0) AS planned_amount
              FROM base b
              FULL JOIN earmarked e ON e.space_id = b.space_id AND e.category_id = b.category_id
              JOIN space s ON s.id = COALESCE(b.space_id, e.space_id) AND s.archived_at IS NULL
             WHERE COALESCE(b.planned_amount, 0) + COALESCE(e.amount_crc, 0) > 0),
        spent AS (
            SELECT t.space_id, t.category_id,
                   sum(CASE WHEN t.currency = 'CRC' THEN t.amount
                            ELSE COALESCE(t.amount * usd_sell_rate(t.tx_date), 0) END) AS amount
              FROM transaction t
             WHERE t.budget_month = date_trunc('month', p_day)::date AND t.tx_date <= p_day
               AND t.space_id IN (SELECT space_id FROM planned)
             GROUP BY 1, 2)
        SELECT p.space_id, p.category_id, c.name, s.kind,
               COALESCE(sp.amount, 0) * 100 / p.planned_amount AS pct,
               COALESCE(a.level, 0) AS sent
          FROM planned p
          JOIN category c ON c.id = p.category_id AND c.category_group IN ('NECESIDAD', 'DESEO')
          JOIN space s ON s.id = p.space_id
          LEFT JOIN spent sp ON sp.space_id = p.space_id AND sp.category_id = p.category_id
          LEFT JOIN budget_alert a ON a.space_id = p.space_id AND a.category_id = p.category_id
                                  AND a.year = y AND a.month = m
    LOOP
        reached := CASE WHEN r.pct >= 100 THEN 100 WHEN r.pct >= 80 THEN 80 ELSE 0 END;
        CONTINUE WHEN reached <= r.sent;
        INSERT INTO budget_alert (space_id, category_id, year, month, level)
             VALUES (r.space_id, r.category_id, y, m, reached)
        ON CONFLICT (space_id, category_id, year, month)
             DO UPDATE SET level = EXCLUDED.level, sent_at = now();
        RETURN QUERY SELECT sm.user_id, r.name, reached, r.kind = 'FAMILIA'
                       FROM space_member sm WHERE sm.space_id = r.space_id;
    END LOOP;
END $$;
