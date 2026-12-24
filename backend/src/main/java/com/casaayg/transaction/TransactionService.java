package com.casaayg.transaction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.casaayg.debt.DebtService;
import com.casaayg.domain.Money;
import com.casaayg.domain.Text.Description;
import com.casaayg.place.PlaceService;
import com.casaayg.recurring.RecurringService;
import com.casaayg.shared.security.CurrentUser;
import com.casaayg.shared.web.ConflictException;
import com.casaayg.shared.web.NotFoundException;
import com.casaayg.household.ChangeLog;
import com.casaayg.space.Spaces;

@Service
public class TransactionService {

    public static final int MAX_PAGE_SIZE = 100;

    private final JdbcClient jdbc;
    private final Spaces spaces;
    private final PlaceService places;
    private final RecurringService recurring;
    private final DebtService debts;
    private final ChangeLog changes;

    TransactionService(JdbcClient jdbc, Spaces spaces, PlaceService places, RecurringService recurring,
                       DebtService debts, ChangeLog changes) {
        this.debts = debts;
        this.changes = changes;
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.places = places;
        this.recurring = recurring;
    }

    /** El diezmo es el 10 % del monto bruto del ingreso. */
    public static final BigDecimal TITHE_RATE = new BigDecimal("0.10");
    public static final String TITHE_CATEGORY = "Diezmo";

