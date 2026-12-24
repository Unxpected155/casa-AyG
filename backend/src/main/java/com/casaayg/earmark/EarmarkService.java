package com.casaayg.earmark;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.casaayg.domain.Money;
import com.casaayg.domain.Text.PlaceName;
import com.casaayg.health.HealthService;
import com.casaayg.place.PlaceService;
import com.casaayg.place.PlaceService.NewPlace;
import com.casaayg.place.PlaceService.NewTransfer;
import com.casaayg.place.PlaceService.PlaceView;
import com.casaayg.shared.security.CurrentUser;
import com.casaayg.shared.web.ConflictException;
import com.casaayg.shared.web.NotFoundException;
import com.casaayg.space.Spaces;

/**
 * Apartados (V35, PRODUCT.md «Apartados»): un sobre ligado a una fecha y a una categoría de gasto
 * para juntar el dinero de un gasto futuro. Meter y sacar dinero son transferencias normales; este
 * servicio guarda el apartado, calcula la recomendación del mes y cierra cada repetición.
 */
@Service
public class EarmarkService {

    static final ZoneId COSTA_RICA = ZoneId.of("America/Costa_Rica");

    public enum RepeatUnit { SEMANAS, MESES, MESES_FIJOS }

    /** Cómo se repite (null = no se repite). */
    public record Repeat(RepeatUnit unit, Integer every, List<Integer> months) {
        public Repeat {
            if (unit == null) {
                throw new IllegalArgumentException("repetición inválida");
            }
            if (unit == RepeatUnit.MESES_FIJOS) {
                if (months == null || months.isEmpty() || months.size() > 12 || every != null
                        || months.stream().anyMatch(m -> m == null || m < 1 || m > 12)) {
                    throw new IllegalArgumentException("meses inválidos");
                }
                months = List.copyOf(new TreeSet<>(months));
            } else if (every == null || every < 1 || every > 52 || (months != null && !months.isEmpty())) {
                throw new IllegalArgumentException("cada cuánto inválido");
            } else {
                months = null;
            }
        }
    }

    /** Dónde vive el dinero: un sobre que ya existe, o uno nuevo dentro de una cuenta. */
    public record NewEarmark(UUID placeId, PlaceName newName, UUID parentId, UUID categoryId, LocalDate dueDate,
                             BigDecimal target, boolean strict, Repeat repeat) {}

    public record EarmarkChanges(UUID categoryId, LocalDate dueDate, BigDecimal target, boolean strict,
                                 Repeat repeat) {}

    /** Qué hacer con lo que quedó en el sobre al terminar. */
    public enum FinishAction { DEVOLVER, PASAR, DEJAR }

    /**
     * Un apartado con sus números. Montos en la moneda del sobre.
     * {@code needThisMonth}: lo que toca apartar este mes para llegar a la meta (null sin meta).
     * {@code recommended}: lo que la app recomienda apartar este mes según lo que sobra (null si no
     * alcanza o no hay meta). {@code missing}: cuánto faltó, si la fecha ya llegó y no se juntó todo.
     */
    public record EarmarkView(UUID id, UUID placeId, String placeName, UUID parentId, Money.Currency currency,
                              BigDecimal balance, UUID categoryId, String categoryName, LocalDate dueDate,
                              BigDecimal target, boolean strict, RepeatUnit repeatUnit, Integer repeatEvery,
                              List<Integer> repeatMonths, String state, BigDecimal addedThisMonth,
                              BigDecimal needThisMonth, BigDecimal recommended, boolean notEnough,
                              BigDecimal missing) {}

    /**
     * La lista y su contexto. {@code leftoverCrc}: «Te sobra» hoy, en colones. {@code dueThisMonth}:
     * cuántos tocan este mes (tienen algo por apartar).
     */
    public record Earmarks(BigDecimal leftoverCrc, BigDecimal usdRate, int dueThisMonth, List<EarmarkView> items) {}

    private final JdbcClient jdbc;
    private final Spaces spaces;
    private final PlaceService places;
    private final HealthService health;

