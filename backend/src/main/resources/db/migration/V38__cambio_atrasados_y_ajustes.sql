-- V38: tres reglas nuevas del dinero (PRODUCT.md, decisiones del 2026-12-24).
--   1. Cambiar de moneda: se guarda cuánto salió y cuánto entró. No es gasto ni ingreso.
--   2. Un pago fijo sin pagar pasa al mes siguiente como atrasado, hasta pagarlo o quitarlo.
--   3. «Ajuste»: la diferencia con el saldo del banco, aparte de gastos e ingresos.

-- ---------------------------------------------------------------------------
-- 1. Cambio de moneda
-- ---------------------------------------------------------------------------
-- amount: lo que salió, en la moneda de from_place. to_amount: lo que entró, en la de to_place;
-- solo se llena si las monedas son distintas.
ALTER TABLE transfer ADD COLUMN to_amount numeric(14,2) CHECK (to_amount > 0);

CREATE OR REPLACE FUNCTION check_place_currency() RETURNS trigger
    LANGUAGE plpgsql SET search_path = casaayg, pg_temp AS $$
DECLARE
    currencies int;
BEGIN
    IF TG_TABLE_NAME = 'transaction' THEN
        IF NEW.place_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM place WHERE id = NEW.place_id AND currency = NEW.currency) THEN
            RAISE EXCEPTION 'la moneda no coincide con la del lugar' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    SELECT count(DISTINCT currency) INTO currencies FROM place WHERE id IN (NEW.from_place, NEW.to_place);
    IF NOT ((currencies = 1 AND NEW.to_amount IS NULL) OR (currencies = 2 AND NEW.to_amount IS NOT NULL)) THEN
        RAISE EXCEPTION 'un cambio de moneda lleva los dos montos; en la misma moneda, uno' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

-- El historial de la casa muestra lo que salió, en su moneda.
CREATE OR REPLACE FUNCTION transfer_snapshot(x transfer) RETURNS jsonb
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT jsonb_build_object(
        'descripcion', x.description,
        'monto', x.amount,
        'moneda', (SELECT p.currency FROM place p WHERE p.id = x.from_place),
        'fecha', x.tx_date,
        'desde', (SELECT p.name FROM place p WHERE p.id = x.from_place),
        'hacia', (SELECT p.name FROM place p WHERE p.id = x.to_place))
$$;

-- ---------------------------------------------------------------------------
-- 2. Pagos fijos atrasados
-- ---------------------------------------------------------------------------
-- Primer mes desde el que puede quedar atrasado. Los que ya existían empiezan en el mes en que llega
-- esta versión: antes no había forma de marcar todos los pagos y saldrían atrasos falsos.
ALTER TABLE recurring_payment ADD COLUMN overdue_from date;
UPDATE recurring_payment SET overdue_from = date_trunc('month', current_date)::date;
ALTER TABLE recurring_payment ALTER COLUMN overdue_from SET NOT NULL,
    ADD CHECK (overdue_from = date_trunc('month', overdue_from)::date);

-- Al crearlo o reanudarlo: este mes, o el siguiente si su día ya pasó. Lo pone la BD, no la app.
CREATE FUNCTION set_recurring_overdue_from() RETURNS trigger
    LANGUAGE plpgsql SET search_path = casaayg, pg_temp AS $$
BEGIN
    IF TG_OP = 'INSERT' OR (NEW.active AND NOT OLD.active) THEN
        NEW.overdue_from := (date_trunc('month', current_date)
            + CASE WHEN NEW.due_day IS NOT NULL AND recurring_due_date(NEW.due_day, current_date) < current_date
                   THEN interval '1 month' ELSE interval '0' END)::date;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER recurring_payment_overdue_from BEFORE INSERT OR UPDATE OF active ON recurring_payment
    FOR EACH ROW EXECUTE FUNCTION set_recurring_overdue_from();

-- Qué mes paga este gasto, si es uno anterior al suyo. El gasto cuenta en el presupuesto de su mes;
-- el pago fijo queda al día en LEAST(recurring_month, budget_month) (LEAST ignora los NULL).
ALTER TABLE transaction ADD COLUMN recurring_month date
    CHECK (recurring_month = date_trunc('month', recurring_month)::date);
GRANT UPDATE (recurring_month) ON transaction TO casaayg_app;

