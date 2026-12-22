-- V36: números que no cuadraban (auditoría del 2026-12-22, PRODUCT.md «Decisiones»).
--  * Apartados: «Viene de…» solo suma lo apartado en meses anteriores, y lo que se deja o se pasa
--    para después ya no cuenta también en el presupuesto del mes que termina.
--  * Lo ahorrado del mes incluye los ingresos que entran directo a un lugar de ahorro.
--  * Un aporte a la casa une sus dos lados: se corrigen y se borran juntos.

-- ---------------------------------------------------------------------------
-- Apartados
-- ---------------------------------------------------------------------------

-- Lo apartado para cada categoría en un mes, en colones: por cada sobre con un apartado que vence
-- ese mes, su saldo al empezar el mes más lo que entró durante el mes, MENOS lo que se guardó para
-- después (lo que quedó para la próxima repetición, o lo que se pasó a un ahorro o a un apartado de
-- otro mes). Lo que se saca a una cuenta es usarlo: no baja el presupuesto.
CREATE OR REPLACE FUNCTION earmark_budget(p_space uuid, p_month date)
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
               GREATEST(
                   GREATEST(place_balance(e.place_id, m.d0 - 1), 0)
                   + COALESCE((SELECT sum(x.amount) FROM transfer x
                                WHERE x.to_place = e.place_id AND x.tx_date >= m.d0 AND x.tx_date < m.d1), 0)
                   - CASE WHEN EXISTS (SELECT 1 FROM earmark n WHERE n.place_id = e.place_id
                                          AND n.due_date >= m.d1 AND n.starts_on < m.d1)
                          THEN GREATEST(place_balance(e.place_id, m.d1 - 1), 0) ELSE 0 END
                   - COALESCE((SELECT sum(x.amount) FROM transfer x JOIN place tp ON tp.id = x.to_place
                                WHERE x.from_place = e.place_id AND x.tx_date >= m.d0 AND x.tx_date < m.d1
                                  AND (tp.savings OR EXISTS (SELECT 1 FROM earmark n WHERE n.place_id = tp.id
                                          AND n.due_date >= m.d1 AND n.starts_on <= x.tx_date))), 0),
                   0) AS amount,
               usd_sell_rate(LEAST(current_date, m.d0)) AS rate
          FROM e, m
    )
    SELECT category_id,
           round(sum(CASE WHEN currency = 'CRC' THEN amount ELSE COALESCE(amount * rate, 0) END), 2)
      FROM amt
     GROUP BY category_id
$$;

