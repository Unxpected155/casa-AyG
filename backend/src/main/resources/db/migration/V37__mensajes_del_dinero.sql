-- V37: mensajes que confundían en la auditoría del dinero (2026-12-22), punto 2.

-- 1. Gastos de referencia del fondo de emergencia. Sin meses cerrados con gastos se usa el
--    presupuesto del mes, y el presupuesto de una categoría nunca es menos que sus pagos fijos
--    (V34): quien solo anotó sus pagos fijos ya no ve una meta de ₡0.
CREATE OR REPLACE FUNCTION monthly_expenses(p_space uuid, p_currency char(3), p_day date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH bounds AS (
        SELECT (date_trunc('month', p_day) - interval '3 months')::date AS from_day,
               date_trunc('month', p_day)::date AS to_day
    ), months AS (
        SELECT count(DISTINCT date_trunc('month', t.tx_date)) AS n
          FROM transaction t, bounds b
         WHERE t.space_id = p_space AND t.tx_date >= b.from_day AND t.tx_date < b.to_day
    ), spent AS (
        SELECT COALESCE(sum(CASE WHEN t.currency = p_currency THEN t.amount
                                 WHEN p_currency = 'CRC' THEN COALESCE(t.amount * usd_sell_rate(t.tx_date), 0)
                                 ELSE COALESCE(t.amount / NULLIF(usd_sell_rate(t.tx_date), 0), 0) END), 0) AS total
          FROM transaction t JOIN category c ON c.id = t.category_id, bounds b
         WHERE t.space_id = p_space AND c.category_group IN ('NECESIDAD', 'DESEO')
           AND t.tx_date >= b.from_day AND t.tx_date < b.to_day
    ), written AS (
        SELECT bl.category_id, bl.planned_amount AS crc
          FROM budget b
          JOIN budget_line bl ON bl.budget_id = b.id AND bl.space_id = b.space_id
         WHERE b.space_id = p_space AND b.year = extract(year FROM p_day) AND b.month = extract(month FROM p_day)
    ), planned AS (
        SELECT COALESCE(sum(greatest(COALESCE(w.crc, 0), COALESCE(f.amount_crc, 0))), 0) AS crc
          FROM category c
          LEFT JOIN written w ON w.category_id = c.id
          LEFT JOIN fixed_budget_floor(p_space, date_trunc('month', p_day)::date) f ON f.category_id = c.id
         WHERE c.space_id = p_space AND c.category_group IN ('NECESIDAD', 'DESEO')
    )
    SELECT round(CASE
               WHEN m.n > 0 AND s.total > 0 THEN s.total / m.n
               WHEN p_currency = 'CRC' THEN pl.crc
               ELSE COALESCE(pl.crc / NULLIF(usd_sell_rate(p_day), 0), 0) END, 2)
      FROM months m, spent s, planned pl
$$;

-- 2. Diezmo en dos monedas. Lo dado cubre primero lo de su moneda; lo que se dio de más cubre lo
--    pendiente de la otra, al tipo de cambio del BCCR del día en que se dio. Solo cuenta lo dado
--    desde el primer ingreso marcado en la moneda que cubre (como en V25).
CREATE OR REPLACE FUNCTION tithe_pending(p_space uuid)
    RETURNS TABLE (currency char(3), owed numeric, given numeric, pending numeric)
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH totals AS (
        SELECT t.currency, sum(round(COALESCE(t.gross_amount, t.amount) * 0.10, 2)) AS owed, min(t.tx_date) AS since
          FROM transaction t
         WHERE t.space_id = p_space AND t.tithe_owed
         GROUP BY t.currency
    ), gifts AS (
        SELECT t.currency, t.amount, t.tx_date,
               CASE WHEN t.currency = 'CRC' THEN COALESCE(t.amount / NULLIF(usd_sell_rate(t.tx_date), 0), 0)
                    ELSE COALESCE(t.amount * usd_sell_rate(t.tx_date), 0) END AS converted
          FROM transaction t
          JOIN category c ON c.id = t.category_id AND c.space_id = t.space_id
         WHERE t.space_id = p_space AND lower(c.name) = 'diezmo' AND c.category_group <> 'INGRESO'
    ), covered AS (
        SELECT s.currency, s.owed,
               COALESCE((SELECT sum(g.amount) FROM gifts g
                          WHERE g.currency = s.currency AND g.tx_date >= s.since), 0) AS own,
               COALESCE((
                   -- Lo dado de más en la otra moneda, sin pasar de lo que se dio desde s.since.
                   SELECT least(greatest(o.since_other - COALESCE(x.owed, 0), 0), o.since_here)
                          * o.converted / NULLIF(o.since_here, 0)
                     FROM (SELECT COALESCE(sum(g.amount) FILTER (WHERE g.tx_date >= COALESCE(y.since, s.since)), 0) AS since_other,
                                  COALESCE(sum(g.amount) FILTER (WHERE g.tx_date >= s.since), 0) AS since_here,
                                  COALESCE(sum(g.converted) FILTER (WHERE g.tx_date >= s.since), 0) AS converted
                             FROM gifts g LEFT JOIN totals y ON y.currency = g.currency
                            WHERE g.currency <> s.currency) o
                     LEFT JOIN totals x ON x.currency <> s.currency), 0) AS other
          FROM totals s
    )
    SELECT c.currency, c.owed, round(c.own + c.other, 2), greatest(c.owed - round(c.own + c.other, 2), 0)
      FROM covered c
     ORDER BY c.currency
$$;
