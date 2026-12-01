-- Los pagos fijos son el piso del presupuesto: en cada categoría se planea al menos lo que
-- suman sus pagos fijos activos (con monto). Lo escrito en el presupuesto no se toca: si ya
-- incluía los pagos fijos, no se duplican (se toma el mayor de los dos).

-- Lo que suman los pagos fijos de cada categoría de gasto en ese mes, en colones. Cuenta los
-- que ya existían en ese mes; los dólares, al tipo de cambio del fin de ese mes (o de hoy).
-- SECURITY INVOKER: desde la app respeta RLS; desde budget_alerts() corre como su dueño.
CREATE FUNCTION fixed_budget_floor(p_space uuid, p_month date)
    RETURNS TABLE (category_id uuid, amount_crc numeric)
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT r.category_id,
           round(sum(CASE WHEN r.currency = 'CRC' THEN r.expected_amount
                          ELSE COALESCE(r.expected_amount * usd_sell_rate(
                              LEAST(current_date, (date_trunc('month', p_month) + interval '1 month - 1 day')::date)), 0)
                     END), 2)
      FROM recurring_payment r
      JOIN category c ON c.id = r.category_id AND c.space_id = r.space_id AND c.category_group <> 'INGRESO'
     WHERE r.space_id = p_space AND r.active AND r.expected_amount > 0
       AND r.created_at < date_trunc('month', p_month) + interval '1 month'
     GROUP BY r.category_id
$$;
REVOKE ALL ON FUNCTION fixed_budget_floor(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION fixed_budget_floor(uuid, date) TO casaayg_app;

-- Avisos del 80 % y 100 %: contra el presupuesto con su piso de pagos fijos.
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
        planned AS (
            SELECT COALESCE(w.space_id, f.space_id) AS space_id, COALESCE(w.category_id, f.category_id) AS category_id,
                   GREATEST(COALESCE(w.planned_amount, 0), COALESCE(f.amount_crc, 0)) AS planned_amount
              FROM written w
              FULL JOIN floor f ON f.space_id = w.space_id AND f.category_id = w.category_id
              JOIN space s ON s.id = COALESCE(w.space_id, f.space_id) AND s.archived_at IS NULL
             WHERE GREATEST(COALESCE(w.planned_amount, 0), COALESCE(f.amount_crc, 0)) > 0),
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
