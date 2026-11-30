import { useState, type FormEvent } from "react";
import { api, messageOf } from "../api";
import { Mark } from "../components/Mark";
import { amountChange, money, parseAmount, todayIso } from "../format";
import { navigate } from "../router";
import { useApp } from "../state";
import type { Category, Currency, PlaceKind } from "../types";

/**
 * El asistente del primer día (PRODUCT.md, «Primer uso y ritmo»): en una página propia, con
 * «Atrás» y «Saltar» en cada paso. Deja listas las cuentas y los pagos fijos con las mismas reglas
 * de siempre (crea por la API), y termina mostrando el «Hoy tienes» real. Se puede dejar para
 * después; se vuelve a abrir desde Más → Guía.
 */
type Step = "hola" | "instalar" | "cuentas" | "pagos" | "listo";

const standalone = () =>
  window.matchMedia("(display-mode: standalone)").matches || (navigator as { standalone?: boolean }).standalone === true;
const isIos = () => /iPhone|iPad|iPod/.test(navigator.userAgent);
const isAndroid = () => /Android/.test(navigator.userAgent);

interface AccountDraft { kind: PlaceKind; name: string; currency: Currency; balance: string }
interface PaymentDraft { name: string; amount: string; day: string; categoryId: string }

const KINDS: { kind: PlaceKind; label: string; name: string }[] = [
  { kind: "BANCO", label: "Banco", name: "Mi banco" },
  { kind: "EFECTIVO", label: "Efectivo", name: "Efectivo" },
  { kind: "CDP", label: "CDP", name: "Mi CDP" },
];

const PAYMENTS = ["Alquiler", "Luz", "Agua", "Internet", "Teléfono"];

/** En qué categoría va cada pago sugerido (si la categoría existe con ese nombre). */
function categoryFor(name: string, categories: Category[]): string {
  const active = categories.filter((c) => c.active && c.group !== "INGRESO");
  const byName = (prefix: string) => active.find((c) => c.name.toLowerCase().startsWith(prefix))?.id;
  const home = name === "Alquiler" ? byName("vivienda") : byName("servicios");
  return home ?? active.find((c) => c.group === "NECESIDAD")?.id ?? active[0]?.id ?? "";
}

