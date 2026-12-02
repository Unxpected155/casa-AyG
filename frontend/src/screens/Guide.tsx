import { useEffect, useState } from "react";
import { api, messageOf } from "../api";
import { Icon } from "../components/Icon";
import { Shell } from "../components/Shell";
import { currentMonth } from "../format";
import { HOUSE_NAME } from "../houseName";
import { navigate, type Route } from "../router";
import { useApp } from "../state";

/**
 * Más → Guía (PRODUCT.md, «Primer uso y ritmo»): el primer día con lo que ya está hecho, el ritmo
 * de uso y cada tema a un toque. Desde aquí se repite el asistente y vuelven los globos.
 */
const LATER: { route: Route; title: string; detail: string }[] = [
  { route: "/plan", title: "Presupuesto", detail: "Cuánto planeas por categoría cada mes. Con él, «Te sobra» es exacto." },
  { route: "/metas", title: "Metas", detail: "Empieza por el fondo de emergencia. El planeador te dice cuándo llegas." },
  { route: "/deudas", title: "Deudas", detail: "A quién le debes, cuánto ya pagaste y cuánto falta." },
  { route: "/lugares", title: "CDP y diezmo", detail: "Renueva el CDP con sus datos; el diezmo queda por dar hasta que lo das." },
  { route: "/facturas", title: "Facturas y tiquetes", detail: "Llegan al buzón y tú decides dónde va cada una." },
  { route: "/cuenta", title: "Avisos y apariencia", detail: "Qué te avisamos y si la app es clara u oscura." },
  { route: "/casa", title: "La casa", detail: "El espacio que comparten: aportes, dinero personal y cierre del mes." },
];

export function Guide() {
  const { space, places, placesReady, resetHints } = useApp();
  const [fixed, setFixed] = useState<number | null>(null);
  const [message, setMessage] = useState<{ tone: "ok" | "error"; text: string } | null>(null);
  const month = currentMonth();

  useEffect(() => {
    if (!space) return;
    let cancelled = false;
    api.get<unknown[]>(`/api/spaces/${space.id}/recurring?year=${month.year}&month=${month.month}`)
      .then((l) => !cancelled && setFixed(l.length))
      .catch(() => !cancelled && setFixed(null));
    return () => {
      cancelled = true;
    };
  }, [space]);

  const accounts = places.filter((p) => !p.archived).length;
  const firstDay = [
    { done: true, title: "Entrar", detail: "Con tu passkey. Tip: agrega la app a la pantalla de inicio." },
    { done: placesReady && accounts > 0, title: "Tus cuentas", detail: "Dónde está tu dinero hoy: banco, efectivo, CDP.", route: "/lugares" as Route },
    { done: (fixed ?? 0) > 0, title: "Tus pagos fijos", detail: "Alquiler, luz, internet: te aviso antes de cada uno.", route: "/plan" as Route },
  ];

  const again = async () => {
    setMessage(null);
    try {
      await resetHints();
      setMessage({ tone: "ok", text: "Listo: los consejos vuelven a aparecer donde corresponde." });
    } catch (e) {
      setMessage({ tone: "error", text: messageOf(e, "No se pudo.") });
    }
  };

  return (
    <Shell>
      <h1 className="page-title">Guía</h1>
      <p className="muted">Cómo empezar y cómo usar {HOUSE_NAME} cada semana y cada mes.</p>

      <section className="block" aria-labelledby="g-dia">
        <h2 id="g-dia" className="section-title">El primer día</h2>
        <ol className="guide-steps">
          {firstDay.map((s) => (
            <li key={s.title} className="guide-step">
              <span className={`guide-check${s.done ? " done" : ""}`} aria-hidden="true">{s.done && <Icon name="check" size={14} />}</span>
              <span className="guide-step-text">
                <span className="guide-step-title">{s.title}{s.done && <span className="visually-hidden"> (hecho)</span>}</span>
                <span className="muted small">{s.detail}</span>
              </span>
              {!s.done && s.route && (
                <button type="button" className="button ghost small" onClick={() => navigate(s.route!)}>Ir</button>
              )}
            </li>
          ))}
        </ol>
        <button type="button" className="button secondary" onClick={() => navigate("/bienvenida")}>Hacerlo con el asistente</button>
      </section>

      <section className="block" aria-labelledby="g-ritmo">
        <h2 id="g-ritmo" className="section-title">El ritmo</h2>
        <dl className="guide-rhythm">
          <div><dt>Cuando pase algo</dt><dd>Anótalo con «Anotar». No hace falta todos los días: hay días sin movimientos.</dd></div>
          <div><dt>Cada semana</dt><dd>Mira «¿Voy bien?», revisa tus facturas y tus movimientos. Unos 5 minutos.</dd></div>
          <div><dt>Cada mes</dt><dd>Cierra el mes, mira la historia y planea el siguiente. Unos 15 minutos.</dd></div>
        </dl>
      </section>

      <section className="block" aria-labelledby="g-luego">
        <h2 id="g-luego" className="section-title">Cuando lo necesites</h2>
        <ul className="rows">
          {LATER.map((item) => (
            <li key={item.route} className="row">
              <button type="button" className="row-button guide-link" onClick={() => navigate(item.route)}>
                <span className="guide-step-text">
                  <span className="guide-step-title">{item.title}</span>
                  <span className="muted small">{item.detail}</span>
                </span>
                <Icon name="right" size={18} />
              </button>
            </li>
          ))}
        </ul>
      </section>

      <section className="block" aria-labelledby="g-consejos">
        <h2 id="g-consejos" className="section-title">Los consejos</h2>
        <p className="muted">La primera vez que abres Anotar, «¿Voy bien?» y Cerrar el mes, sale un consejo corto.</p>
        {message && <p className={message.tone === "ok" ? "form-ok" : "form-error"} role="status">{message.text}</p>}
        <button type="button" className="button ghost" onClick={() => void again()}>Volver a ver los consejos</button>
      </section>
    </Shell>
  );
}