-- «Quitar»: ese mes no se va a pagar.
CREATE TABLE recurring_skip (
    recurring_id uuid        NOT NULL,
    space_id     uuid        NOT NULL REFERENCES space (id),
    month        date        NOT NULL CHECK (month = date_trunc('month', month)::date),
    created_by   uuid        NOT NULL REFERENCES app_user (id),
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (recurring_id, month),
    FOREIGN KEY (recurring_id, space_id) REFERENCES recurring_payment (id, space_id) ON DELETE CASCADE
);
GRANT SELECT, INSERT ON recurring_skip TO casaayg_app;
ALTER TABLE recurring_skip ENABLE ROW LEVEL SECURITY;
CREATE POLICY recurring_skip_read ON recurring_skip FOR SELECT TO casaayg_app
    USING (space_id IN (SELECT my_space_ids()));
CREATE POLICY recurring_skip_insert ON recurring_skip FOR INSERT TO casaayg_app
    WITH CHECK (space_id IN (SELECT my_writable_space_ids()) AND created_by = current_app_user());

-- El aviso diario: pagar un mes atrasado no apaga el aviso de este mes.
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
                          AND LEAST(t.recurring_month, t.budget_month) = date_trunc('month', due.due_date)::date)
$$;

-- ---------------------------------------------------------------------------
-- 3. Ajustes: cuadrar con el banco
-- ---------------------------------------------------------------------------
CREATE TABLE place_adjustment (
    id         uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    space_id   uuid          NOT NULL REFERENCES space (id),
    created_by uuid          NOT NULL REFERENCES app_user (id),
    place_id   uuid          NOT NULL,
    tx_date    date          NOT NULL CHECK (tx_date >= DATE '2000-01-01'),
    -- Con signo: positivo si el banco tenía más que la app; negativo si tenía menos.
    amount     numeric(14,2) NOT NULL CHECK (amount <> 0),
    created_at timestamptz   NOT NULL DEFAULT now(),
    FOREIGN KEY (place_id, space_id) REFERENCES place (id, space_id)
);
CREATE INDEX place_adjustment_place_idx ON place_adjustment (place_id, tx_date);
CREATE INDEX place_adjustment_space_date_idx ON place_adjustment (space_id, tx_date);

-- No se edita: se borra y se cuadra de nuevo.
GRANT SELECT, INSERT, DELETE ON place_adjustment TO casaayg_app;
ALTER TABLE place_adjustment ENABLE ROW LEVEL SECURITY;
CREATE POLICY place_adjustment_read ON place_adjustment FOR SELECT TO casaayg_app
    USING (space_id IN (SELECT my_space_ids()));
CREATE POLICY place_adjustment_insert ON place_adjustment FOR INSERT TO casaayg_app
    WITH CHECK (space_id IN (SELECT my_writable_space_ids()) AND created_by = current_app_user());
CREATE POLICY place_adjustment_delete ON place_adjustment FOR DELETE TO casaayg_app
    USING (space_id IN (SELECT my_writable_space_ids()));

-- Avisos en vivo (V26) de las dos tablas nuevas.
CREATE TRIGGER recurring_skip_notify AFTER INSERT OR UPDATE OR DELETE ON recurring_skip
    FOR EACH ROW EXECUTE FUNCTION notify_space_change();
CREATE TRIGGER place_adjustment_notify AFTER INSERT OR UPDATE OR DELETE ON place_adjustment
    FOR EACH ROW EXECUTE FUNCTION notify_space_change();

-- Historial de la casa (V20): también queda quién borró un ajuste.
ALTER TABLE change_log DROP CONSTRAINT change_log_entity_check;
ALTER TABLE change_log ADD CONSTRAINT change_log_entity_check
    CHECK (entity IN ('MOVIMIENTO', 'TRANSFERENCIA', 'AJUSTE'));
CREATE FUNCTION log_adjustment_change() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = casaayg, pg_temp AS $$
BEGIN
    IF change_log_applies(OLD.space_id) THEN
        INSERT INTO change_log (space_id, actor, owner, entity, entity_id, action, before)
        SELECT OLD.space_id, current_app_user(), OLD.created_by, 'AJUSTE', OLD.id, 'BORRO',
               jsonb_build_object('descripcion', 'Ajuste de ' || p.name, 'monto', OLD.amount,
                                  'moneda', p.currency, 'fecha', OLD.tx_date, 'cuenta', p.name)
          FROM place p WHERE p.id = OLD.place_id;
    END IF;
    RETURN OLD;