export function Welcome() {
  const { session, space, places, categories, seeHint, touch } = useApp();
  const firstName = session.kind === "ready" ? session.me.displayName.split(" ")[0] : "";
  const steps: Step[] = ["hola", ...(standalone() ? [] : ["instalar" as Step]), "cuentas", "pagos", "listo"];
  const [step, setStep] = useState<Step>("hola");
  const [accounts, setAccounts] = useState<AccountDraft[]>([]);
  const [payments, setPayments] = useState<PaymentDraft[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState({ accounts: 0, payments: 0 });

  const index = steps.indexOf(step);
  const numbered: Step[] = steps.filter((s) => s !== "hola" && s !== "listo");
  const position = numbered.indexOf(step);
  const next = () => { setError(null); setStep(steps[Math.min(index + 1, steps.length - 1)]!); window.scrollTo({ top: 0 }); };
  const back = () => { setError(null); setStep(steps[Math.max(index - 1, 0)]!); window.scrollTo({ top: 0 }); };
  const later = () => { seeHint("BIENVENIDA"); navigate("/", true); };
  const finish = () => { seeHint("BIENVENIDA"); touch(); navigate("/", true); };

  const saveAccounts = async (event: FormEvent) => {
    event.preventDefault();
    if (accounts.length === 0) return next();
    for (const a of accounts) {
      if (!a.name.trim()) return setError("Ponle un nombre a cada cuenta, por ejemplo BAC colones.");
      if (a.balance.trim() && parseAmount(a.balance) === null) return setError(`Revisa el saldo de ${a.name}.`);
    }
    setBusy(true);
    setError(null);
    try {
      for (const a of accounts) {
        await api.post(`/api/spaces/${space!.id}/places`, {
          name: a.name.trim(), kind: a.kind, currency: a.currency,
          openingBalance: a.balance.trim() ? parseAmount(a.balance) : "0", openingDate: todayIso(),
        });
      }
      setCreated((c) => ({ ...c, accounts: c.accounts + accounts.length }));
      setAccounts([]);
      touch();
      next();
    } catch (e) {
      setError(messageOf(e, "No se pudieron guardar las cuentas."));
    } finally {
      setBusy(false);
    }
  };

  const savePayments = async (event: FormEvent) => {
    event.preventDefault();
    if (payments.length === 0) return next();
    for (const p of payments) {
      if (!p.name.trim()) return setError("Ponle nombre a cada pago, por ejemplo Gimnasio.");
      if (p.amount.trim() && !parseAmount(p.amount)) return setError(`Revisa el monto de ${p.name}.`);
      const day = p.day.trim() ? Number(p.day) : null;
      if (day !== null && !(Number.isInteger(day) && day >= 1 && day <= 31)) return setError(`El día de ${p.name} va de 1 a 31.`);
      if (!p.categoryId) return setError("Primero hace falta una categoría de gasto: créala en Plan.");
    }
    setBusy(true);
    setError(null);
    try {
      for (const p of payments) {
        const day = p.day.trim() ? Number(p.day) : null;
        await api.post(`/api/spaces/${space!.id}/recurring`, {
          name: p.name.trim(), categoryId: p.categoryId, placeId: null, dueDay: day,
          expectedAmount: p.amount.trim() ? parseAmount(p.amount) : null, currency: "CRC",
          notifyDaysBefore: day ? 1 : 0, active: true,
        });
      }
      setCreated((c) => ({ ...c, payments: c.payments + payments.length }));
      setPayments([]);
      touch();
      next();
    } catch (e) {
      setError(messageOf(e, "No se pudieron guardar los pagos fijos."));
    } finally {
      setBusy(false);
    }
  };

  const addAccount = (k: (typeof KINDS)[number]) =>
    setAccounts((list) => [...list, { kind: k.kind, name: list.some((a) => a.kind === k.kind) ? "" : k.name, currency: "CRC", balance: "" }]);
  const togglePayment = (name: string) => setPayments((list) => list.some((p) => p.name === name)
    ? list.filter((p) => p.name !== name)
    : [...list, { name, amount: "", day: "", categoryId: categoryFor(name, categories) }]);
  const expenseCategories = categories.filter((c) => c.active && c.group !== "INGRESO" && c.group !== "AHORRO");

  const live = places.filter((p) => !p.archived);
  const crc = live.filter((p) => p.currency === "CRC").reduce((s, p) => s + p.balance, 0);
  const usd = live.filter((p) => p.currency === "USD").reduce((s, p) => s + p.balance, 0);

  return (
    <div className="wizard-page">
      <div className="wizard">
        {step !== "hola" && step !== "listo" && (
          <div className="wizard-progress" aria-hidden="true">
            {numbered.map((s, i) => <span key={s} className={i <= position ? "on" : ""} />)}
          </div>
        )}

        {step === "hola" && (
          <section className="wizard-step" aria-labelledby="w-hola">
            <Mark className="small" />
            <h1 id="w-hola" className="wizard-title">Hola{firstName ? `, ${firstName}` : ""}. Dejemos lista tu app.</h1>
            <p className="wizard-text">
              Son {numbered.length} pasos cortos: {standalone() ? "" : "tener la app a mano, "}dónde está tu dinero hoy y
              qué pagas cada mes. Unos 5 minutos.
            </p>
            <p className="wizard-text soft">Puedes saltar cualquier paso. La guía queda en Más.</p>
            <div className="wizard-actions">
              <button type="button" className="button primary large" onClick={next}>Empezar</button>
              <button type="button" className="button ghost" onClick={later}>Lo hago después</button>
            </div>
          </section>
        )}

        {step === "instalar" && (
          <section className="wizard-step" aria-labelledby="w-instalar">
            <p className="wizard-count">Paso {position + 1} de {numbered.length}</p>
            <h1 id="w-instalar" className="wizard-title">Tenla a mano</h1>
            {isIos() ? (
              <ol className="wizard-list">
                <li>En Safari, toca <strong>Compartir</strong> (el cuadro con la flecha hacia arriba).</li>
                <li>Elige <strong>Agregar a pantalla de inicio</strong> y luego <strong>Agregar</strong>.</li>
              </ol>
            ) : isAndroid() ? (
              <ol className="wizard-list">
                <li>En Chrome, toca el menú <strong>⋮</strong> de arriba a la derecha.</li>
                <li>Elige <strong>Instalar app</strong> o <strong>Agregar a pantalla principal</strong>.</li>
              </ol>
            ) : (
              <p className="wizard-text">En el teléfono, abre la app en el navegador y agrégala a la pantalla de inicio desde su menú.</p>
            )}
            <p className="wizard-text soft">Así se abre como una app, de un toque, y puedes recibir avisos.</p>
            <div className="wizard-actions">
              <button type="button" className="button primary large" onClick={next}>Listo, sigamos</button>
              <div className="wizard-row">
                <button type="button" className="button ghost" onClick={back}>Atrás</button>
                <button type="button" className="button ghost" onClick={next}>Saltar</button>
              </div>
            </div>
          </section>
        )}

        {step === "cuentas" && (
          <form className="wizard-step" aria-labelledby="w-cuentas" onSubmit={(e) => void saveAccounts(e)} noValidate>
            <p className="wizard-count">Paso {position + 1} de {numbered.length}</p>
            <h1 id="w-cuentas" className="wizard-title">¿Dónde está tu dinero hoy?</h1>
            <p className="wizard-text soft">Con el saldo de hoy calculo cuánto tienes y cuánto te sobra cada mes.</p>
            <div className="wizard-chips" role="group" aria-label="Agregar una cuenta">
              {KINDS.map((k) => (
                <button key={k.kind} type="button" className="wizard-chip" onClick={() => addAccount(k)}>+ {k.label}</button>
              ))}
            </div>
            {accounts.map((a, i) => (
              <fieldset key={i} className="wizard-item">
                <legend className="visually-hidden">Cuenta {i + 1}</legend>
                <div className="wizard-item-head">
                  <span className="wizard-item-kind">{KINDS.find((k) => k.kind === a.kind)?.label}</span>
                  <button type="button" className="button ghost small" onClick={() => setAccounts((l) => l.filter((_, j) => j !== i))}>
                    Quitar
                  </button>
                </div>
                <label className="field">
                  <span>Nombre</span>
                  <input value={a.name} maxLength={60} placeholder="BAC colones"
                         onChange={(e) => setAccounts((l) => l.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))} />
                </label>
                <div className="field-row">
                  <label className="field grow">
                    <span>Cuánto tiene hoy</span>
                    <input inputMode="decimal" value={a.balance} maxLength={18} placeholder="0"
                           onChange={(e) => { const v = amountChange(e); setAccounts((l) => l.map((x, j) => (j === i ? { ...x, balance: v } : x))); }} />
                  </label>
                  <div className="field">
                    <span>Moneda</span>
                    <div className="segmented compact" role="group" aria-label="Moneda">
                      <button type="button" aria-pressed={a.currency === "CRC"}
                              onClick={() => setAccounts((l) => l.map((x, j) => (j === i ? { ...x, currency: "CRC" } : x)))}>₡</button>
                      <button type="button" aria-pressed={a.currency === "USD"}
                              onClick={() => setAccounts((l) => l.map((x, j) => (j === i ? { ...x, currency: "USD" } : x)))}>$</button>
                    </div>
                  </div>
                </div>
              </fieldset>
            ))}
            {accounts.length === 0 && live.length > 0 && (
              <p className="wizard-text soft">Ya tienes {live.length === 1 ? "una cuenta" : `${live.length} cuentas`}. Agrega otra o sigue.</p>
            )}
            {error && <p className="form-error" role="alert">{error}</p>}
            <div className="wizard-actions">
              <button type="submit" className="button primary large" disabled={busy}>{busy ? "Guardando…" : "Seguir"}</button>
              <div className="wizard-row">
                <button type="button" className="button ghost" onClick={back}>Atrás</button>
                <button type="button" className="button ghost" onClick={() => { setAccounts([]); next(); }}>Saltar</button>
              </div>
            </div>
          </form>
        )}

        {step === "pagos" && (
          <form className="wizard-step" aria-labelledby="w-pagos" onSubmit={(e) => void savePayments(e)} noValidate>
            <p className="wizard-count">Paso {position + 1} de {numbered.length}</p>
            <h1 id="w-pagos" className="wizard-title">¿Qué pagas cada mes?</h1>
            <p className="wizard-text soft">Te aviso un día antes de cada uno. Si no sabes el monto exacto, pon uno aproximado o déjalo vacío.</p>
            <div className="wizard-chips" role="group" aria-label="Pagos fijos">
              {PAYMENTS.map((name) => (
                <button key={name} type="button" className="wizard-chip" aria-pressed={payments.some((p) => p.name === name)}
                        onClick={() => togglePayment(name)}>{name}</button>
              ))}
              <button type="button" className="wizard-chip"
                      onClick={() => setPayments((l) => [...l, { name: "", amount: "", day: "", categoryId: categoryFor("", categories) }])}>
                + Otro
              </button>
            </div>
            {payments.map((p, i) => (
              <fieldset key={i} className="wizard-item">
                <legend className="visually-hidden">Pago {i + 1}</legend>
                {PAYMENTS.includes(p.name) ? (
                  <div className="wizard-item-head"><span className="wizard-item-kind">{p.name}</span></div>
                ) : (
                  <div className="field-row">
                    <label className="field grow">
                      <span>Nombre</span>
                      <input value={p.name} maxLength={60} placeholder="Gimnasio"
                             onChange={(e) => setPayments((l) => l.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))} />
                    </label>
                    <label className="field grow">
                      <span>Categoría</span>
                      <select value={p.categoryId}
                              onChange={(e) => setPayments((l) => l.map((x, j) => (j === i ? { ...x, categoryId: e.target.value } : x)))}>
                        {expenseCategories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                      </select>
                    </label>
                  </div>
                )}
                <div className="field-row">
                  <label className="field grow">
                    <span>Monto aproximado</span>
                    <input inputMode="decimal" value={p.amount} maxLength={18} placeholder="Opcional"
                           onChange={(e) => { const v = amountChange(e); setPayments((l) => l.map((x, j) => (j === i ? { ...x, amount: v } : x))); }} />
                  </label>
                  <label className="field">
                    <span>Día del mes</span>
                    <input inputMode="numeric" value={p.day} maxLength={2} placeholder="15"
                           onChange={(e) => setPayments((l) => l.map((x, j) => (j === i ? { ...x, day: e.target.value } : x)))} />
                  </label>
                </div>
                {!PAYMENTS.includes(p.name) && (
                  <button type="button" className="button ghost small" onClick={() => setPayments((l) => l.filter((_, j) => j !== i))}>
                    Quitar
                  </button>
                )}
              </fieldset>
            ))}
            {error && <p className="form-error" role="alert">{error}</p>}
            <div className="wizard-actions">
              <button type="submit" className="button primary large" disabled={busy}>{busy ? "Guardando…" : "Terminar"}</button>
              <div className="wizard-row">
                <button type="button" className="button ghost" onClick={back}>Atrás</button>
                <button type="button" className="button ghost" onClick={() => { setPayments([]); next(); }}>Saltar</button>
              </div>
            </div>
          </form>
        )}

        {step === "listo" && (
          <section className="wizard-step" aria-labelledby="w-listo">
            <h1 id="w-listo" className="wizard-title">¡Listo{firstName ? `, ${firstName}` : ""}!</h1>
            {live.length > 0 ? (
              <div className="wizard-result">
                <p className="wizard-result-label">Hoy tienes</p>
                <p className="wizard-result-amount figure">
                  {money(crc, "CRC")}{usd !== 0 && <> y {money(usd, "USD")}</>}
                </p>
                {created.payments > 0 && (
                  <p className="wizard-result-note">
                    {created.payments === 1 ? "1 pago fijo" : `${created.payments} pagos fijos`}, con aviso antes de cada uno.
                  </p>
                )}
              </div>
            ) : (
              <p className="wizard-text">Cuando agregues tus cuentas, aquí verás cuánto tienes hoy.</p>
            )}
            <ul className="wizard-rhythm">
              <li><strong>Cuando pase algo:</strong> anótalo con «Anotar».</li>
              <li><strong>Cada semana:</strong> mira «¿Voy bien?».</li>
              <li><strong>Cada mes:</strong> ciérralo y planea el siguiente.</li>
            </ul>
            <div className="wizard-actions">
              <button type="button" className="button primary large" onClick={finish}>Ir a mi mes</button>
            </div>
          </section>
        )}
      </div>
    </div>
  );
}
