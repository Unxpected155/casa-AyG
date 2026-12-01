-- Ligar un gasto ya anotado a su pago fijo (PRODUCT.md, Decisiones 2026-12-01): quien anotó el
-- aporte desde «Anotar» y no con «Ya lo pagué» lo liga al editarlo, sin borrarlo.
GRANT UPDATE (recurring_id) ON transaction TO casaayg_app;

-- El pago fijo sigue siendo del mismo espacio también al cambiarlo.
DROP TRIGGER transaction_recurring_space ON transaction;
CREATE TRIGGER transaction_recurring_space BEFORE INSERT OR UPDATE OF recurring_id ON transaction
    FOR EACH ROW EXECUTE FUNCTION check_recurring_space();