    EarmarkService(JdbcClient jdbc, Spaces spaces, PlaceService places, HealthService health) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.places = places;
        this.health = health;
    }

    private static final String SELECT = """
        SELECT e.id, e.place_id, p.name AS place_name, p.parent_id, p.currency,
               place_balance(p.id, ?) AS balance,
               e.category_id, c.name AS category_name, e.due_date, e.target, e.strict,
               e.repeat_unit, e.repeat_every, e.repeat_months,
               -- Lo que entró neto al sobre este mes (meter menos sacar), sin contar el mes de la fecha.
               COALESCE((SELECT sum(COALESCE(x.to_amount, x.amount)) FROM transfer x WHERE x.to_place = p.id
                          AND x.tx_date >= ? AND x.tx_date < ?), 0)
             - COALESCE((SELECT sum(x.amount) FROM transfer x WHERE x.from_place = p.id
                          AND x.tx_date >= ? AND x.tx_date < ?), 0) AS added_month,
               -- Lo que ya se usó: lo que salió del sobre desde que empezó el mes de su fecha. Se cuenta
               -- desde que nació esta repetición: lo que usó la anterior no es de esta.
               COALESCE((SELECT sum(x.amount) FROM transfer x WHERE x.from_place = p.id AND x.created_at > e.created_at
                          AND x.tx_date >= date_trunc('month', e.due_date)::date AND x.tx_date <= ?), 0)
             + COALESCE((SELECT sum(t.amount) FROM transaction t JOIN category tc ON tc.id = t.category_id
                          WHERE t.place_id = p.id AND tc.category_group <> 'INGRESO' AND t.created_at > e.created_at
                          AND t.tx_date >= date_trunc('month', e.due_date)::date AND t.tx_date <= ?), 0) AS used
          FROM earmark e
          JOIN place p ON p.id = e.place_id AND p.space_id = e.space_id
          JOIN category c ON c.id = e.category_id AND c.space_id = e.space_id""";

    @Transactional(readOnly = true)
    public Earmarks list(UUID spaceId) {
        spaces.requireMember(spaceId);
        LocalDate today = LocalDate.now(COSTA_RICA);
        YearMonth month = YearMonth.from(today);
        BigDecimal rate = jdbc.sql("SELECT usd_sell_rate(?)").param(today)
            .query(BigDecimal.class).optional().orElse(null);
        BigDecimal leftover = health.health(spaceId).money().leftover();
        List<Row> rows = jdbc.sql(SELECT + " WHERE e.space_id = ? AND e.status = 'ACTIVO' ORDER BY e.due_date, p.name")
            .params(today, month.atDay(1), month.plusMonths(1).atDay(1), month.atDay(1), month.plusMonths(1).atDay(1),
                today, today, spaceId)
            .query(EarmarkService::mapRow).list();
        List<EarmarkView> items = recommend(rows, month, leftover, rate);
        int due = (int) items.stream().filter(e -> e.needThisMonth() != null && e.needThisMonth().signum() > 0).count();
        return new Earmarks(leftover, rate, due, items);
    }

    @Transactional
    public EarmarkView create(UUID spaceId, NewEarmark e) {
        spaces.requireWritable(spaceId);
        LocalDate today = LocalDate.now(COSTA_RICA);
        checkDue(e.dueDate(), today);
        UUID placeId = e.placeId();
        if (placeId == null) {
            if (e.newName() == null || e.parentId() == null) {
                throw new IllegalArgumentException("sobre requerido");
            }
            PlaceView parent = places.list(spaceId).stream().filter(p -> p.id().equals(e.parentId()) && !p.archived())
                .findFirst().orElseThrow(NotFoundException::new);
            placeId = places.create(spaceId, new NewPlace(e.newName(), PlaceService.Kind.SOBRE,
                new Money(BigDecimal.ZERO, parent.currency()), today, parent.id(), false)).id();
        } else {
            PlaceView place = places.list(spaceId).stream().filter(p -> p.id().equals(e.placeId()) && !p.archived())
                .findFirst().orElseThrow(NotFoundException::new);
            if (place.kind() != PlaceService.Kind.SOBRE || place.savings()) {
                throw new ConflictException("Un apartado va en un sobre que no sea de ahorro.");
            }
            if (place.goalName() != null) {
                throw new ConflictException("Este sobre ya es de una meta.");
            }
        }
        Money.Currency currency = places.requirePlace(spaceId, placeId, false);
        requireExpenseCategory(spaceId, e.categoryId());
        BigDecimal target = target(e.target(), currency);
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM earmark WHERE place_id = ? AND status = 'ACTIVO')")
                .param(placeId).query(Boolean.class).single()) {
            throw new ConflictException("Este sobre ya es un apartado.");
        }
        UUID id = insert(spaceId, placeId, e.categoryId(), e.dueDate(), target, e.strict(), e.repeat(), today);
        return find(spaceId, id);
    }

    @Transactional
    public EarmarkView update(UUID spaceId, UUID id, EarmarkChanges c) {
        spaces.requireWritable(spaceId);
        EarmarkView current = find(spaceId, id);
        if (!c.dueDate().equals(current.dueDate())) {
            checkDue(c.dueDate(), LocalDate.now(COSTA_RICA));
        }
        requireExpenseCategory(spaceId, c.categoryId());
        Repeat r = c.repeat();
        jdbc.sql("""
                UPDATE earmark SET category_id = ?, due_date = ?, target = ?, strict = ?,
                                   repeat_unit = ?, repeat_every = ?, repeat_months = CAST(? AS smallint[])
                 WHERE id = ? AND space_id = ? AND status = 'ACTIVO'""")
            .params(c.categoryId(), c.dueDate(), target(c.target(), current.currency()), c.strict(),
                r == null ? null : r.unit().name(), r == null ? null : r.every(), months(r), id, spaceId)
            .update();
        return find(spaceId, id);
    }

    /**
     * Vuelve a ser un sobre normal: el dinero se queda donde está. Si su mes todavía no llegó, el
     * apartado se borra (nunca se sumó a un presupuesto); si ya llegó, se cierra y el mes conserva
     * sus números.
     */
    @Transactional
    public void release(UUID spaceId, UUID id) {
        spaces.requireWritable(spaceId);
        EarmarkView e = find(spaceId, id);
        YearMonth now = YearMonth.now(COSTA_RICA);
        if (YearMonth.from(e.dueDate()).isAfter(now)) {
            jdbc.sql("DELETE FROM earmark WHERE id = ? AND space_id = ?").params(id, spaceId).update();
        } else {
            close(spaceId, id);
        }
    }

    /**
     * Terminar la repetición actual (desde el mes de su fecha): lo que quedó se devuelve a la cuenta,
     * se pasa a otro sobre o se deja para la próxima vez. Si se repite, nace la siguiente; si no y el
     * sobre quedó vacío, se archiva.
     */
    @Transactional
    public EarmarkView finish(UUID spaceId, UUID id, FinishAction action, UUID toPlace, LocalDate nextDate) {
        spaces.requireWritable(spaceId);
        EarmarkView e = find(spaceId, id);
        LocalDate today = LocalDate.now(COSTA_RICA);
        if (YearMonth.from(e.dueDate()).isAfter(YearMonth.from(today))) {
            throw new ConflictException("Este apartado todavía no llega a su mes.");
        }
        BigDecimal left = e.balance().max(BigDecimal.ZERO);
        if (action != FinishAction.DEJAR && left.signum() > 0) {
            UUID target = action == FinishAction.DEVOLVER ? e.parentId() : toPlace;
            if (target == null) {
                throw new IllegalArgumentException("destino requerido");
            }
            places.transfer(spaceId, new NewTransfer(e.placeId(), target, today, left,
                "Lo que quedó de " + e.placeName()));
            left = BigDecimal.ZERO;
        }
        close(spaceId, id);
        Repeat repeat = e.repeatUnit() == null ? null : new Repeat(e.repeatUnit(), e.repeatEvery(), e.repeatMonths());
        LocalDate next = repeat != null ? nextDate(e.dueDate(), repeat, today)
            : action == FinishAction.DEJAR ? nextDate : null;
        if (next == null) {
            if (action == FinishAction.DEJAR) {
                throw new IllegalArgumentException("fecha requerida");
            }
            if (left.signum() == 0) {
                jdbc.sql("UPDATE place SET archived = true WHERE id = ? AND space_id = ?").params(e.placeId(), spaceId)
                    .update();
            }
            return null;
        }
        checkDue(next, today);
        UUID newId = insert(spaceId, e.placeId(), e.categoryId(), next, e.target(), e.strict(), repeat, today);
        return find(spaceId, newId);
    }

    // --- Recomendación del mes -----------------------------------------------------------------

    record Row(UUID id, UUID placeId, String placeName, UUID parentId, Money.Currency currency, BigDecimal balance,
               UUID categoryId, String categoryName, LocalDate dueDate, BigDecimal target, boolean strict,
               RepeatUnit unit, Integer every, List<Integer> months, BigDecimal addedThisMonth, BigDecimal used) {}

    /**
     * Lo que toca este mes = (meta − lo que había al empezar el mes) ÷ meses que quedan antes de la
     * fecha, menos lo ya apartado este mes. Si la fecha es este mes, todo lo que falta por juntar: lo
     * que ya se sacó para usarlo también se juntó, y no se vuelve a pedir. Lo que sobra
     * se reparte primero entre los estrictos por fecha y después entre los flexibles: si a uno no le
     * alcanza, no se le recomienda nada (la persona escribe su cifra).
     */
    static List<EarmarkView> recommend(List<Row> rows, YearMonth month, BigDecimal leftoverCrc, BigDecimal rate) {
        BigDecimal pool = leftoverCrc == null ? BigDecimal.ZERO : leftoverCrc.max(BigDecimal.ZERO);
        List<Row> order = new ArrayList<>(rows);
        order.sort(Comparator.comparing((Row r) -> !r.strict()).thenComparing(Row::dueDate));
        java.util.Map<UUID, EarmarkView> out = new java.util.HashMap<>();
        for (Row r : order) {
            YearMonth due = YearMonth.from(r.dueDate());
            String state = due.isAfter(month) ? "JUNTANDO" : due.equals(month) ? "ESTE_MES" : "TERMINO";
            BigDecimal need = null;
            BigDecimal recommended = null;
            boolean notEnough = false;
            BigDecimal missing = null;
            // Todo lo que se juntó: lo que hay más lo que ya se usó desde el mes de su fecha.
            BigDecimal collected = r.balance().max(BigDecimal.ZERO).add(r.used());
            if (r.target() != null && !due.isBefore(month)) {
                BigDecimal startBalance = r.balance().subtract(r.addedThisMonth());
                long monthsLeft = Math.max(1, ChronoUnit.MONTHS.between(month, due));
                BigDecimal perMonth = r.target().subtract(startBalance).max(BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(monthsLeft), 0, RoundingMode.CEILING);
                need = perMonth.subtract(r.addedThisMonth()).max(BigDecimal.ZERO)
                    .min(r.target().subtract(r.balance()).max(BigDecimal.ZERO));
                if (due.equals(month)) {
                    need = r.target().subtract(collected).max(BigDecimal.ZERO);
                }
                if (need.signum() > 0) {
                    BigDecimal needCrc = r.currency() == Money.Currency.CRC ? need
                        : rate == null ? null : need.multiply(rate);
                    if (needCrc != null && needCrc.compareTo(pool) <= 0) {
                        recommended = need;
                        pool = pool.subtract(needCrc);
                    } else {
                        notEnough = true;
                    }
                }
            }
            if (r.target() != null && !due.isAfter(month) && collected.compareTo(r.target()) < 0) {
                missing = r.target().subtract(collected);
            }
            out.put(r.id(), new EarmarkView(r.id(), r.placeId(), r.placeName(), r.parentId(), r.currency(),
                r.balance(), r.categoryId(), r.categoryName(), r.dueDate(), r.target(), r.strict(), r.unit(), r.every(),
                r.months(), state, r.addedThisMonth(), need, recommended, notEnough, missing));
        }
        return rows.stream().map(r -> out.get(r.id())).toList();
    }

    /** La fecha de la siguiente repetición: la primera después de la anterior que no sea pasada. */
    static LocalDate nextDate(LocalDate previous, Repeat repeat, LocalDate today) {
        LocalDate next = previous;
        for (int i = 0; i < 1000; i++) {
            next = switch (repeat.unit()) {
                case SEMANAS -> next.plusWeeks(repeat.every());
                case MESES -> previous.plusMonths((long) repeat.every() * (i + 1));
                case MESES_FIJOS -> nextFixedMonth(next, previous.getDayOfMonth(), repeat.months());
            };
            if (!next.isBefore(today)) {
                return next;
            }
        }
        throw new IllegalStateException("sin siguiente fecha");
    }

    private static LocalDate nextFixedMonth(LocalDate from, int day, List<Integer> months) {
        Set<Integer> set = new TreeSet<>(months);
        YearMonth m = YearMonth.from(from).plusMonths(1);
        while (!set.contains(m.getMonthValue())) {
            m = m.plusMonths(1);
        }
        return m.atDay(Math.min(day, m.lengthOfMonth()));
    }

    // --- Utilidades ----------------------------------------------------------------------------

    private UUID insert(UUID spaceId, UUID placeId, UUID categoryId, LocalDate due, BigDecimal target, boolean strict,
                        Repeat r, LocalDate today) {
        return jdbc.sql("""
                INSERT INTO earmark (space_id, created_by, place_id, category_id, due_date, target, strict,
                                     repeat_unit, repeat_every, repeat_months, starts_on)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS smallint[]), ?) RETURNING id""")
            .params(spaceId, CurrentUser.require(), placeId, categoryId, due, target, strict,
                r == null ? null : r.unit().name(), r == null ? null : r.every(), months(r), today)
            .query(UUID.class).single();
    }

    private static String months(Repeat r) {
        if (r == null || r.months() == null) {
            return null;
        }
        return "{" + String.join(",", r.months().stream().map(String::valueOf).toList()) + "}";
    }

    private void close(UUID spaceId, UUID id) {
        jdbc.sql("UPDATE earmark SET status = 'CERRADO', closed_at = now() WHERE id = ? AND space_id = ? AND status = 'ACTIVO'")
            .params(id, spaceId).update();
    }

    private void requireExpenseCategory(UUID spaceId, UUID categoryId) {
        String group = jdbc.sql("SELECT category_group FROM category WHERE id = ? AND space_id = ?")
            .params(categoryId, spaceId).query(String.class).optional().orElseThrow(NotFoundException::new);
        if ("INGRESO".equals(group)) {
            throw new IllegalArgumentException("categoría de gasto requerida");
        }
    }

    private static BigDecimal target(BigDecimal raw, Money.Currency currency) {
        if (raw == null) {
            return null;
        }
        BigDecimal value = new Money(raw, currency).amount();
        return value.signum() == 0 ? null : value;
    }

    /** Desde este mes y hasta 5 años adelante. */
    private static void checkDue(LocalDate due, LocalDate today) {
        if (due == null || YearMonth.from(due).isBefore(YearMonth.from(today)) || due.isAfter(today.plusYears(5))) {
            throw new IllegalArgumentException("fecha fuera de rango");
        }
    }

    EarmarkView find(UUID spaceId, UUID id) {
        LocalDate today = LocalDate.now(COSTA_RICA);
        YearMonth month = YearMonth.from(today);
        Row row = jdbc.sql(SELECT + " WHERE e.id = ? AND e.space_id = ? AND e.status = 'ACTIVO'")
            .params(today, month.atDay(1), month.plusMonths(1).atDay(1), month.atDay(1), month.plusMonths(1).atDay(1),
                today, today, id, spaceId)
            .query(EarmarkService::mapRow).optional().orElseThrow(NotFoundException::new);
        return recommend(List.of(row), month, BigDecimal.ZERO, null).get(0);
    }

    private static Row mapRow(ResultSet rs, int n) throws SQLException {
        String unit = rs.getString("repeat_unit");
        Array arr = rs.getArray("repeat_months");
        List<Integer> months = null;
        if (arr != null) {
            months = new ArrayList<>();
            for (Object o : (Object[]) arr.getArray()) {
                months.add(((Number) o).intValue());
            }
        }
        LocalDate due = rs.getObject("due_date", LocalDate.class);
        BigDecimal added = rs.getBigDecimal("added_month");
        return new Row(rs.getObject("id", UUID.class), rs.getObject("place_id", UUID.class), rs.getString("place_name"),
            rs.getObject("parent_id", UUID.class), Money.Currency.valueOf(rs.getString("currency").strip()),
            rs.getBigDecimal("balance"), rs.getObject("category_id", UUID.class), rs.getString("category_name"), due,
            rs.getBigDecimal("target"), rs.getBoolean("strict"), unit == null ? null : RepeatUnit.valueOf(unit),
            rs.getObject("repeat_every", Integer.class), months, added == null ? BigDecimal.ZERO : added,
            rs.getBigDecimal("used"));
    }
}