    /**
     * Datos validados de un movimiento (los arma el controlador con domain primitives).
     * {@code gross}: monto bruto de un ingreso (base del diezmo); null = el mismo monto.
     * {@code tithe}: este ingreso debe diezmo (V25: queda en «Diezmo por dar»; no se anota el gasto solo).
     * {@code recurringId}: el pago fijo que se está pagando (solo al anotar).
     * {@code debtId}: la deuda que se está abonando (solo al anotar; luego no cambia).
     * {@code recurringMonth}: qué mes del pago fijo se paga, si es uno atrasado (V38); null = el del gasto.
     * {@code nextMonth}: cuenta en el presupuesto del mes siguiente (V32); el saldo sigue la fecha.
     */
    public record TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                                  String paymentMethod, UUID placeId, BigDecimal gross, boolean tithe,
                                  UUID recurringId, UUID debtId, boolean nextMonth, LocalDate recurringMonth) {

        public TransactionData {
            requireFirstDay(recurringMonth);
        }

        public TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                               String paymentMethod, UUID placeId, BigDecimal gross, boolean tithe,
                               UUID recurringId, UUID debtId, boolean nextMonth) {
            this(categoryId, date, description, money, paymentMethod, placeId, gross, tithe, recurringId, debtId,
                nextMonth, null);
        }

        public TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                               String paymentMethod, UUID placeId, BigDecimal gross, boolean tithe,
                               UUID recurringId, UUID debtId) {
            this(categoryId, date, description, money, paymentMethod, placeId, gross, tithe, recurringId, debtId, false);
        }

        public TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                               String paymentMethod, UUID placeId, BigDecimal gross, boolean tithe,
                               UUID recurringId) {
            this(categoryId, date, description, money, paymentMethod, placeId, gross, tithe, recurringId, null);
        }

        public TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                               String paymentMethod, UUID placeId) {
            this(categoryId, date, description, money, paymentMethod, placeId, null, false, null, null);
        }

        public TransactionData(UUID categoryId, LocalDate date, Description description, Money money,
                               String paymentMethod, UUID placeId, BigDecimal gross, boolean tithe) {
            this(categoryId, date, description, money, paymentMethod, placeId, gross, tithe, null, null);
        }

        /** Base del diezmo: el bruto si se dio, si no el monto. */
        BigDecimal titheBase() {
            return gross != null ? gross : money.amount();
        }
    }

    public record TransactionView(UUID id, UUID categoryId, LocalDate date, String description,
                                  BigDecimal amount, Money.Currency currency, String paymentMethod,
                                  String source, UUID createdBy, boolean beforeMerge, UUID placeId,
                                  BigDecimal grossAmount, UUID titheOf, UUID titheId, UUID recurringId,
                                  boolean fromClose, UUID debtId, boolean titheOwed,
                                  boolean nextMonth, LocalDate budgetMonth, UUID contributionId,
                                  LocalDate recurringMonth) {}

    /**
     * Lo que se sugiere al anotar: la categoría que se usó antes con esa descripción, el último
     * lugar y, si se pidió una categoría, el último bruto anotado en ella (el salario bruto).
     */
    public record Suggestion(UUID categoryId, UUID placeId, BigDecimal lastGross) {}

    /** Sumas de lo filtrado, por moneda: responden "¿cuánto gastamos en Uber este mes?". */
    public record Totals(BigDecimal incomeCrc, BigDecimal expenseCrc, BigDecimal incomeUsd, BigDecimal expenseUsd) {}

    public record Page(List<TransactionView> items, int page, int size, long total, Totals totals) {}

    /**
     * Filtros opcionales. {@code text}: parte de la descripción (sin importar mayúsculas; los
     * comodines de LIKE se escapan). {@code allMonths}: buscar en toda la historia, no solo el mes.
     */
    public record Filter(String text, UUID categoryId, UUID placeId, boolean allMonths) {
        public static final Filter NONE = new Filter(null, null, null, false);
    }

    /** Letras con tilde del español (y vecinas) y su versión sin tilde, para buscar sin tildes. */
    private static final String ACCENTED = "áàäâéèëêíìïîóòöôúùüûñç";
    private static final String PLAIN = "aaaaeeeeiiiioooouuuunc";

    private static final String COLUMNS = """
        id, category_id, tx_date, description, amount, currency, payment_method, source,
        created_by, origin_space_id IS NOT NULL AS before_merge, place_id, gross_amount, tithe_of,
        (SELECT d.id FROM transaction d WHERE d.tithe_of = transaction.id) AS tithe_id, recurring_id,
        EXISTS (SELECT 1 FROM month_close_item i WHERE i.tx_id = transaction.id) AS from_close, debt_id,
        tithe_owed, next_month, budget_month, contribution_id,
        CASE WHEN recurring_id IS NOT NULL THEN LEAST(recurring_month, budget_month) END AS recurring_month""";

    @Transactional(readOnly = true)
    public Page list(UUID spaceId, YearMonth month, int page, int size) {
        return list(spaceId, month, page, size, Filter.NONE);
    }

    @Transactional(readOnly = true)
    public Page list(UUID spaceId, YearMonth month, int page, int size, Filter f) {
        spaces.requireMember(spaceId);
        // El WHERE se arma solo con fragmentos fijos; los valores van SIEMPRE como parámetros.
        StringBuilder where = new StringBuilder(" WHERE space_id = ?");
        List<Object> params = new java.util.ArrayList<>(List.of(spaceId));
        if (!f.allMonths()) {
            where.append(" AND tx_date >= ? AND tx_date < ?");
            params.add(month.atDay(1));
            params.add(month.plusMonths(1).atDay(1));
        }
        String text = f.text() == null ? "" : f.text().strip().toLowerCase(java.util.Locale.ROOT);
        if (!text.isEmpty()) {
            // Sin tildes en los dos lados: "super" encuentra "Súper" y "cafe" encuentra "Café".
            where.append(" AND translate(lower(description), '" + ACCENTED + "', '" + PLAIN + "') LIKE ?");
            String plain = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
            params.add("%" + plain.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (f.categoryId() != null) {
            where.append(" AND category_id = ?");
            params.add(f.categoryId());
        }
        if (f.placeId() != null) {
            where.append(" AND place_id = ?");
            params.add(f.placeId());
        }
        Object[] filter = params.toArray();
        record Agg(long count, BigDecimal incomeCrc, BigDecimal expenseCrc, BigDecimal incomeUsd, BigDecimal expenseUsd) {}
        Agg agg = jdbc.sql("""
                SELECT count(*),
                       COALESCE(sum(amount) FILTER (WHERE currency = 'CRC' AND income), 0),
                       COALESCE(sum(amount) FILTER (WHERE currency = 'CRC' AND NOT income), 0),
                       COALESCE(sum(amount) FILTER (WHERE currency = 'USD' AND income), 0),
                       COALESCE(sum(amount) FILTER (WHERE currency = 'USD' AND NOT income), 0)
                  FROM (SELECT t.amount, t.currency, c.category_group = 'INGRESO' AS income
                          FROM transaction t JOIN category c ON c.id = t.category_id""" + where.toString().replace(" space_id", " t.space_id")
                    + ") x")
            .params(filter)
            .query((rs, n) -> new Agg(rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5)))
            .single();
        params.add(size);
        params.add((long) page * size);
        List<TransactionView> items = jdbc.sql("SELECT " + COLUMNS + " FROM transaction" + where
                + " ORDER BY tx_date DESC, created_at DESC LIMIT ? OFFSET ?")
            .params(params.toArray())
            .query(TransactionService::map).list();
        return new Page(items, page, size, agg.count(),
            new Totals(agg.incomeCrc(), agg.expenseCrc(), agg.incomeUsd(), agg.expenseUsd()));
    }

    @Transactional(readOnly = true)
    public TransactionView get(UUID spaceId, UUID id) {
        spaces.requireMember(spaceId);
        return find(spaceId, id);
    }

    @Transactional
    public TransactionView create(UUID spaceId, TransactionData data) {
        return create(spaceId, data, false, "MANUAL", null);
    }

    /**
     * Lo que anota una persona (la API) siempre sale de un lugar o entra a uno: sin lugar, el
     * saldo no cuadra con el banco. Se revisa después de la pertenencia, para que lo ajeno siga
     * respondiendo 404. Lo que anota el sistema (cierre, CDP) ya trae su lugar.
     */
    @Transactional
    public TransactionView createByPerson(UUID spaceId, TransactionData data) {
        return create(spaceId, data, true, "MANUAL", null);
    }

    /**
     * Una factura electrónica confirmada por su dueño: como si la anotara la persona, más la
     * fuente y la clave de Hacienda (la BD impide la misma factura dos veces en un espacio).
     */
    @Transactional
    public TransactionView createFromInvoice(UUID spaceId, TransactionData data, String clave) {
        return create(spaceId, data, true, "FACTURA", clave);
    }

    private TransactionView create(UUID spaceId, TransactionData data, boolean placeRequired, String source,
                                   String dedupHash) {
        spaces.requireWritable(spaceId);
        boolean income = requireCategory(spaceId, data.categoryId());
        requirePlace(spaceId, data);
        requireTitheOnlyForIncome(income, data);
        if (data.recurringId() != null) {
            recurring.requireInSpace(spaceId, data.recurringId());
        }
        if (data.debtId() != null) {
            requireDebtPayment(spaceId, data, income, null);
        }
        if (placeRequired) {
            requirePlaceChosen(data);
        }
        UUID id = jdbc.sql("""
                INSERT INTO transaction (space_id, created_by, category_id, tx_date, description, amount,
                                         currency, payment_method, source, dedup_hash, place_id, gross_amount,
                                         recurring_id, debt_id, tithe_owed, next_month, recurring_month)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
            .params(spaceId, CurrentUser.require(), data.categoryId(), data.date(), data.description().value(),
                data.money().amount(), data.money().currency().name(), data.paymentMethod(), source, dedupHash,
                data.placeId(), income ? data.gross() : null, data.recurringId(), data.debtId(),
                income && data.tithe(), data.nextMonth(), data.recurringId() == null ? null : data.recurringMonth())
            .query(UUID.class).single();
        return find(spaceId, id);
    }

    @Transactional
    public TransactionView update(UUID spaceId, UUID id, TransactionData data) {
        spaces.requireWritable(spaceId);
        requireNotFromClose(id);
        boolean income = requireCategory(spaceId, data.categoryId());
        requirePlace(spaceId, data);
        requireTitheOnlyForIncome(income, data);
        // Un abono sigue siendo de su deuda: al editarlo, el monto nuevo tampoco pasa lo que falta.
        List<UUID> linked = jdbc.sql("SELECT debt_id FROM transaction WHERE id = ? AND space_id = ?").params(id, spaceId)
            .query((rs, n) -> rs.getObject(1, UUID.class)).list();
        if (linked.isEmpty()) {
            throw new NotFoundException();
        }
        UUID debt = linked.get(0);
        if (debt != null) {
            requireDebtPayment(spaceId, new TransactionData(data.categoryId(), data.date(), data.description(),
                data.money(), data.paymentMethod(), data.placeId(), data.gross(), data.tithe(), null, debt,
                data.nextMonth()), income, id);
        }
        requirePlaceChosen(data);
        updateOtherSide(spaceId, id, data, income);
        int rows = jdbc.sql("""
                UPDATE transaction SET category_id = ?, tx_date = ?, description = ?, amount = ?, currency = ?,
                                       payment_method = ?, place_id = ?, gross_amount = ?, tithe_owed = ?,
                                       next_month = ?, updated_at = now()
                 WHERE id = ? AND space_id = ?""")
            .params(data.categoryId(), data.date(), data.description().value(), data.money().amount(),
                data.money().currency().name(), data.paymentMethod(), data.placeId(), income ? data.gross() : null,
                income && data.tithe(), data.nextMonth(), id, spaceId)
            .update();
        if (rows == 0) {
            throw new NotFoundException();
        }
        // Ingresos de antes de V25, con su gasto de diezmo ligado: ese gasto sigue a su ingreso
        // (se ajusta o se quita según la casilla). A los nuevos no se les anota nada: queda pendiente.
        UUID tithe = find(spaceId, id).titheId();
        if (data.tithe() && tithe != null) {
            jdbc.sql("""
                    UPDATE transaction SET tx_date = ?, amount = ?, currency = ?, place_id = ?, next_month = ?,
                                           updated_at = now()
                     WHERE id = ? AND space_id = ?""")
                .params(data.date(), titheAmount(data), data.money().currency().name(), data.placeId(),
                    data.nextMonth(), tithe, spaceId)
                .update();
        } else if (tithe != null) {
            jdbc.sql("DELETE FROM transaction WHERE id = ? AND space_id = ?").params(tithe, spaceId).update();
        }
        changes.tellOwners(spaceId);
        return find(spaceId, id);
    }

    @Transactional
    public void delete(UUID spaceId, UUID id) {
        spaces.requireWritable(spaceId);
        requireNotFromClose(id);
        Optional<OtherSide> other = otherSide(spaceId, id);
        if (jdbc.sql("DELETE FROM transaction WHERE id = ? AND space_id = ?").params(id, spaceId).update() == 0) {
            throw new NotFoundException();
        }
        other.ifPresent(o -> {
            if (jdbc.sql("DELETE FROM transaction WHERE id = ?").param(o.id()).update() == 0) {
                throw new ConflictException("No se pudo borrar el otro lado de este aporte.");
            }
        });
        changes.tellOwners(spaceId);
    }

    /**
     * Liga un gasto ya anotado a una deuda (o lo suelta, con {@code debtId} null): «ya lo anoté y
     * olvidé tocar Abonar». Mismas reglas que al anotar un abono.
     */
    @Transactional
    public TransactionView linkDebt(UUID spaceId, UUID id, UUID debtId) {
        spaces.requireWritable(spaceId);
        TransactionView tx = find(spaceId, id);
        requireNotFromClose(id);
        if (debtId != null) {
            boolean income = requireCategory(spaceId, tx.categoryId());
            if (income || tx.recurringId() != null || tx.titheOf() != null) {
                throw new ConflictException("Solo un gasto normal puede ser abono de una deuda.");
            }
            debts.requirePayable(spaceId, debtId, new Money(tx.amount(), tx.currency()), id);
        }
        jdbc.sql("UPDATE transaction SET debt_id = ? WHERE id = ? AND space_id = ?").params(debtId, id, spaceId)
            .update();
        return find(spaceId, id);
    }

    /**
     * Liga un gasto ya anotado a un pago fijo (o lo suelta, con {@code recurringId} null): «lo
     * anoté desde Anotar y no con Ya lo pagué». Solo un gasto normal: ni ingreso, ni abono, ni
     * diezmo ligado, ni lo que anotó el cierre del mes.
     */
    @Transactional
    public TransactionView linkRecurring(UUID spaceId, UUID id, UUID recurringId, LocalDate recurringMonth) {
        requireFirstDay(recurringMonth);
        spaces.requireWritable(spaceId);
        TransactionView tx = find(spaceId, id);
        requireNotFromClose(id);
        if (recurringId != null) {
            recurring.requireInSpace(spaceId, recurringId);
            boolean income = requireCategory(spaceId, tx.categoryId());
            if (income || tx.debtId() != null || tx.titheOf() != null) {
                throw new ConflictException("Solo un gasto normal puede ser un pago fijo.");
            }
        }
        jdbc.sql("UPDATE transaction SET recurring_id = ?, recurring_month = ?, updated_at = now() WHERE id = ? AND space_id = ?")
            .params(recurringId, recurringId == null ? null : recurringMonth, id, spaceId).update();
        changes.tellOwners(spaceId);
        return find(spaceId, id);
    }

    private static void requireFirstDay(LocalDate month) {
        if (month != null && month.getDayOfMonth() != 1) {
            throw new IllegalArgumentException("el mes va con su día 1");
        }
    }

    /** Un abono: es un gasto, sin diezmo ni pago fijo, y cabe en lo que falta de la deuda. */
    private void requireDebtPayment(UUID spaceId, TransactionData data, boolean income, UUID replacing) {
        if (income || data.recurringId() != null) {
            throw new IllegalArgumentException("un abono es un gasto, sin pago fijo");
        }
        debts.requirePayable(spaceId, data.debtId(), data.money(), replacing);
    }

    // --- Aportes a la casa (V36) ---------------------------------------------------------------

    /** Une los dos lados de un aporte: el gasto en lo personal y el ingreso en la casa. */
    @Transactional
    public void joinContribution(UUID mine, UUID home) {
        jdbc.sql("UPDATE transaction SET contribution_id = ? WHERE id IN (?, ?)")
            .params(UUID.randomUUID(), mine, home).update();
    }

    private record OtherSide(UUID id, UUID placeId, Money.Currency currency, boolean income) {}

    /**
     * El otro lado de un aporte (vacío si no es un aporte). Solo quien aportó lo cambia o lo borra:
     * uno de los lados está en su espacio personal, que la otra persona no ve ni toca.
     */
    private Optional<OtherSide> otherSide(UUID spaceId, UUID id) {
        TransactionView tx = find(spaceId, id);
        if (tx.contributionId() == null) {
            return Optional.empty();
        }
        if (!tx.createdBy().equals(CurrentUser.require())) {
            throw new ConflictException("Este aporte también está en el dinero personal de quien lo hizo: solo esa"
                + " persona lo puede cambiar o borrar.");
        }
        return jdbc.sql("""
                SELECT t.id, t.place_id, t.currency, c.category_group = 'INGRESO' AS income
                  FROM transaction t JOIN category c ON c.id = t.category_id
                 WHERE t.contribution_id = ? AND t.id <> ?""")
            .params(tx.contributionId(), id)
            .query((rs, n) -> new OtherSide(rs.getObject("id", UUID.class), rs.getObject("place_id", UUID.class),
                Money.Currency.valueOf(rs.getString("currency").strip()), rs.getBoolean("income")))
            .optional();
    }

    /** Corregir un lado de un aporte corrige el otro: monto, fecha y mes de presupuesto. */
    private void updateOtherSide(UUID spaceId, UUID id, TransactionData data, boolean income) {
        otherSide(spaceId, id).ifPresent(o -> {
            if (income == o.income()) {
                throw new ConflictException("Un aporte es un gasto en lo tuyo y un ingreso en La casa: no cambia de tipo.");
            }
            if (data.money().currency() != o.currency()) {
                throw new ConflictException("El aporte va entre cuentas de la misma moneda.");
            }
            if (data.money().amount().signum() <= 0) {
                throw new ConflictException("El aporte tiene que ser mayor que cero. Si no lo hiciste, bórralo.");
            }
            if (o.placeId() != null) {
                places.requireCountsInBoth(data.placeId(), o.placeId(), data.date());
            }
            int rows = jdbc.sql("""
                    UPDATE transaction SET amount = ?, tx_date = ?, next_month = ?, updated_at = now() WHERE id = ?""")
                .params(data.money().amount(), data.date(), data.nextMonth(), o.id()).update();
            if (rows == 0) {
                throw new ConflictException("No se pudo corregir el otro lado de este aporte.");
            }
        });
    }

    /** Lo que creó el cierre del mes no se toca a mano: se deshace reabriendo el mes (V13). */
    private void requireNotFromClose(UUID id) {
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM month_close_item WHERE tx_id = ?)").param(id)
                .query(Boolean.class).single()) {
            throw new ConflictException("Esto lo anotó el cierre del mes. Para cambiarlo, reabran el mes en «La casa».");
        }
    }

    private TransactionView find(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM transaction WHERE id = ? AND space_id = ?")
            .params(id, spaceId).query(TransactionService::map).optional()
            .orElseThrow(NotFoundException::new);
    }

    /**
     * Sugerencia para anotar rápido, calculada solo con los datos del propio espacio (nada sale
     * del servidor): la categoría más usada con esa misma descripción (o una que empiece igual)
     * y el último lugar que usó esta persona.
     */
    @Transactional(readOnly = true)
    public Suggestion suggest(UUID spaceId, String description, UUID categoryId) {
        spaces.requireMember(spaceId);
        UUID category = null;
        String text = description == null ? "" : description.strip().toLowerCase(java.util.Locale.ROOT);
        if (text.length() >= 2) {
            String prefix = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            category = jdbc.sql("""
                    SELECT t.category_id FROM transaction t JOIN category c ON c.id = t.category_id
                     WHERE t.space_id = ? AND c.active AND lower(t.description) LIKE ?
                     GROUP BY t.category_id
                     ORDER BY bool_or(lower(t.description) = ?) DESC, count(*) DESC, max(t.created_at) DESC
                     LIMIT 1""")
                .params(spaceId, prefix, text).query(UUID.class).optional().orElse(null);
        }
        UUID place = jdbc.sql("""
                SELECT t.place_id FROM transaction t JOIN place p ON p.id = t.place_id
                 WHERE t.space_id = ? AND t.created_by = current_app_user() AND NOT p.archived
                 ORDER BY t.created_at DESC LIMIT 1""")
            .param(spaceId).query(UUID.class).optional().orElse(null);
        BigDecimal lastGross = categoryId == null ? null : jdbc.sql("""
                SELECT gross_amount FROM transaction
                 WHERE space_id = ? AND category_id = ? AND created_by = current_app_user() AND gross_amount IS NOT NULL
                 ORDER BY tx_date DESC, created_at DESC LIMIT 1""")
            .params(spaceId, categoryId).query(BigDecimal.class).optional().orElse(null);
        return new Suggestion(category, place, lastGross);
    }

    /** El lugar es del espacio y de la misma moneda que el movimiento (la BD lo vuelve a revisar). */
    /** La última validación: así lo ajeno responde 404 y lo mal formado 400, como siempre. */
    private static void requirePlaceChosen(TransactionData data) {
        if (data.placeId() == null) {
            throw new ConflictException("Elige la cuenta: de dónde sale o a dónde entra el dinero.");
        }
    }

    private void requirePlace(UUID spaceId, TransactionData data) {
        if (data.placeId() != null && places.requirePlace(spaceId, data.placeId(), true) != data.money().currency()) {
            throw new ConflictException("La moneda no coincide con la de la cuenta.");
        }
    }

    /**
     * Usar una categoría de otro espacio responde 404, igual que una inexistente.
     * @return si es una categoría de ingreso.
     */
    private boolean requireCategory(UUID spaceId, UUID categoryId) {
        return jdbc.sql("SELECT category_group = 'INGRESO' FROM category WHERE id = ? AND space_id = ?")
            .params(categoryId, spaceId).query(Boolean.class).optional()
            .orElseThrow(NotFoundException::new);
    }

    private static void requireTitheOnlyForIncome(boolean income, TransactionData data) {
        if (!income && (data.tithe() || data.gross() != null)) {
            throw new IllegalArgumentException("el diezmo y el bruto son solo para ingresos");
        }
    }

    static BigDecimal titheAmount(TransactionData data) {
        return data.titheBase().multiply(TITHE_RATE).setScale(2, RoundingMode.HALF_UP);
    }

    /** La categoría con ese nombre (sin importar mayúsculas), o una nueva si alguien la borró. */
    public UUID ensureCategory(UUID spaceId, String name, String group) {
        return jdbc.sql("SELECT id FROM category WHERE space_id = ? AND lower(name) = lower(?)")
            .params(spaceId, name).query(UUID.class).optional()
            .orElseGet(() -> jdbc.sql("""
                    INSERT INTO category (space_id, created_by, name, category_group)
                    VALUES (?, ?, ?, ?) RETURNING id""")
                .params(spaceId, CurrentUser.require(), name, group).query(UUID.class).single());
    }

    private static TransactionView map(ResultSet rs, int n) throws SQLException {
        return new TransactionView(rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class),
            rs.getObject("tx_date", LocalDate.class), rs.getString("description"), rs.getBigDecimal("amount"),
            Money.Currency.valueOf(rs.getString("currency")), rs.getString("payment_method"),
            rs.getString("source"), rs.getObject("created_by", UUID.class), rs.getBoolean("before_merge"),
            rs.getObject("place_id", UUID.class), rs.getBigDecimal("gross_amount"), rs.getObject("tithe_of", UUID.class),
            rs.getObject("tithe_id", UUID.class), rs.getObject("recurring_id", UUID.class), rs.getBoolean("from_close"),
            rs.getObject("debt_id", UUID.class), rs.getBoolean("tithe_owed"), rs.getBoolean("next_month"),
            rs.getObject("budget_month", LocalDate.class), rs.getObject("contribution_id", UUID.class),
            rs.getObject("recurring_month", LocalDate.class));
    }
}
