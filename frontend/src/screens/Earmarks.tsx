import { useEffect, useState, type FormEvent } from "react";
import { api, messageOf } from "../api";
import { Icon } from "../components/Icon";
import { Shell } from "../components/Shell";
import { amountChange, amountToInput, dateLabel, money, monthNameOf, parseAmount, todayIso } from "../format";
import { useApp } from "../state";
import type { Currency, Earmark, Earmarks as EarmarkList, Place, RepeatUnit } from "../types";

/** Lo que llega desde Plan: «Apartar desde ya» para una categoría y un mes. */
interface Preset { categoryId?: string; dueDate?: string }

const MONTHS = ["ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"];

/**
 * Apartados (PRODUCT.md): sobres ligados a una fecha y a una categoría para juntar desde ya el
 * dinero de un gasto que viene. Lo que tienen se resta de «Te sobra» y, en el mes de su fecha,
 * se suma al presupuesto de su categoría.
 */
export function Earmarks() {
  const { space, categories, touch, version } = useApp();
  const [data, setData] = useState<EarmarkList | null>(null);
  const [places, setPlaces] = useState<Place[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [preset] = useState<Preset | null>(() => (window.history.state as { earmark?: Preset } | null)?.earmark ?? null);
  const [creating, setCreating] = useState(Boolean(preset));
  const [open, setOpen] = useState<string | null>(null);
  const readOnly = Boolean(space?.archived);

  useEffect(() => {
    if (!space) return;
    let cancelled = false;
    Promise.all([
      api.get<EarmarkList>(`/api/spaces/${space.id}/earmarks`),
      api.get<Place[]>(`/api/spaces/${space.id}/places`),
    ]).then(([e, p]) => {
      if (cancelled) return;
      setData(e);
      setPlaces(p);
      setError(null);
    }).catch((e) => !cancelled && setError(messageOf(e, "No se pudieron cargar tus apartados.")));
    return () => {
      cancelled = true;
    };
  }, [space, version]);

  if (!space) return <Shell><p>Cargando…</p></Shell>;

  const done = () => {
    setCreating(false);
    touch();
  };

  return (
    <Shell>
      <h1 className="page-title">Apartados</h1>
      <p className="hint">
        Junta desde ya el dinero de un gasto que viene (el marchamo, el súper de enero). Lo apartado sigue en tu
        cuenta, pero ya no cuenta en «Te sobra»; en el mes de su fecha se suma al presupuesto de su categoría.
      </p>
      {error && <p className="form-error" role="alert">{error}</p>}
      {data === null && !error && (
        <div className="skeleton" aria-hidden="true"><div className="sk-row" /><div className="sk-row" /></div>
      )}

      {data && (
        <p className="overview-line">
          {data.leftoverCrc > 0
            ? <>Este mes te sobran <strong className="figure">{money(data.leftoverCrc, "CRC")}</strong>.</>
            : <>Este mes no te sobra dinero para apartar.</>}
          {data.dueThisMonth > 0 && <> {data.dueThisMonth === 1 ? "Toca apartar en 1." : `Toca apartar en ${data.dueThisMonth}.`}</>}
        </p>
      )}

      {data && data.items.length === 0 && !creating && (
        <section className="empty">
          <p className="empty-title">Todavía no tienes apartados.</p>
          <p>Crea uno para ir juntando, poco a poco o de una vez, lo de un gasto que viene.</p>
          {!readOnly && (
            <button type="button" className="button primary" onClick={() => setCreating(true)}>
              <Icon name="plus" size={18} /> Crear un apartado
            </button>
          )}
        </section>
      )}

      {data && data.items.length > 0 && (
        <ul className="rows earmarks">
          {data.items.map((e) => (
            <EarmarkRow key={e.id} e={e} places={places} open={open === e.id} readOnly={readOnly} spaceId={space.id}
                        leftover={data.leftoverCrc} rate={data.usdRate}
                        onToggle={() => setOpen(open === e.id ? null : e.id)} onChange={touch} />
          ))}
        </ul>
      )}

      {!readOnly && data && (creating ? (
        <NewEarmark spaceId={space.id} places={places} categories={categories.filter((c) => c.group !== "INGRESO" && c.active)}
                    preset={preset} leftover={data.leftoverCrc} rate={data.usdRate}
                    onCancel={() => setCreating(false)} onDone={done} />
      ) : data.items.length > 0 && (
        <div className="actions">
          <button type="button" className="button secondary" onClick={() => setCreating(true)}>
            <Icon name="plus" size={18} /> Nuevo apartado
          </button>
        </div>
      ))}
    </Shell>
  );
}

/** Mensaje calmado cuando lo que sobra no alcanza (no es un error: no bloquea nada). */
function NotEnough({ need, currency, leftover, rate, due, flexible }: {
  need: number; currency: Currency; leftover: number; rate: number | null; due: string; flexible: boolean;
}) {
  const leftoverHere = currency === "CRC" ? leftover : rate ? leftover / rate : 0;
  return (
    <p className="hint small earmark-note" role="status">
      <Icon name="help" size={16} />{" "}
      {leftover > 0 ? (
        <>
          <strong>Hoy no alcanza para todo.</strong> Este mes te sobran{" "}
          <span className="figure">{money(Math.max(leftoverHere, 0), currency)}</span> y este apartado necesita{" "}
          <span className="figure">{money(need, currency)}</span> antes del {dateLabel(due)}. Puedes apartar lo que tengas
          ahora y completar el resto cuando entre más dinero.
        </>
      ) : (
        <>
          <strong>Este mes no te sobra dinero para apartar.</strong> Igual puedes crearlo y empezar a llenarlo cuando
          entre tu próximo ingreso.
        </>
      )}
      {flexible && " Como la fecha se puede mover, también puedes pasarla para más adelante."}
    </p>
  );
}

function repeatText(e: Earmark): string | null {
  if (!e.repeatUnit) return null;
  if (e.repeatUnit === "SEMANAS") return e.repeatEvery === 1 ? "cada semana" : `cada ${e.repeatEvery} semanas`;
  if (e.repeatUnit === "MESES") return e.repeatEvery === 1 ? "cada mes" : e.repeatEvery === 12 ? "cada año" : `cada ${e.repeatEvery} meses`;
  return `en ${(e.repeatMonths ?? []).map((m) => MONTHS[m - 1]).join(", ")}`;
}

function EarmarkRow({ e, places, open, readOnly, spaceId, leftover, rate, onToggle, onChange }: {
  e: Earmark; places: Place[]; open: boolean; readOnly: boolean; spaceId: string; leftover: number;
  rate: number | null; onToggle: () => void; onChange: () => void;
}) {
  const [mode, setMode] = useState<"meter" | "sacar" | "terminar" | "editar" | "soltar" | null>(null);
  const filled = e.target ? Math.min(Math.max(e.balance, 0) / e.target, 1) : null;
  const repeat = repeatText(e);
  return (
    <li className="row earmark">
      <button type="button" className="row-main row-button" aria-expanded={open} onClick={onToggle}>
        <span className="row-name">
          {e.placeName}
          <span className="tag">{dateLabel(e.dueDate)}</span>
        </span>
        <span className="figure">
          {money(e.balance, e.currency)}
          {e.target ? <span className="muted small"> de {money(e.target, e.currency)}</span> : null}
        </span>
        <Icon name={open ? "down" : "right"} size={18} />
      </button>
      <p className="muted small earmark-meta">
        Para {e.categoryName} de {monthNameOf(e.dueDate)}
        {e.strict ? " · fecha fija" : " · se puede aplazar"}
        {repeat && ` · se repite ${repeat}`}
      </p>
      {filled !== null && (
        <span className="row-rule" aria-hidden="true">
          <span className="rule-fill" style={{ "--fill": filled } as React.CSSProperties} />
        </span>
      )}
      <Status e={e} leftover={leftover} rate={rate} />

      {open && !readOnly && (
        <div className="row-tools">
          {e.state !== "TERMINO" && (
            <button type="button" className="button ghost small" onClick={() => setMode("meter")}>Apartar</button>
          )}
          {e.balance > 0 && (
            <button type="button" className="button ghost small" onClick={() => setMode("sacar")}>Saqué dinero de este sobre</button>
          )}
          {e.state !== "JUNTANDO" && (
            <button type="button" className="button ghost small" onClick={() => setMode("terminar")}>Terminar</button>
          )}
          <button type="button" className="button ghost small" onClick={() => setMode("editar")}>
            {!e.strict && e.missing ? "Aplazar o editar" : "Editar"}
          </button>
          <button type="button" className="button ghost small" onClick={() => setMode("soltar")}>Volver a sobre normal</button>
        </div>
      )}
      {open && mode === "meter" && (
        <Move spaceId={spaceId} e={e} places={places} direction="in" onDone={() => { setMode(null); onChange(); }}
              onCancel={() => setMode(null)} />
      )}
      {open && mode === "sacar" && (
        <Move spaceId={spaceId} e={e} places={places} direction="out" onDone={() => { setMode(null); onChange(); }}
              onCancel={() => setMode(null)} />
      )}
      {open && mode === "terminar" && (
        <Finish spaceId={spaceId} e={e} places={places} onDone={() => { setMode(null); onChange(); }}
                onCancel={() => setMode(null)} />
      )}
      {open && mode === "editar" && (
        <Edit spaceId={spaceId} e={e} onDone={() => { setMode(null); onChange(); }} onCancel={() => setMode(null)} />
      )}
      {open && mode === "soltar" && (
        <Release spaceId={spaceId} e={e} onDone={() => { setMode(null); onChange(); }} onCancel={() => setMode(null)} />
      )}
    </li>
  );
}

function Status({ e, leftover, rate }: { e: Earmark; leftover: number; rate: number | null }) {
  if (e.state === "TERMINO") {
    return (
      <p className="hint small">
        Ya pasó su fecha{e.balance > 0 ? <> y quedaron <span className="figure">{money(e.balance, e.currency)}</span></> : ""}.
        Toca «Terminar» para decidir qué hacer{e.repeatUnit ? " y preparar la siguiente vez" : ""}.
      </p>
    );
  }
  if (e.state === "ESTE_MES") {
    return (
      <p className="hint small">
        Este mes es su fecha: lo apartado ya se sumó al presupuesto de {e.categoryName}.
        {e.missing ? (e.strict
          ? <> Faltaron <span className="figure">{money(e.missing, e.currency)}</span>.</>
          : <> Faltan <span className="figure">{money(e.missing, e.currency)}</span>. ¿Lo aplazamos? Toca «Aplazar o editar».</>)
          : null}
      </p>
    );
  }
  if (e.recommended) {
    return (
      <p className="hint small">
        Recomiendo apartar <span className="figure">{money(e.recommended, e.currency)}</span> este mes para llegar a tiempo.
      </p>
    );
  }
  if (e.notEnough && e.needThisMonth) {
    return <NotEnough need={e.needThisMonth} currency={e.currency} leftover={leftover} rate={rate} due={e.dueDate}
                      flexible={!e.strict} />;
  }
  if (e.target && e.balance >= e.target) return <p className="hint small">Ya está todo apartado.</p>;
  if (e.target && e.needThisMonth === 0) return <p className="hint small">Este mes ya apartaste lo que tocaba.</p>;
  return null;
}

/** Meter dinero al sobre (desde otra cuenta) o sacarlo (a otra cuenta): una transferencia. */
function Move({ spaceId, e, places, direction, onDone, onCancel }: {
  spaceId: string; e: Earmark; places: Place[]; direction: "in" | "out"; onDone: () => void; onCancel: () => void;
}) {
  const options = places.filter((p) => !p.archived && p.id !== e.placeId && p.currency === e.currency);
  const [other, setOther] = useState(e.parentId && options.some((p) => p.id === e.parentId) ? e.parentId : options[0]?.id ?? "");
  const [amount, setAmount] = useState(amountToInput(direction === "out" ? e.balance : e.recommended ?? null));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const save = async (ev: FormEvent) => {
    ev.preventDefault();
    const value = parseAmount(amount);
    if (!value || Number(value) <= 0) {
      setError("Escribe cuánto.");
      return;
    }
    if (!other) {
      setError("Elige la cuenta.");
      return;
    }
    setBusy(true);
    try {
      await api.post(`/api/spaces/${spaceId}/transfers`, {
        from: direction === "in" ? other : e.placeId,
        to: direction === "in" ? e.placeId : other,
        date: todayIso(),
        amount: value,
        description: direction === "in" ? `Apartado: ${e.placeName}` : `Saqué de ${e.placeName}`,
      });
      onDone();
    } catch (err) {
      setError(messageOf(err, "No se pudo mover el dinero."));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="place-form inline" onSubmit={save} noValidate>
      <div className="field-row">
        <label className="field grow">
          <span>{direction === "in" ? "¿Cuánto apartas?" : "¿Cuánto sacaste?"}</span>
          <input inputMode="decimal" value={amount} maxLength={18} autoFocus onChange={(ev) => setAmount(amountChange(ev))} />
        </label>
        <label className="field grow">
          <span>{direction === "in" ? "¿De qué cuenta sale?" : "¿A qué cuenta fue?"}</span>
          <select value={other} onChange={(ev) => setOther(ev.target.value)}>
            {options.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
        </label>
      </div>
      {direction === "out" && e.state === "JUNTANDO" && (
        <p className="hint small">Todavía no es el mes de su fecha: sacar ahora es quitar dinero del apartado.</p>
      )}
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="button ghost" onClick={onCancel}>Cancelar</button>
        <button type="submit" className="button primary" disabled={busy}>{direction === "in" ? "Apartar" : "Guardar"}</button>
      </div>
    </form>
  );
}

function Finish({ spaceId, e, places, onDone, onCancel }: {
  spaceId: string; e: Earmark; places: Place[]; onDone: () => void; onCancel: () => void;
}) {
  const [action, setAction] = useState<"DEVOLVER" | "PASAR" | "DEJAR">("DEVOLVER");
  const others = places.filter((p) => !p.archived && p.id !== e.placeId && p.id !== e.parentId && p.currency === e.currency);
  const [toPlace, setToPlace] = useState(others[0]?.id ?? "");
  const [nextDate, setNextDate] = useState("");
  const [error, setError] = useState<string | null>(null);

  const save = async (ev: FormEvent) => {
    ev.preventDefault();
    try {
      await api.post(`/api/spaces/${spaceId}/earmarks/${e.id}/finish`, {
        action,
        toPlace: action === "PASAR" ? toPlace : null,
        nextDate: action === "DEJAR" && !e.repeatUnit ? nextDate || null : null,
      });
      onDone();
    } catch (err) {
      setError(messageOf(err, "No se pudo terminar."));
    }
  };

  return (
    <form className="place-form inline" onSubmit={save} noValidate>
      <fieldset className="goal-home">
        <legend>{e.balance > 0 ? `Quedaron ${money(e.balance, e.currency)}. ¿Qué hacemos?` : "¿Terminamos este apartado?"}</legend>
        {e.balance > 0 && (
          <div className="goal-home-options">
            <label className="check">
              <input type="radio" name={`f-${e.id}`} checked={action === "DEVOLVER"} onChange={() => setAction("DEVOLVER")} />
              <span>Devolverlo a la cuenta</span>
            </label>
            {others.length > 0 && (
              <label className="check">
                <input type="radio" name={`f-${e.id}`} checked={action === "PASAR"} onChange={() => setAction("PASAR")} />
                <span>Pasarlo a otro sobre o cuenta</span>
              </label>
            )}
            <label className="check">
              <input type="radio" name={`f-${e.id}`} checked={action === "DEJAR"} onChange={() => setAction("DEJAR")} />
              <span>Dejarlo para la próxima vez</span>
            </label>
          </div>
        )}
        {action === "PASAR" && (
          <label className="field">
            <span>¿A dónde?</span>
            <select value={toPlace} onChange={(ev) => setToPlace(ev.target.value)}>
              {others.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
            </select>
          </label>
        )}
        {action === "DEJAR" && !e.repeatUnit && (
          <label className="field">
            <span>¿Para cuándo es la próxima vez?</span>
            <input type="date" value={nextDate} min={todayIso()} onChange={(ev) => setNextDate(ev.target.value)} />
          </label>
        )}
        <p className="hint small">
          {e.repeatUnit
            ? `Como se repite ${repeatText(e)}, empieza a juntar para la siguiente vez.`
            : action === "DEJAR" ? "El sobre sigue juntando para la nueva fecha." : "El sobre se guarda en las cuentas archivadas."}
        </p>
      </fieldset>
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="button ghost" onClick={onCancel}>Cancelar</button>
        <button type="submit" className="button primary">Terminar</button>
      </div>
    </form>
  );
}

function Release({ spaceId, e, onDone, onCancel }: { spaceId: string; e: Earmark; onDone: () => void; onCancel: () => void }) {
  const [error, setError] = useState<string | null>(null);
  return (
    <div className="place-form inline">
      <p>
        «{e.placeName}» vuelve a ser un sobre normal: el dinero se queda donde está, deja de restarse de «Te sobra» y no
        se suma al presupuesto de {e.categoryName}.
      </p>
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="button ghost" onClick={onCancel}>No</button>
        <button type="button" className="button primary" onClick={async () => {
          try {
            await api.del(`/api/spaces/${spaceId}/earmarks/${e.id}`);
            onDone();
          } catch (err) {
            setError(messageOf(err, "No se pudo cambiar."));
          }
        }}>Sí, volver a sobre normal</button>
      </div>
    </div>
  );
}

// --- Formulario: fecha, monto, si se puede mover y cómo se repite -------------------------------

interface Rules {
  categoryId: string;
  dueDate: string;
  target: string;
  strict: boolean;
  repeat: "NO" | RepeatUnit;
  every: string;
  months: number[];
}

function RulesFields({ rules, set, categories, idPrefix }: {
  rules: Rules; set: (r: Rules) => void; categories: { id: string; name: string }[]; idPrefix: string;
}) {
  return (
    <>
      <div className="field-row">
        <label className="field grow">
          <span>¿Para qué gasto?</span>
          <select value={rules.categoryId} onChange={(ev) => set({ ...rules, categoryId: ev.target.value })}>
            <option value="">Elige una categoría</option>
            {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select>
        </label>
        <label className="field">
          <span>¿Para cuándo?</span>
          <input type="date" value={rules.dueDate} onChange={(ev) => set({ ...rules, dueDate: ev.target.value })} />
        </label>
      </div>
      <label className="field">
        <span>¿Cuánto quieres juntar? (opcional)</span>
        <input inputMode="decimal" value={rules.target} maxLength={18} placeholder="80.000"
               onChange={(ev) => set({ ...rules, target: amountChange(ev) })} />
      </label>
      <fieldset className="goal-home">
        <legend>¿La fecha se puede mover?</legend>
        <div className="goal-home-options">
          <label className="check">
            <input type="radio" name={`${idPrefix}-strict`} checked={rules.strict} onChange={() => set({ ...rules, strict: true })} />
            <span>No, tiene que estar ese día</span>
          </label>
          <label className="check">
            <input type="radio" name={`${idPrefix}-strict`} checked={!rules.strict} onChange={() => set({ ...rules, strict: false })} />
            <span>Sí, se puede aplazar</span>
          </label>
        </div>
        <p className="hint small">Si no alcanza para todos, la app recomienda primero los que tienen fecha fija.</p>
      </fieldset>
      <div className="field">
        <span>¿Se repite?</span>
        <select value={rules.repeat} onChange={(ev) => set({ ...rules, repeat: ev.target.value as Rules["repeat"] })}>
          <option value="NO">No se repite</option>
          <option value="SEMANAS">Cada cierto número de semanas</option>
          <option value="MESES">Cada cierto número de meses</option>
          <option value="MESES_FIJOS">Ese día, en los meses que elija</option>
        </select>
      </div>
      {(rules.repeat === "SEMANAS" || rules.repeat === "MESES") && (
        <label className="field">
          <span>Cada cuántas {rules.repeat === "SEMANAS" ? "semanas" : "meses"}</span>
          <input inputMode="numeric" value={rules.every} maxLength={2}
                 onChange={(ev) => set({ ...rules, every: ev.target.value.replace(/\D/g, "") })} />
        </label>
      )}
      {rules.repeat === "MESES_FIJOS" && (
        <div className="chip-row wrap" role="group" aria-label="Meses en que se repite">
          {MONTHS.map((m, i) => (
            <button key={m} type="button" className="chip" aria-pressed={rules.months.includes(i + 1)}
                    onClick={() => set({ ...rules, months: rules.months.includes(i + 1)
                      ? rules.months.filter((x) => x !== i + 1) : [...rules.months, i + 1] })}>
              {m}
            </button>
          ))}
        </div>
      )}
    </>
  );
}

/** Lo que va a la API (o un mensaje si falta algo). */
function rulesBody(r: Rules): { body: Record<string, unknown> } | { error: string } {
  if (!r.categoryId) return { error: "Elige para qué gasto es." };
  if (!r.dueDate) return { error: "Elige la fecha." };
  const target = r.target.trim() ? parseAmount(r.target) : null;
  if (r.target.trim() && (!target || Number(target) <= 0)) return { error: "Revisa el monto a juntar." };
  let repeat: Record<string, unknown> | null = null;
  if (r.repeat === "SEMANAS" || r.repeat === "MESES") {
    const every = Number(r.every);
    if (!every || every < 1 || every > 52) return { error: "¿Cada cuánto se repite? Entre 1 y 52." };
    repeat = { unit: r.repeat, every };
  } else if (r.repeat === "MESES_FIJOS") {
    if (r.months.length === 0) return { error: "Elige al menos un mes." };
    repeat = { unit: r.repeat, months: r.months };
  }
  return { body: { categoryId: r.categoryId, dueDate: r.dueDate, target, strict: r.strict, repeat } };
}

function NewEarmark({ spaceId, places, categories, preset, leftover, rate, onCancel, onDone }: {
  spaceId: string; places: Place[]; categories: { id: string; name: string }[]; preset: Preset | null;
  leftover: number; rate: number | null; onCancel: () => void; onDone: () => void;
}) {
  const accounts = places.filter((p) => !p.archived && p.kind !== "SOBRE" && p.kind !== "CDP" && !p.savings);
  const sobres = places.filter((p) => !p.archived && p.kind === "SOBRE" && !p.savings && !p.goalName);
  const [home, setHome] = useState<"NUEVO" | "EXISTE">("NUEVO");
  const [name, setName] = useState("");
  const [parentId, setParentId] = useState(accounts[0]?.id ?? "");
  const [placeId, setPlaceId] = useState(sobres[0]?.id ?? "");
  const [rules, setRules] = useState<Rules>({
    categoryId: preset?.categoryId ?? "", dueDate: preset?.dueDate ?? "", target: "", strict: true,
    repeat: "NO", every: "1", months: [],
  });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // Si la fecha cae este mes y lo que sobra no alcanza para el monto, se avisa (sin bloquear).
  const currency = (home === "NUEVO" ? accounts.find((p) => p.id === parentId) : sobres.find((p) => p.id === placeId))?.currency ?? "CRC";
  const target = Number(parseAmount(rules.target) ?? 0);
  const thisMonth = rules.dueDate && rules.dueDate.slice(0, 7) === todayIso().slice(0, 7);
  const leftoverHere = currency === "CRC" ? leftover : rate ? leftover / rate : 0;
  const short = thisMonth && target > 0 && target > leftoverHere;

  const save = async (ev: FormEvent) => {
    ev.preventDefault();
    const r = rulesBody(rules);
    if ("error" in r) {
      setError(r.error);
      return;
    }
    if (home === "NUEVO" && (!name.trim() || !parentId)) {
      setError("Ponle nombre al sobre y elige en qué cuenta va.");
      return;
    }
    if (home === "EXISTE" && !placeId) {
      setError("Elige el sobre.");
      return;
    }
    setBusy(true);
    try {
      await api.post(`/api/spaces/${spaceId}/earmarks`, {
        ...r.body,
        ...(home === "NUEVO" ? { name: name.trim(), parentId } : { placeId }),
      });
      onDone();
    } catch (err) {
      setError(messageOf(err, "No se pudo crear el apartado."));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="place-form inline" onSubmit={save} noValidate>
      <h2 className="section-title">Nuevo apartado</h2>
      <fieldset className="goal-home">
        <legend>¿Dónde va el dinero?</legend>
        <div className="goal-home-options">
          <label className="check">
            <input type="radio" name="e-home" checked={home === "NUEVO"} onChange={() => setHome("NUEVO")} />
            <span>En un sobre nuevo dentro de una cuenta</span>
          </label>
          {sobres.length > 0 && (
            <label className="check">
              <input type="radio" name="e-home" checked={home === "EXISTE"} onChange={() => setHome("EXISTE")} />
              <span>En un sobre que ya tengo</span>
            </label>
          )}
        </div>
        {home === "NUEVO" ? (
          <div className="field-row">
            <label className="field grow">
              <span>Nombre del sobre</span>
              <input value={name} maxLength={40} placeholder="Marchamo" onChange={(ev) => setName(ev.target.value)} />
            </label>
            <label className="field grow">
              <span>¿En qué cuenta?</span>
              <select value={parentId} onChange={(ev) => setParentId(ev.target.value)}>
                {accounts.map((p) => <option key={p.id} value={p.id}>{p.name} ({p.currency === "USD" ? "$" : "₡"})</option>)}
              </select>
            </label>
          </div>
        ) : (
          <label className="field">
            <span>Sobre</span>
            <select value={placeId} onChange={(ev) => setPlaceId(ev.target.value)}>
              {sobres.map((p) => <option key={p.id} value={p.id}>{p.name} · {money(p.balance, p.currency)}</option>)}
            </select>
          </label>
        )}
      </fieldset>
      <RulesFields rules={rules} set={setRules} categories={categories} idPrefix="new" />
      {short && (
        <NotEnough need={target} currency={currency} leftover={leftover} rate={rate} due={rules.dueDate} flexible={!rules.strict} />
      )}
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="button ghost" onClick={onCancel}>Cancelar</button>
        <button type="submit" className="button primary" disabled={busy}>{busy ? "Creando…" : "Crear apartado"}</button>
      </div>
    </form>
  );
}

function Edit({ spaceId, e, onDone, onCancel }: { spaceId: string; e: Earmark; onDone: () => void; onCancel: () => void }) {
  const { categories } = useApp();
  const [rules, setRules] = useState<Rules>({
    categoryId: e.categoryId, dueDate: e.dueDate, target: amountToInput(e.target), strict: e.strict,
    repeat: e.repeatUnit ?? "NO", every: String(e.repeatEvery ?? 1), months: e.repeatMonths ?? [],
  });
  const [error, setError] = useState<string | null>(null);
  const save = async (ev: FormEvent) => {
    ev.preventDefault();
    const r = rulesBody(rules);
    if ("error" in r) {
      setError(r.error);
      return;
    }
    try {
      await api.put(`/api/spaces/${spaceId}/earmarks/${e.id}`, r.body);
      onDone();
    } catch (err) {
      setError(messageOf(err, "No se pudo guardar."));
    }
  };
  return (
    <form className="place-form inline" onSubmit={save} noValidate>
      <RulesFields rules={rules} set={setRules} idPrefix={`e-${e.id}`}
                   categories={categories.filter((c) => c.group !== "INGRESO" && (c.active || c.id === e.categoryId))} />
      {error && <p className="form-error" role="alert">{error}</p>}
      <div className="actions">
        <button type="button" className="button ghost" onClick={onCancel}>Cancelar</button>
        <button type="submit" className="button primary">Guardar</button>
      </div>
    </form>
  );
}
