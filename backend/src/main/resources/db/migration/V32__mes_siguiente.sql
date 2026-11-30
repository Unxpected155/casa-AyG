-- «Es para el mes siguiente» (PRODUCT.md, Decisiones 2026-11-30): a gabito le pagan el último
-- día hábil y ese salario es para vivir el mes siguiente. El saldo de las cuentas sigue la fecha
-- real (tx_date); el presupuesto, el resumen, el ahorro del mes, el cierre de la casa, los avisos
-- y las cuotas cuentan el movimiento en su mes de presupuesto (budget_month).
ALTER TABLE transaction ADD COLUMN next_month boolean NOT NULL DEFAULT false;
-- date_trunc sobre timestamp (no timestamptz) es inmutable: sirve para una columna generada.
ALTER TABLE transaction ADD COLUMN budget_month date GENERATED ALWAYS AS (
    (date_trunc('month', tx_date::timestamp)
     + CASE WHEN next_month THEN interval '1 month' ELSE interval '0' END)::date) STORED;
CREATE INDEX transaction_space_budget_month_idx ON transaction (space_id, budget_month);
GRANT UPDATE (next_month) ON transaction TO casaayg_app;

-- Avisos de presupuesto: lo gastado en el mes de presupuesto, hasta hoy.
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
        WITH planned AS (
            SELECT bl.space_id, bl.category_id, bl.planned_amount
              FROM budget b
              JOIN budget_line bl ON bl.budget_id = b.id AND bl.space_id = b.space_id
              JOIN space s ON s.id = b.space_id AND s.archived_at IS NULL
             WHERE b.year = y AND b.month = m AND bl.planned_amount > 0),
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

-- Tasa de ahorro: los ingresos que entran directo a un ahorro cuentan en su mes de presupuesto.
CREATE OR REPLACE FUNCTION period_savings_net_crc(p_space uuid, p_from date, p_to date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT COALESCE((
        SELECT sum(CASE WHEN tp.savings THEN 1 ELSE -1 END
                   * CASE WHEN tp.currency = 'CRC' THEN x.amount
                          ELSE COALESCE(x.amount * usd_sell_rate(x.tx_date), 0) END)
          FROM transfer x
          JOIN place tp ON tp.id = x.to_place AND tp.space_id = x.space_id
          JOIN place fp ON fp.id = x.from_place AND fp.space_id = x.space_id
         WHERE x.space_id = p_space AND x.tx_date >= p_from AND x.tx_date < p_to
           AND tp.savings <> fp.savings
           AND NOT EXISTS (SELECT 1 FROM month_close_item i WHERE i.transfer_id = x.id)), 0)
         + COALESCE((
        SELECT sum(CASE WHEN c.category_group = 'INGRESO' THEN 1 ELSE -1 END
                   * CASE WHEN t.currency = 'CRC' THEN t.amount
                          ELSE COALESCE(t.amount * usd_sell_rate(t.tx_date), 0) END)
          FROM transaction t
          JOIN category c ON c.id = t.category_id
          JOIN place p ON p.id = t.place_id AND p.space_id = t.space_id
         WHERE t.space_id = p_space AND t.budget_month >= p_from AND t.budget_month < p_to AND p.savings), 0)
$$;

-- Cuotas: un abono anotado «para el mes siguiente» cubre la cuota de ese mes.
CREATE OR REPLACE FUNCTION debt_reminders(p_day date)
    RETURNS TABLE (user_id uuid, creditor text, due_date date, kind text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = casaayg, pg_temp AS $$
    WITH open_debt AS (
        SELECT d.*, debt_covered(d)
                    + (SELECT COALESCE(sum(t.amount), 0) FROM transaction t WHERE t.debt_id = d.id) AS covered
          FROM debt d
          JOIN space s ON s.id = d.space_id AND s.archived_at IS NULL
    ), due AS (
        SELECT o.space_id, o.creditor, o.due_date, 'FIN' AS kind
          FROM open_debt o
         WHERE o.covered < o.amount AND o.due_date IN (p_day, p_day + 1)
        UNION
        SELECT o.space_id, o.creditor, x.due_date, 'CUOTA'
          FROM open_debt o
         CROSS JOIN LATERAL (VALUES (recurring_due_date(o.installment_day, p_day)),
                                    (recurring_due_date(o.installment_day, p_day + 1))) AS x (due_date)
         WHERE o.covered < o.amount AND o.installment_day IS NOT NULL
           AND x.due_date IN (p_day, p_day + 1)
           AND (SELECT COALESCE(sum(t.amount), 0) FROM transaction t
                 WHERE t.debt_id = o.id AND t.budget_month = date_trunc('month', x.due_date)::date)
               < least(o.installment, o.amount - o.covered)
    )
    SELECT DISTINCT m.user_id, due.creditor, due.due_date, due.kind
      FROM due JOIN space_member m ON m.space_id = due.space_id
$$;

-- Pagos fijos: pagar el alquiler de diciembre el 30 de noviembre «para el mes siguiente» lo da
-- por pagado en diciembre (y no avisa).
CREATE OR REPLACE FUNCTION recurring_reminders(p_day date)
    RETURNS TABLE (user_id uuid, name text, due_date date)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = casaayg, pg_temp AS $$
    WITH due AS (
        SELECT r.id, r.space_id, r.name, d.due_date, r.notify_days_before
          FROM recurring_payment r
          JOIN space s ON s.id = r.space_id AND s.archived_at IS NULL
         CROSS JOIN LATERAL (VALUES
               (recurring_due_date(r.due_day, p_day::date)),
               (recurring_due_date(r.due_day, (p_day + 3)::date))) AS d (due_date)
         WHERE r.active AND r.due_day IS NOT NULL
    )
    SELECT DISTINCT m.user_id, due.name, due.due_date
      FROM due
      JOIN space_member m ON m.space_id = due.space_id
     WHERE due.due_date - due.notify_days_before = p_day
       AND NOT EXISTS (SELECT 1 FROM transaction t
                        WHERE t.recurring_id = due.id
                          AND t.budget_month = date_trunc('month', due.due_date)::date)
$$;