END $$;
CREATE TRIGGER place_adjustment_change_log AFTER DELETE ON place_adjustment
    FOR EACH ROW EXECUTE FUNCTION log_adjustment_change();
REVOKE ALL ON FUNCTION log_adjustment_change(), set_recurring_overdue_from() FROM PUBLIC;

-- ---------------------------------------------------------------------------
-- Los cálculos que leen dinero movido y saldos
-- ---------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION place_balance(p_place uuid, p_day date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT p.opening_balance
         + COALESCE((SELECT sum(CASE WHEN c.category_group = 'INGRESO' THEN t.amount ELSE -t.amount END)
                       FROM transaction t JOIN category c ON c.id = t.category_id
                      WHERE t.place_id = p.id AND t.tx_date >= p.opening_date AND t.tx_date <= p_day), 0)
         + COALESCE((SELECT sum(COALESCE(x.to_amount, x.amount)) FROM transfer x
                      WHERE x.to_place = p.id AND x.tx_date >= p.opening_date AND x.tx_date <= p_day), 0)
         - COALESCE((SELECT sum(x.amount) FROM transfer x
                      WHERE x.from_place = p.id AND x.tx_date >= p.opening_date AND x.tx_date <= p_day), 0)
         + COALESCE((SELECT sum(a.amount) FROM place_adjustment a
                      WHERE a.place_id = p.id AND a.tx_date >= p.opening_date AND a.tx_date <= p_day), 0)
      FROM place p WHERE p.id = p_place
$$;

-- Lo ahorrado del mes: lo que salió de lo disponible (o volvió a él). En un cambio de moneda se usa
-- el monto y la moneda del lado disponible: ahorrar $100 comprándolos con colones resta colones.
CREATE OR REPLACE FUNCTION period_savings(p_space uuid, p_from date, p_to date)
    RETURNS TABLE (currency char(3), amount numeric)
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT s.currency, sum(s.amount)
      FROM (
        SELECT CASE WHEN tp.savings THEN fp.currency ELSE tp.currency END AS currency,
               CASE WHEN tp.savings THEN x.amount ELSE -COALESCE(x.to_amount, x.amount) END AS amount
          FROM transfer x
          JOIN place tp ON tp.id = x.to_place AND tp.space_id = x.space_id
          JOIN place fp ON fp.id = x.from_place AND fp.space_id = x.space_id
         WHERE x.space_id = p_space AND x.tx_date >= p_from AND x.tx_date < p_to
           AND tp.savings <> fp.savings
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

CREATE OR REPLACE FUNCTION period_savings_net_crc(p_space uuid, p_from date, p_to date) RETURNS numeric
    LANGUAGE sql STABLE SET search_path = casaayg, pg_temp AS $$
    SELECT COALESCE((
        SELECT sum(CASE WHEN tp.savings
                        THEN x.amount * CASE WHEN fp.currency = 'CRC' THEN 1 ELSE COALESCE(usd_sell_rate(x.tx_date), 0) END
                        ELSE -COALESCE(x.to_amount, x.amount)
                             * CASE WHEN tp.currency = 'CRC' THEN 1 ELSE COALESCE(usd_sell_rate(x.tx_date), 0) END END)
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

-- Lo que entró al apartado, en su moneda.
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
                   + COALESCE((SELECT sum(COALESCE(x.to_amount, x.amount)) FROM transfer x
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

-- Lo apartado este mes, sin contar los ajustes.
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
                      ELSE GREATEST(place_balance(r.place_id, r.starts_on - 1), 0) END
               -- Un ajuste no es dinero apartado: se deja fuera (V38).
               - COALESCE((SELECT sum(a.amount) FROM place_adjustment a JOIN place p ON p.id = a.place_id
                            WHERE a.place_id = r.place_id AND a.tx_date >= p.opening_date AND a.tx_date < p_to
                              AND a.tx_date >= CASE WHEN r.starts_on < p_from
                                                      OR EXISTS (SELECT 1 FROM earmark b WHERE b.place_id = r.place_id
                                                                    AND b.due_date < p_to)
                                                    THEN p_from ELSE r.starts_on END), 0) AS amount
          FROM r
    )
    SELECT COALESCE(round(sum(amount * CASE WHEN currency = 'CRC' THEN 1
                                            ELSE COALESCE(usd_sell_rate(LEAST(current_date, p_to - 1)), 0) END), 2), 0)
      FROM d
$$;