-- «Viene de…»: lo que ya tenían, al empezar el mes, los apartados que vencen ese mes. Lo que se
-- mete durante el mismo mes sale del dinero de ese mes: contarlo aquí lo duplicaría.
CREATE FUNCTION earmark_carried_crc(p_space uuid, p_month date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH m AS (
        SELECT date_trunc('month', p_month)::date AS d0,
               (date_trunc('month', p_month) + interval '1 month')::date AS d1
    ), e AS (
        SELECT DISTINCT e.place_id, p.currency
          FROM earmark e
          JOIN place p ON p.id = e.place_id AND p.space_id = e.space_id, m
         WHERE e.space_id = p_space AND e.due_date >= m.d0 AND e.due_date < m.d1
    )
    SELECT COALESCE(round(sum(GREATEST(place_balance(e.place_id, m.d0 - 1), 0)
                              * CASE WHEN e.currency = 'CRC' THEN 1
                                     ELSE COALESCE(usd_sell_rate(LEAST(current_date, m.d0)), 0) END), 2), 0)
      FROM e, m
$$;
REVOKE ALL ON FUNCTION earmark_carried_crc(uuid, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION earmark_carried_crc(uuid, date) TO casaayg_app;

-- «Apartado para…»: cuánto creció (o bajó) en el período lo guardado para meses que vienen. Se mide
-- con saldos, no sumando transferencias, para que lo que se deja de una repetición a la siguiente
-- cuente como apartado y lo que se usa o se devuelve al terminar no cuente al revés.
-- Punto de partida de cada sobre: su saldo al empezar el período si ya estaba guardado; cero si
-- viene de una repetición anterior (ese dinero ya contó en el mes de su fecha); y si era un sobre
-- normal, lo que tenía al volverse apartado (no se apartó en este período).
CREATE OR REPLACE FUNCTION earmark_moved_crc(p_space uuid, p_from date, p_to date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    WITH r AS (
        SELECT DISTINCT ON (e.place_id) e.place_id, p.currency, e.starts_on
          FROM earmark e
          JOIN place p ON p.id = e.place_id AND p.space_id = e.space_id
         WHERE e.space_id = p_space AND e.due_date >= p_to AND e.starts_on < p_to
         ORDER BY e.place_id, e.starts_on
    ), d AS (
        SELECT r.currency,
               GREATEST(place_balance(r.place_id, p_to - 1), 0)
               - CASE WHEN r.starts_on < p_from THEN GREATEST(place_balance(r.place_id, p_from - 1), 0)
                      WHEN EXISTS (SELECT 1 FROM earmark b WHERE b.place_id = r.place_id AND b.due_date < p_to) THEN 0
                      ELSE GREATEST(place_balance(r.place_id, r.starts_on - 1), 0) END AS amount
          FROM r
    )
    SELECT COALESCE(round(sum(amount * CASE WHEN currency = 'CRC' THEN 1
                                            ELSE COALESCE(usd_sell_rate(LEAST(current_date, p_to - 1)), 0) END), 2), 0)
      FROM d
$$;

-- ---------------------------------------------------------------------------
-- Lo ahorrado del mes (resumen y cierre): misma regla que la tasa de ahorro (V24/V32).
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION period_savings(p_space uuid, p_from date, p_to date)
    RETURNS TABLE (currency char(3), amount numeric)
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT s.currency, sum(s.amount)
      FROM (
        SELECT p.currency, CASE WHEN place_is_reserved(x.to_place) THEN x.amount ELSE -x.amount END AS amount
          FROM transfer x JOIN place p ON p.id = x.to_place AND p.space_id = x.space_id
         WHERE x.space_id = p_space AND x.tx_date >= p_from AND x.tx_date < p_to
           AND place_is_reserved(x.to_place) <> place_is_reserved(x.from_place)
           AND NOT EXISTS (SELECT 1 FROM month_close_item i WHERE i.transfer_id = x.id)
        UNION ALL
        SELECT t.currency, CASE WHEN c.category_group = 'INGRESO' THEN t.amount ELSE -t.amount END
          FROM transaction t
          JOIN category c ON c.id = t.category_id
          JOIN place p ON p.id = t.place_id AND p.space_id = t.space_id
         WHERE t.space_id = p_space AND t.budget_month >= p_from AND t.budget_month < p_to AND p.savings
           AND NOT EXISTS (SELECT 1 FROM month_close_item i WHERE i.tx_id = t.id)
      ) s
     GROUP BY s.currency
$$;

-- ---------------------------------------------------------------------------
-- Aportes a la casa: el gasto en lo personal y el ingreso en la casa llevan el mismo id.
-- ---------------------------------------------------------------------------
ALTER TABLE transaction ADD COLUMN contribution_id uuid;
CREATE INDEX transaction_contribution_idx ON transaction (contribution_id) WHERE contribution_id IS NOT NULL;
GRANT UPDATE (contribution_id) ON transaction TO casaayg_app;

-- Los de antes: los dos lados se anotaron en la misma transacción (mismo created_at exacto y misma
-- persona). Si después se corrigió solo uno de los dos, no se unen: no se sabe cuál es el bueno.
WITH pair AS (
    SELECT mine.id AS mine_id, home.id AS home_id, gen_random_uuid() AS contribution
      FROM transaction mine
      JOIN space ps ON ps.id = mine.space_id AND ps.kind = 'PERSONAL'
      JOIN category mc ON mc.id = mine.category_id AND mc.category_group <> 'INGRESO'
      JOIN transaction home ON home.created_by = mine.created_by AND home.created_at = mine.created_at
                           AND home.amount = mine.amount AND home.currency = mine.currency
                           AND home.tx_date = mine.tx_date AND home.next_month = mine.next_month
      JOIN space hs ON hs.id = home.space_id AND hs.kind = 'FAMILIA'
      JOIN category hc ON hc.id = home.category_id AND hc.category_group = 'INGRESO'
)
UPDATE transaction t SET contribution_id = pair.contribution
  FROM pair WHERE t.id IN (pair.mine_id, pair.home_id);
