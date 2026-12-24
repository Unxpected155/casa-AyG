package com.casaayg.place;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.casaayg.domain.Money;
import com.casaayg.domain.Text.PlaceName;
import com.casaayg.shared.security.CurrentUser;
import com.casaayg.shared.web.ConflictException;
import com.casaayg.shared.web.NotFoundException;
import com.casaayg.household.ChangeLog;
import com.casaayg.space.Spaces;

/**
 * Lugares donde vive el dinero y el dinero movido entre ellos (V6).
 * El saldo se calcula siempre desde los movimientos: no hay un saldo guardado que pueda
 * desincronizarse.
 */
@Service
public class PlaceService {

    public static final int MAX_BATCH = 20;

    public enum Kind { BANCO, SOBRE, CDP, EFECTIVO }

    private final JdbcClient jdbc;
    private final Spaces spaces;

    private final ChangeLog changes;

    PlaceService(JdbcClient jdbc, Spaces spaces, ChangeLog changes) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.changes = changes;
    }

    /** {@code savings}: si es un lugar de ahorro (null = el de su tipo: los CDP sí, los demás no). */
    public record NewPlace(PlaceName name, Kind kind, Money opening, LocalDate openingDate, UUID parentId,
                           Boolean savings) {}

    public record PlaceChanges(PlaceName name, BigDecimal openingBalance, LocalDate openingDate, UUID parentId,
                               boolean archived, Boolean savings) {}

    public record PlaceView(UUID id, String name, Kind kind, Money.Currency currency, BigDecimal openingBalance,
                            LocalDate openingDate, UUID parentId, boolean archived, BigDecimal balance, Cdp cdp,
                            String goalName, boolean savings, LocalDate earmarkDue) {}

    /** Datos de un CDP (null en los demás lugares; sus campos quedan null hasta configurarlo). */
    public record Cdp(BigDecimal rate, Integer termDays, Integer dayBasis, BigDecimal taxPct, LocalDate maturesOn,
                      UUID payoutPlace, BigDecimal lastContribution) {}

    /** {@code received}: cuánto entró, solo si las cuentas son de distinta moneda (V38); si no, null. */
    public record NewTransfer(UUID from, UUID to, LocalDate date, BigDecimal amount, BigDecimal received, String note) {
        public NewTransfer(UUID from, UUID to, LocalDate date, BigDecimal amount, String note) {
            this(from, to, date, amount, null, note);
        }
    }

    public record TransferView(UUID id, UUID fromPlace, UUID toPlace, LocalDate date, BigDecimal amount,
                               Money.Currency currency, BigDecimal toAmount, Money.Currency toCurrency,
                               String description, UUID batchId, UUID createdBy) {}

    /** «Ajuste»: la diferencia con el saldo del banco, con signo. No es gasto ni ingreso (V38). */
    public record AdjustmentView(UUID id, UUID placeId, LocalDate date, BigDecimal amount, Money.Currency currency,
                                 UUID createdBy) {}

    /*
     * Saldo a HOY: saldo inicial + ingresos − gastos ± dinero movido, desde la fecha del saldo
     * inicial. Lo anotado con fecha futura todavía no cuenta.
     */
    private static final String PLACE_SELECT = """
        SELECT p.id, p.name, p.kind, p.currency, p.opening_balance, p.opening_date, p.parent_id, p.archived, p.savings,
               p.cdp_rate, p.cdp_term_days, p.cdp_day_basis, p.cdp_tax_pct, p.cdp_matures_on, p.cdp_payout_place,
               p.cdp_last_contribution,
               place_balance(p.id, current_date) AS balance,
               -- La meta para la que está apartado (si alguna): ese dinero no está "disponible".
               (SELECT g.name FROM goal_place gp JOIN goal g ON g.id = gp.goal_id AND g.space_id = gp.space_id
                 WHERE gp.place_id = p.id AND g.status IN ('ACTIVA', 'PAUSADA')) AS goal_name,
               -- La fecha de su apartado activo, si es un apartado (V35).
               (SELECT e.due_date FROM earmark e WHERE e.place_id = p.id AND e.status = 'ACTIVO') AS earmark_due
          FROM place p""";

    @Transactional(readOnly = true)
    public List<PlaceView> list(UUID spaceId) {
        spaces.requireMember(spaceId);
        return jdbc.sql(PLACE_SELECT + " WHERE p.space_id = ? ORDER BY p.archived, p.created_at")
            .param(spaceId).query(PlaceService::mapPlace).list();
    }

    @Transactional
    public PlaceView create(UUID spaceId, NewPlace place) {
        spaces.requireWritable(spaceId);
        if (place.parentId() != null) {
            requireValidParent(spaceId, null, place.kind(), place.opening().currency(), place.parentId());
        }
        UUID id = jdbc.sql("""
                INSERT INTO place (space_id, created_by, name, kind, currency, opening_balance, opening_date, parent_id,
                                   savings)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
            .params(spaceId, CurrentUser.require(), place.name().value(), place.kind().name(),
                place.opening().currency().name(), place.opening().amount(), place.openingDate(), place.parentId(),
                place.savings() != null ? place.savings() : place.kind() == Kind.CDP)
            .query(UUID.class).single();
        return find(spaceId, id);
    }

    @Transactional
    public PlaceView update(UUID spaceId, UUID id, PlaceChanges changes) {
        spaces.requireWritable(spaceId);
        PlaceView current = find(spaceId, id);
        if (changes.parentId() != null) {
            requireValidParent(spaceId, id, current.kind(), current.currency(), changes.parentId());
        }
        if (current.savings() && Boolean.FALSE.equals(changes.savings())) {
            requireNoGoal(spaceId, id);
        }
        Money opening = new Money(changes.openingBalance(), current.currency());
        jdbc.sql("""
                UPDATE place SET name = ?, opening_balance = ?, opening_date = ?, parent_id = ?, archived = ?,
                                 savings = ?
                 WHERE id = ? AND space_id = ?""")
            .params(changes.name().value(), opening.amount(), changes.openingDate(), changes.parentId(),
                changes.archived(), changes.savings() != null ? changes.savings() : current.savings(), id, spaceId)
            .update();
        PlaceView updated = find(spaceId, id);
        // Archivada deja de sumar: con saldo, ese dinero desaparecería de los totales.
        if (updated.archived() && !current.archived() && updated.balance().signum() != 0) {
            throw new ConflictException(updated.balance().signum() > 0
                ? "Esta cuenta todavía tiene dinero. Muévelo a otra cuenta y después archívala."
                : "El saldo de esta cuenta está en negativo. Corrígelo hasta que quede en cero y después archívala.");
        }
        return updated;
    }

    /** Toda meta vive en una cuenta de ahorro: si deja de serlo, su dinero se vería como disponible. */
    private void requireNoGoal(UUID spaceId, UUID placeId) {
        jdbc.sql("""
                SELECT g.name FROM goal_place gp JOIN goal g ON g.id = gp.goal_id AND g.space_id = gp.space_id
                 WHERE gp.place_id = ? AND gp.space_id = ? AND g.status <> 'ARCHIVADA' LIMIT 1""")
            .params(placeId, spaceId).query(String.class).optional().ifPresent(goal -> {
                throw new ConflictException("Aquí está el dinero de tu meta «" + goal + "», así que tiene que ser de "
                    + "ahorro. Primero cambia la cuenta de esa meta en Metas.");
            });
    }

    @Transactional(readOnly = true)
    public List<TransferView> transfers(UUID spaceId, YearMonth month) {
        spaces.requireMember(spaceId);
        return jdbc.sql("""
                SELECT x.id, x.from_place, x.to_place, x.tx_date, x.amount, p.currency, x.to_amount,
                       (SELECT d.currency FROM place d WHERE d.id = x.to_place) AS to_currency, x.description,
                       x.batch_id, x.created_by
                  FROM transfer x JOIN place p ON p.id = x.from_place
                 WHERE x.space_id = ? AND x.tx_date >= ? AND x.tx_date < ?
                 ORDER BY x.tx_date DESC, x.created_at DESC""")
            .params(spaceId, month.atDay(1), month.plusMonths(1).atDay(1))
            .query(PlaceService::mapTransfer).list();
    }

    @Transactional
    public TransferView transfer(UUID spaceId, NewTransfer transfer) {
        spaces.requireWritable(spaceId);
        UUID id = insertTransfer(spaceId, transfer, null);
        return findTransfer(spaceId, id);
    }

    /** "Repartir": varias transferencias desde un mismo lugar, todas o ninguna. */
    @Transactional
    public List<TransferView> distribute(UUID spaceId, UUID from, LocalDate date, String note,
                                         List<NewTransfer> items) {
        spaces.requireWritable(spaceId);
        if (items.isEmpty() || items.size() > MAX_BATCH) {
            throw new IllegalArgumentException("entre 1 y " + MAX_BATCH + " destinos");
        }
        if (items.stream().map(NewTransfer::to).distinct().count() != items.size()) {
            throw new IllegalArgumentException("destino repetido");
        }
        UUID batch = UUID.randomUUID();
        return items.stream()
            .map(item -> insertTransfer(spaceId, new NewTransfer(from, item.to(), date, item.amount(), note), batch))
            .map(id -> findTransfer(spaceId, id))
            .toList();
    }

    @Transactional
    public void deleteTransfer(UUID spaceId, UUID id) {
        spaces.requireWritable(spaceId);
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM month_close_item WHERE transfer_id = ?)").param(id)
                .query(Boolean.class).single()) {
            throw new ConflictException("Esto lo movió el cierre del mes. Para cambiarlo, reabran el mes en «La casa».");
        }
        if (jdbc.sql("DELETE FROM transfer WHERE id = ? AND space_id = ?").params(id, spaceId).update() == 0) {
            throw new NotFoundException();
        }
        changes.tellOwners(spaceId);
    }

    // --- Cuadrar con el banco (V38) -------------------------------------------------------------

    /**
     * «El banco dice otro saldo»: anota la diferencia de hoy como ajuste. Una cuenta con sobres
     * adentro se compara con el total (la cuenta más sus sobres), que es lo que dice el banco; la
     * diferencia queda en la cuenta.
     */
    @Transactional
    public AdjustmentView reconcile(UUID spaceId, UUID placeId, BigDecimal bankBalance) {
        spaces.requireWritable(spaceId);
        Money.Currency currency = requirePlace(spaceId, placeId, false);
        Money bank = new Money(bankBalance, currency);
        // Uno a la vez por cuenta: dos toques seguidos no anotan dos ajustes.
        LocalDate opening = jdbc.sql("SELECT opening_date FROM place WHERE id = ? AND space_id = ? FOR UPDATE")
            .params(placeId, spaceId).query(LocalDate.class).single();
        LocalDate today = LocalDate.now(java.time.ZoneId.of("America/Costa_Rica"));
        if (opening.isAfter(today)) {
            throw new ConflictException("Esta cuenta todavía no empieza: revisa la fecha de su saldo inicial.");
        }
        BigDecimal current = jdbc.sql("""
                SELECT sum(place_balance(id, ?)) FROM place
                 WHERE space_id = ? AND (id = ? OR (parent_id = ? AND NOT archived))""")
            .params(today, spaceId, placeId, placeId).query(BigDecimal.class).single();
        BigDecimal difference = bank.amount().subtract(current);
        if (difference.signum() == 0) {
            throw new ConflictException("El saldo ya cuadra: no hace falta un ajuste.");
        }
        UUID id = jdbc.sql("""
                INSERT INTO place_adjustment (space_id, created_by, place_id, tx_date, amount)
                VALUES (?, ?, ?, ?, ?) RETURNING id""")
            .params(spaceId, CurrentUser.require(), placeId, today, difference).query(UUID.class).single();
        return new AdjustmentView(id, placeId, today, difference, currency, CurrentUser.require());
    }

    @Transactional(readOnly = true)
    public List<AdjustmentView> adjustments(UUID spaceId, YearMonth month) {
        spaces.requireMember(spaceId);
        return jdbc.sql("""
                SELECT a.id, a.place_id, a.tx_date, a.amount, p.currency, a.created_by
                  FROM place_adjustment a JOIN place p ON p.id = a.place_id
                 WHERE a.space_id = ? AND a.tx_date >= ? AND a.tx_date < ?
                 ORDER BY a.tx_date DESC, a.created_at DESC""")
            .params(spaceId, month.atDay(1), month.plusMonths(1).atDay(1))
            .query((rs, n) -> new AdjustmentView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, LocalDate.class), rs.getBigDecimal(4), Money.Currency.valueOf(rs.getString(5)),
                rs.getObject(6, UUID.class)))
            .list();
    }

    @Transactional
    public void deleteAdjustment(UUID spaceId, UUID id) {
        spaces.requireWritable(spaceId);
        if (jdbc.sql("DELETE FROM place_adjustment WHERE id = ? AND space_id = ?").params(id, spaceId).update() == 0) {
            throw new NotFoundException();
        }
        changes.tellOwners(spaceId);
    }

    /**
     * Un lugar ajeno o inexistente responde 404. Lo usa también el servicio de movimientos,
     * que acepta lugares archivados (para poder editar lo anotado antes de archivarlos).
     * @return la moneda del lugar.
     */
    public Money.Currency requirePlace(UUID spaceId, UUID placeId, boolean allowArchived) {
        return jdbc.sql("SELECT currency FROM place WHERE id = ? AND space_id = ? AND (? OR NOT archived)")
            .params(placeId, spaceId, allowArchived).query(String.class).optional()
            .map(Money.Currency::valueOf)
            .orElseThrow(NotFoundException::new);
    }

    /**
     * Lo anotado antes de la fecha del saldo inicial de una cuenta no cambia su saldo. Si al pasar
     * dinero la fecha cuenta en una cuenta y en la otra no, ese dinero aparecería o desaparecería.
     * (Antes de las DOS fechas sí se puede: los dos saldos iniciales ya lo incluyen).
     */
    public void requireCountsInBoth(UUID from, UUID to, LocalDate date) {
        record Opening(String name, LocalDate date) {}
        List<Opening> openings = jdbc.sql("SELECT name, opening_date FROM place WHERE id IN (?, ?) ORDER BY opening_date")
            .params(from, to)
            .query((rs, n) -> new Opening(rs.getString(1), rs.getObject(2, LocalDate.class))).list();
        if (openings.size() == 2 && !date.isBefore(openings.get(0).date()) && date.isBefore(openings.get(1).date())) {
            Opening later = openings.get(1);
            throw new ConflictException("«" + later.name() + "» empieza el "
                + later.date().format(java.time.format.DateTimeFormatter.ofPattern("d/M/yyyy"))
                + " y lo de antes no cambia su saldo. Usa esa fecha o una posterior, o cambia la fecha de su saldo"
                + " inicial en Cuentas.");
        }
    }

    private UUID insertTransfer(UUID spaceId, NewTransfer t, UUID batch) {
        if (t.from().equals(t.to())) {
            throw new IllegalArgumentException("origen y destino iguales");
        }
        Money.Currency from = requirePlace(spaceId, t.from(), false);
        Money.Currency to = requirePlace(spaceId, t.to(), false);
        if (from != to && t.received() == null) {
            throw new ConflictException("Esas cuentas son de distinta moneda: escribe cuánto salió y cuánto entró.");
        }
        if (from == to && t.received() != null) {
            throw new IllegalArgumentException("lo que entró solo va en un cambio de moneda");
        }
        Money amount = new Money(t.amount(), from); // valida rango y decimales
        Money received = t.received() == null ? null : new Money(t.received(), to);
        if (amount.amount().signum() == 0 || (received != null && received.amount().signum() == 0)) {
            throw new IllegalArgumentException("monto en cero");
        }
        requireCountsInBoth(t.from(), t.to(), t.date());
        return jdbc.sql("""
                INSERT INTO transfer (space_id, created_by, from_place, to_place, tx_date, amount, to_amount,
                                      description, batch_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
            .params(spaceId, CurrentUser.require(), t.from(), t.to(), t.date(), amount.amount(),
                received == null ? null : received.amount(), t.note(), batch)
            .query(UUID.class).single();
    }

    /** Solo un sobre va dentro de otro lugar, de la misma moneda, y sin anidar más de un nivel. */
    private void requireValidParent(UUID spaceId, UUID self, Kind kind, Money.Currency currency, UUID parentId) {
        if (kind != Kind.SOBRE || parentId.equals(self)) {
            throw new IllegalArgumentException("solo un sobre va dentro de otro lugar");
        }
        PlaceView parent = find(spaceId, parentId);
        if (parent.kind() == Kind.SOBRE || parent.currency() != currency) {
            throw new IllegalArgumentException("el sobre va dentro de un lugar de su misma moneda");
        }
    }

    private PlaceView find(UUID spaceId, UUID id) {
        return jdbc.sql(PLACE_SELECT + " WHERE p.id = ? AND p.space_id = ?")
            .params(id, spaceId).query(PlaceService::mapPlace).optional()
            .orElseThrow(NotFoundException::new);
    }

    private TransferView findTransfer(UUID spaceId, UUID id) {
        return jdbc.sql("""
                SELECT x.id, x.from_place, x.to_place, x.tx_date, x.amount, p.currency, x.to_amount,
                       (SELECT d.currency FROM place d WHERE d.id = x.to_place) AS to_currency, x.description,
                       x.batch_id, x.created_by
                  FROM transfer x JOIN place p ON p.id = x.from_place
                 WHERE x.id = ? AND x.space_id = ?""")
            .params(id, spaceId).query(PlaceService::mapTransfer).optional()
            .orElseThrow(NotFoundException::new);
    }

    private static PlaceView mapPlace(ResultSet rs, int n) throws SQLException {
        Kind kind = Kind.valueOf(rs.getString("kind"));
        Cdp cdp = kind != Kind.CDP ? null : new Cdp(rs.getBigDecimal("cdp_rate"),
            rs.getObject("cdp_term_days", Integer.class), rs.getObject("cdp_day_basis", Integer.class),
            rs.getBigDecimal("cdp_tax_pct"), rs.getObject("cdp_matures_on", LocalDate.class),
            rs.getObject("cdp_payout_place", UUID.class), rs.getBigDecimal("cdp_last_contribution"));
        return new PlaceView(rs.getObject("id", UUID.class), rs.getString("name"), kind,
            Money.Currency.valueOf(rs.getString("currency")), rs.getBigDecimal("opening_balance"),
            rs.getObject("opening_date", LocalDate.class), rs.getObject("parent_id", UUID.class),
            rs.getBoolean("archived"), rs.getBigDecimal("balance"), cdp, rs.getString("goal_name"),
            rs.getBoolean("savings"), rs.getObject("earmark_due", LocalDate.class));
    }

    private static TransferView mapTransfer(ResultSet rs, int n) throws SQLException {
        return new TransferView(rs.getObject("id", UUID.class), rs.getObject("from_place", UUID.class),
            rs.getObject("to_place", UUID.class), rs.getObject("tx_date", LocalDate.class), rs.getBigDecimal("amount"),
            Money.Currency.valueOf(rs.getString("currency")), rs.getBigDecimal("to_amount"),
            Money.Currency.valueOf(rs.getString("to_currency")), rs.getString("description"),
            rs.getObject("batch_id", UUID.class), rs.getObject("created_by", UUID.class));
    }
}
