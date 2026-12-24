import { useEffect, useLayoutEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { api, isNetworkError, messageOf } from "../api";
import { amountChange, amountToInput, dateLabel, followingMonthName, GROUP_LABEL, inLastWeekOfMonth, money, monthNameOf, parseAmount, todayIso } from "../format";
import { gsap, useGSAP, whenMotionAllowed } from "../motion";
import { navigate } from "../router";
import { useApp } from "../state";
import type { Adjustment, Currency, Group, OverduePayment, Place, Recurring, Suggestion, Transaction, TransactionPage, Transfer } from "../types";
import { orderedPlaces } from "./Balance";
import { Icon } from "./Icon";
import { useUndo } from "./Undo";
import { DEBT_CATEGORY, useDebts } from "../debts";

type Kind = "gasto" | "ingreso" | "mover";
/** El campo al que se refiere un error: el mensaje va debajo de él y el foco salta ahí. */
type Field = "amount" | "received" | "place" | "from" | "to" | "category" | "description" | "gross" | "debt";

export interface EntrySheetProps {
  /** Movimiento a editar; sin él, es uno nuevo. */
  editing?: Transaction | null;
  /** Dinero movido que se está viendo (no se edita: se borra y se anota de nuevo). */
  editingTransfer?: Transfer | null;
  /** Ajuste que se está viendo (no se edita: se borra y se cuadra de nuevo). */
  viewingAdjustment?: Adjustment | null;
  /** Con qué pestaña abre una hoja nueva. */
  initialKind?: Kind;
  /** Lugar de origen sugerido al abrir en modo "mover". */
  initialFrom?: string;
  /** Hoja nueva ya llena (pagar un pago fijo o abonar a una deuda). */
  preset?: {
    categoryId: string;
    description: string;
    amount: number | null;
    currency: Currency;
    placeId: string | null;
    recurringId?: string;
    /** El mes atrasado que se paga («2026-11-01»); sin él, el del gasto. */
    recurringMonth?: string;
    debtId?: string;
    /** Lo más que se puede anotar (lo que falta de la deuda). */
    max?: number;
    /** Título de la hoja; si no, «Pagar …». */
    title?: string;
  };
  onClose: () => void;
}

/**
 * Hoja inferior para anotar. El monto va primero y es lo más grande: la meta es anotar un
 * gasto en menos de 10 segundos, de pie en la caja. La descripción va antes que la categoría
 * porque la app sugiere la categoría a partir de lo que escribes.
 */
export function EntrySheet({ editing, editingTransfer, viewingAdjustment, initialKind, initialFrom, preset, onClose }: EntrySheetProps) {
  const { session, space, categories, places, touch, memberName } = useApp();
  const myId = session.kind === "ready" ? session.me.id : null;
  const undo = useUndo();
  const sheet = useRef<HTMLDialogElement>(null);
  const amountInput = useRef<HTMLInputElement>(null);

  const editingCategory = categories.find((c) => c.id === editing?.categoryId);
  const [kind, setKind] = useState<Kind>(
    editingTransfer ? "mover" : editing ? (editingCategory?.group === "INGRESO" ? "ingreso" : "gasto") : initialKind ?? "gasto");
  const [amount, setAmount] = useState(editing ? amountToInput(editing.amount)
    : preset?.amount != null ? amountToInput(preset.amount) : "");
  const [currency, setCurrency] = useState<Currency>(editing?.currency ?? preset?.currency ?? "CRC");
  const [categoryId, setCategoryId] = useState(editing?.categoryId ?? preset?.categoryId ?? "");
  const [categoryTouched, setCategoryTouched] = useState(Boolean(editing || preset));
  const [suggested, setSuggested] = useState(false);
  const [placeId, setPlaceId] = useState<string | null>(editing ? editing.placeId : preset?.placeId ?? null);
  const [from, setFrom] = useState(initialFrom ?? "");
  const [to, setTo] = useState("");
  // Cambio de moneda: cuánto entró a la cuenta de destino.
  const [received, setReceived] = useState("");
  const [date, setDate] = useState(editing?.date ?? todayIso());
  const [description, setDescription] = useState(editing?.description ?? preset?.description ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [errorField, setErrorField] = useState<Field | null>(null);
  // Sube en cada intento fallido, para volver a llevar el foco aunque sea el mismo campo.
  const [errorTry, setErrorTry] = useState(0);
  const [confirmDelete, setConfirmDelete] = useState(false);
  // «Es un abono a…»: un gasto ya anotado se puede ligar a una deuda (o soltar). No aplica al
  // diezmo, a un pago fijo ni a lo que anotó el cierre del mes.
  const linkable = Boolean(editing && !editing.titheOf && !editing.recurringId && !editing.fromClose);
  // Un gasto nuevo en «Pago de deudas» pregunta a cuál deuda va: así el abono rebaja lo que falta
  // (PRODUCT.md, Decisiones 2026-11-30). Pagar un pago fijo o abonar desde Deudas ya lo sabe.
  const askDebt = !editing && !preset && kind === "gasto"
    && categories.find((c) => c.id === categoryId)?.name === DEBT_CATEGORY;
  const { debts } = useDebts(linkable || askDebt);
  const [debtId, setDebtId] = useState(editing?.debtId ?? "");
  const debtOptions = (debts ?? []).filter((d) => d.id === editing?.debtId || (d.remaining > 0 && d.currency === currency));
  const chosenDebt = debtOptions.find((d) => d.id === debtId);
  // Lo más que puede ser este abono: lo que falta, más lo que ya era suyo si ya estaba ligado.
  const debtRoom = chosenDebt ? chosenDebt.remaining + (editing?.debtId === chosenDebt.id ? editing.amount : 0) : null;
  // Un movimiento que se parece a uno ya anotado (mismo día, monto y descripción): se pregunta
  // antes de guardar. Pasa sobre todo en el espacio familiar, cuando los dos anotan lo mismo.
  const [duplicate, setDuplicate] = useState<Transaction | null>(null);
  // Si se corrige lo anotado, la pregunta ya no aplica: se vuelve a revisar al guardar.
  useEffect(() => setDuplicate(null), [amount, description, date, currency]);
  const duplicateBox = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (duplicate) duplicateBox.current?.scrollIntoView({ block: "center", behavior: "smooth" });
  }, [duplicate]);
  // Diezmo (PRODUCT.md): apagado por defecto; cada ingreso decide si aplica (un préstamo que te
  // devuelven, por ejemplo, no lleva diezmo). Al editar, según si ya lo debía.
  const [tithe, setTithe] = useState(editing ? editing.titheOwed || Boolean(editing.titheId) : false);
  // «Es para el mes siguiente» (V32): el salario del último día hábil es para vivir el mes que
  // viene. Se ofrece en los ingresos y, en los últimos 7 días del mes, también en los gastos (el
  // diezmo o el alquiler que se pagan con ese salario).
  const [nextMonth, setNextMonth] = useState(editing?.nextMonth ?? false);
  const showNextMonth = kind !== "mover" && !preset?.debtId
    && (kind === "ingreso" || inLastWeekOfMonth(date) || Boolean(editing?.nextMonth));
  // El mes de presupuesto donde cuenta: el de la fecha, o el siguiente si es «para el mes siguiente».
  const [dateYear, dateMonth] = date.split("-").map(Number);
  const budgetIndex = (dateYear ?? 2000) * 12 + (dateMonth ?? 1) - 1 + (showNextMonth && nextMonth ? 1 : 0);
  const budgetYear = Math.floor(budgetIndex / 12);
  const budgetMonth = (budgetIndex % 12) + 1;

  // «¿Es tu pago fijo?» (PRODUCT.md, Decisiones 2026-12-01): un gasto en una categoría con un pago
  // fijo pendiente ese mes se liga a él, para que salga de «Por pagar» y no se cuente dos veces.
  // Al editar, un gasto normal se puede ligar o soltar. «Ya lo pagué» y los abonos ya lo saben.
  const fixedLinkable = kind === "gasto" && !preset && !askDebt
    && (!editing || (!editing.titheOf && !editing.fromClose && !editing.debtId));
  const [fixedList, setFixedList] = useState<Recurring[] | null>(null);
  const [overdueList, setOverdueList] = useState<OverduePayment[]>([]);
  useEffect(() => {
    if (!space || !fixedLinkable || !categoryId) return;
    let cancelled = false;
    api.get<Recurring[]>(`/api/spaces/${space.id}/recurring?year=${budgetYear}&month=${budgetMonth}`)
      .then((l) => !cancelled && setFixedList(l))
      .catch(() => !cancelled && setFixedList(null));
    api.get<OverduePayment[]>(`/api/spaces/${space.id}/recurring/overdue`)
      .then((l) => !cancelled && setOverdueList(l))
      .catch(() => !cancelled && setOverdueList([]));
    return () => {
      cancelled = true;
    };
  }, [space, fixedLinkable, categoryId, budgetYear, budgetMonth]);
  // Los atrasados van primero: lo normal es pagar el más viejo. El que ya paga este gasto también sale.
  const budgetIso = `${budgetYear}-${String(budgetMonth).padStart(2, "0")}-01`;
  const paysOverdue = editing?.recurringId && editing.recurringMonth && editing.recurringMonth !== editing.budgetMonth
    ? editing.recurringMonth : null;
  const fixedOptions: FixedOption[] = !fixedLinkable || !categoryId ? [] : [
    ...(paysOverdue ? (fixedList ?? []).filter((f) => f.id === editing?.recurringId)
      .map((f) => ({ ...f, month: paysOverdue })) : []),
    ...overdueList.filter((o) => o.month < budgetIso),
    ...(fixedList ?? []).filter((f) => (f.id === editing?.recurringId && !paysOverdue)
      || (f.active && (f.paidTransactionId === null || f.paidTransactionId === editing?.id)))
      .map((f) => ({ ...f, month: null })),
  ].filter((f) => f.categoryId === categoryId && f.currency === currency)
    .map((f) => ({ key: fixedKeyOf(f.id, f.month), id: f.id, name: f.name, month: f.month, expectedAmount: f.expectedAmount }));
  const initialFixed = editing?.recurringId ? fixedKeyOf(editing.recurringId, paysOverdue) : "";
  const [fixedId, setFixedId] = useState(initialFixed);
  const [fixedTouched, setFixedTouched] = useState(Boolean(editing));
  // En un gasto nuevo se sugiere solo: el único pendiente de la categoría, o el que tiene ese monto.
  const fixedKey = fixedOptions.map((f) => f.key).join();
  useEffect(() => {
    if (fixedTouched) return;
    const same = fixedOptions.filter((f) => f.expectedAmount != null && Number(parseAmount(amount)) === Number(f.expectedAmount));
    const onlyOne = new Set(fixedOptions.map((f) => f.id)).size === 1; // el mismo pago, de varios meses: el más viejo
    setFixedId(same.length === 1 ? same[0]!.key : onlyOne ? fixedOptions[0]!.key : "");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [fixedKey, amount, fixedTouched]);
  const chosenFixed = fixedOptions.find((f) => f.key === fixedId) ?? null;
  const [gross, setGross] = useState(editing?.grossAmount ? amountToInput(editing.grossAmount) : "");
  const [grossTouched, setGrossTouched] = useState(Boolean(editing));
  // El diezmo se calcula mientras escribes, sobre el bruto si lo hay.
  const titheBase = (gross.trim() ? parseAmount(gross) : null) ?? parseAmount(amount);
  const titheAmount = titheBase ? Math.round(Number(titheBase) * 10) / 100 : 0;
  // Recordatorio sin insistir: un destello ocre, UNA sola vez, cuando el ingreso ya tiene monto,
  // la casilla está apagada y la casilla se ve en pantalla (al escribir el monto suele quedar más
  // abajo). Nunca en bucle, y nada si se pidió reducir el movimiento.
  const titheGlow = useRef<HTMLSpanElement>(null);
  const glowed = useRef(Boolean(editing));
  const glowRevert = useRef<(() => void) | null>(null);
  const hasTitheAmount = titheAmount > 0;
  useEffect(() => {
    const el = titheGlow.current;
    if (glowed.current || kind !== "ingreso" || tithe || !hasTitheAmount || !el) return;
    const seen = new IntersectionObserver(([entry]) => {
      if (!entry?.isIntersecting || glowed.current) return;
      glowed.current = true;
      seen.disconnect();
      glowRevert.current = whenMotionAllowed(() => {
        gsap.fromTo(el, { autoAlpha: 0 }, { autoAlpha: 1, duration: 0.35, ease: "power2.out", yoyo: true, repeat: 1,
          repeatDelay: 0.6 });
      });
    }, { threshold: 1 });
    seen.observe(el);
    return () => seen.disconnect();
  }, [kind, tithe, hasTitheAmount]);
  // La animación termina sola aunque sigas escribiendo; solo se limpia al cerrar la hoja.
  useEffect(() => () => glowRevert.current?.(), []);

  const activePlaces = useMemo(
    () => orderedPlaces(places).map((r) => r.place).filter((p) => !p.archived || p.id === placeId),
    [places, placeId]);
  const place = places.find((p) => p.id === placeId) ?? null;
  const fromPlace = places.find((p) => p.id === from) ?? null;
  const toPlace = places.find((p) => p.id === to) ?? null;
  // Entre colones y dólares se escriben los dos montos: lo que salió y lo que entró (PRODUCT.md).
  const exchanging = kind === "mover" && fromPlace !== null && toPlace !== null && fromPlace.currency !== toPlace.currency;
  // Lo anotado antes de la fecha del saldo inicial no cambia el saldo de la cuenta: se avisa.
  const beforeOpening = (kind === "mover" ? [fromPlace, places.find((p) => p.id === to) ?? null] : [place])
    .find((p) => p && date && date < p.openingDate) ?? null;
  // Un aporte de la otra persona: su otro lado está en su espacio personal.
  const othersContribution = Boolean(editing?.contributionId && editing.createdBy !== myId);

  const options = useMemo(() => {
    const groups: Group[] = kind === "ingreso" ? ["INGRESO"] : ["NECESIDAD", "DESEO", "AHORRO"];
    return groups.map((g) => ({
      group: g,
      items: categories.filter((c) => c.group === g && (c.active || c.id === categoryId)),
    }));
  }, [categories, kind, categoryId]);

  // El monto se enfoca cuando la hoja YA está en su lugar y sin desplazar la vista. Si se enfoca
  // mientras sube, el teléfono abre el teclado y corre la pantalla hacia donde estaba el campo
  // (abajo, fuera de la vista), y la hoja queda "empezando desde abajo".
  const focusAmount = () => {
    sheet.current?.scrollTo({ top: 0 });
    if (!editingTransfer) amountInput.current?.focus({ preventScroll: true });
  };

  // <dialog> nativo en modo modal: el navegador deja la página de atrás inerte, mantiene el foco
  // adentro, y Esc o el gesto de «atrás» de Android la cierran (evento close → onClose).
  // Va antes de la animación: el monto solo se puede enfocar con la hoja ya abierta.
  useLayoutEffect(() => {
    const dialog = sheet.current;
    if (dialog && !dialog.open) dialog.showModal();
  }, []);

  useGSAP(() => {
    let animated = false;
    const revert = whenMotionAllowed(() => {
      animated = true;
      gsap.from(sheet.current, { yPercent: 100, duration: 0.32, ease: "expo.out", onComplete: focusAmount });
    });
    if (!animated) focusAmount();
    return revert;
  });

  // Al abrir una hoja nueva: el último lugar que usaste.
  useEffect(() => {
    if (!space || editing || editingTransfer) return;
    let cancelled = false;
    api.get<Suggestion>(`/api/spaces/${space.id}/transactions/suggest`)
      .then((s) => {
        if (cancelled) return;
        // Sin historial: si hay un solo lugar, ese. Un movimiento sin lugar no mueve ningún saldo.
        const open = places.filter((p) => !p.archived);
        const last = places.find((p) => p.id === s.placeId && !p.archived) ?? (open.length === 1 ? open[0] : undefined);
        if (last) {
          setPlaceId((current) => current ?? last.id);
          setCurrency(last.currency);
        }
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
    // Solo al abrir: después manda lo que elijas.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [space?.id]);

  // Mientras escribes la descripción: la categoría que usaste antes con ese nombre.
  useEffect(() => {
    if (!space || categoryTouched || kind === "mover" || description.trim().length < 2) return;
    let cancelled = false;
    const timer = window.setTimeout(() => {
      api.get<Suggestion>(`/api/spaces/${space.id}/transactions/suggest?description=${encodeURIComponent(description.trim())}`)
        .then((s) => {
          if (cancelled || !s.categoryId) return;
          const allowed = options.some((o) => o.items.some((c) => c.id === s.categoryId));
          if (allowed) {
            setCategoryId(s.categoryId);
            setSuggested(true);
          }
        })
        .catch(() => undefined);
    }, 350);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [space, description, categoryTouched, kind, options]);

  // Al elegir la categoría de un ingreso: el último bruto que anotaste en ella (tu salario bruto).
  useEffect(() => {
    if (!space || kind !== "ingreso" || !categoryId || grossTouched) return;
    let cancelled = false;
    api.get<Suggestion>(`/api/spaces/${space.id}/transactions/suggest?categoryId=${encodeURIComponent(categoryId)}`)
      .then((s) => !cancelled && setGross(s.lastGross ? amountToInput(s.lastGross) : ""))
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [space, kind, categoryId, grossTouched]);

  if (!space) return null;
  const base = `/api/spaces/${space.id}`;
  const parsedGross = gross.trim() ? parseAmount(gross) : null;

  // El lugar es obligatorio: tocar el elegido no lo quita.
  const choosePlace = (p: Place) => {
    setPlaceId(p.id);
    setCurrency(p.currency);
  };

  const chooseKind = (next: Kind) => {
    setKind(next);
    setCategoryId("");
    setSuggested(false);
    setCategoryTouched(false);
    setError(null);
  };

  // Al corregir algo, el mensaje de error ya no aplica.
  useEffect(() => {
    setError(null);
    setErrorField(null);
  }, [amount, received, description, categoryId, placeId, from, to, gross, kind, debtId]);

  // El foco salta al campo con el error (el lector de pantalla lee su mensaje).
  useEffect(() => {
    if (!errorField) return;
    const box = sheet.current?.querySelector<HTMLElement>(`[data-field="${errorField}"]`);
    const target = box?.matches("input, button") ? box : box?.querySelector<HTMLElement>("input, button");
    target?.focus();
    box?.scrollIntoView({ block: "center", behavior: "smooth" });
  }, [errorField, errorTry]);

  const fail = (field: Field | null, text: string) => {
    setError(text);
    setErrorField(field);
    setErrorTry((n) => n + 1);
  };

  /** Mensaje bajo un campo, ligado a él por id (aria-describedby). */
  const fieldError = (field: Field): ReactNode => errorField === field && error && (
    <p className="field-error" id={`error-${field}`}>
      <Icon name="alert" size={16} />
      <span>{error}</span>
    </p>
  );
  const invalid = (field: Field) => errorField === field && error
    ? { "aria-invalid": true as const, "aria-describedby": `error-${field}` } : {};

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const parsed = parseAmount(amount);
    if (!parsed) return fail("amount", "Revisa el monto: escríbelo así, 12.500 o 12,50.");
    if (kind === "mover") {
      if (!from) return fail("from", "Elige de dónde sale el dinero.");
      if (!to) return fail("to", "Elige a dónde va el dinero.");
      if (from === to) return fail("to", "El origen y el destino tienen que ser distintos.");
      if (parsed === "0" || Number(parsed) === 0) return fail("amount", "El monto tiene que ser mayor que cero.");
      if (exchanging && !(Number(parseAmount(received)) > 0)) {
        return fail("received", "Escribe cuánto entró, como sale en el comprobante del banco.");
      }
    } else {
      if (!description.trim()) return fail("description", "Agrega una descripción corta.");
      // Sin cuentas no hay botones donde poner el mensaje: va abajo, junto al aviso de agregar una.
      if (!placeId) return fail(activePlaces.length > 0 ? "place" : null, kind === "gasto" ? "Elige de dónde sale el dinero." : "Elige a dónde entra el dinero.");
      if (!categoryId) return fail("category", "Elige una categoría.");
      if (kind === "ingreso" && gross.trim() && !parsedGross) return fail("gross", "Revisa el monto bruto: escríbelo así, 12.500 o 12,50.");
      if (preset?.max != null && Number(parsed) > preset.max) {
        return fail("amount", `Solo faltan ${money(preset.max, currency)}. Escribe ese monto o uno menor.`);
      }
      if (preset?.debtId && Number(parsed) === 0) return fail("amount", "El abono tiene que ser mayor que cero.");
      if (askDebt && debts && debts.length > 0 && !debtId) return fail("debt", "Elige a cuál deuda va este abono.");
      if (askDebt && debts && debtOptions.length === 0) {
        return fail("debt", "Primero anota la deuda en Deudas; así cada abono rebaja lo que falta.");
      }
      if (kind === "gasto" && debtRoom != null && Number(parsed) > debtRoom) {
        return fail("amount", `A esa deuda solo le faltan ${money(debtRoom, currency)}. Escribe ese monto o uno menor.`);
      }
    }
    setBusy(true);
    setError(null);
    setErrorField(null);
    if (kind !== "mover" && !editing && !duplicate) {
      const twin = await findDuplicate(parsed);
      if (twin) {
        setDuplicate(twin);
        setBusy(false);
        return;
      }
    }
    try {
      if (kind === "mover") {
        await api.post(`${base}/transfers`, { from, to, date, amount: parsed,
          toAmount: exchanging ? parseAmount(received) : null, description: description.trim() || null });
      } else {
        const income = kind === "ingreso";
        const body = { categoryId, date, description: description.trim(), amount: parsed, currency,
                       paymentMethod: editing?.paymentMethod ?? null, placeId,
                       grossAmount: income ? parsedGross : null, tithe: income && tithe,
                       recurringId: editing ? undefined : preset?.recurringId ?? (chosenFixed ? chosenFixed.id : null),
                       recurringMonth: editing ? undefined
                         : preset ? preset.recurringMonth ?? null : chosenFixed?.month ?? null,
                       debtId: editing ? undefined : preset?.debtId ?? (askDebt && debtId ? debtId : null),
                       nextMonth: showNextMonth && nextMonth };
        if (editing) {
          const before = editing.debtId ?? null;
          const after = kind === "gasto" && debtId && !chosenFixed ? debtId : null;
          // Soltar primero (para poder cambiarlo a ingreso o subirle el monto); ligar después.
          if (before && before !== after) await api.put(`${base}/transactions/${editing.id}/debt`, { debtId: null });
          await api.put(`${base}/transactions/${editing.id}`, body);
          if (fixedLinkable && (chosenFixed?.key ?? "") !== initialFixed) {
            await api.put(`${base}/transactions/${editing.id}/recurring`,
              { recurringId: chosenFixed?.id ?? null, recurringMonth: chosenFixed?.month ?? null });
          }
          if (after && after !== before) await api.put(`${base}/transactions/${editing.id}/debt`, { debtId: after });
        } else {
          await api.post(`${base}/transactions`, body);
        }
      }
      touch();
      onClose();
      undo.notify(savedMessage(parsed),
        editing || kind === "mover" ? undefined : { label: "Ver", run: () => navigate("/movimientos") });
    } catch (e) {
      // Sin internet, lo escrito se queda en la hoja: se puede volver a tocar «Anotar».
      setError(isNetworkError(e)
        ? "No hay conexión. Lo que escribiste sigue aquí: toca el botón de nuevo cuando vuelva el internet."
        : messageOf(e, "No se pudo guardar. Intenta de nuevo."));
      setBusy(false);
    }
  };

  /** «Anotado: ₡12.500 en Súper.»: confirma qué se guardó y dónde. */
  const savedMessage = (parsed: string): string => {
    if (editing) return "Guardaste los cambios.";
    if (exchanging) {
      return `Cambiaste ${money(Number(parsed), fromPlace.currency)} por ${money(Number(parseAmount(received)), toPlace.currency)}.`;
    }
    if (kind === "mover") {
      return `Moviste ${money(Number(parsed), fromPlace?.currency ?? "CRC")} a ${placeName(to)}.`;
    }
    const category = categories.find((c) => c.id === categoryId)?.name;
    return `Anotado: ${money(Number(parsed), currency)}${category ? ` en ${category}` : ""}.`;
  };

  /** El mismo día, monto, moneda y descripción (sin importar mayúsculas ni tildes). */
  const findDuplicate = async (parsed: string): Promise<Transaction | null> => {
    const [y, m] = date.split("-").map(Number);
    const params = new URLSearchParams({ year: String(y), month: String(m), size: "100", q: description.trim() });
    try {
      const page = await api.get<TransactionPage>(`${base}/transactions?${params}`);
      const norm = (t: string) => t.normalize("NFD").replace(/\p{M}/gu, "").trim().toLowerCase();
      return page.items.find((t) => t.date === date && t.currency === currency
        && Number(t.amount) === Number(parsed) && norm(t.description) === norm(description) && !t.titheOf) ?? null;
    } catch {
      return null; // si no se puede revisar, no se bloquea el anotar
    }
  };

  // Se borra en unos segundos, con «Deshacer» mientras tanto (components/Undo.tsx).
  const remove = () => {
    if (viewingAdjustment) {
      const id = viewingAdjustment.id;
      undo.schedule(id, "Borraste el ajuste.", () => api.del(`${base}/adjustments/${id}`));
    } else if (editingTransfer) {
      const id = editingTransfer.id;
      undo.schedule(id, "Borraste el movimiento de dinero.", () => api.del(`${base}/transfers/${id}`));
    } else if (editing) {
      const id = editing.id;
      undo.schedule(id, `Borraste «${editing.description}».`, () => api.del(`${base}/transactions/${id}`));
    }
    onClose();
  };

  const placeName = (id: string) => places.find((p) => p.id === id)?.name ?? "una cuenta";
  const title = viewingAdjustment ? "Ajuste" : editingTransfer ? (editingTransfer.toAmount != null ? "Cambio de moneda" : "Dinero movido") : editing ? "Editar movimiento" : preset ? preset.title ?? `Pagar ${preset.description}` : "Anotar";
  const destinations = activePlaces.filter((p) => p.id !== from);

  // Portal a <body> para que la hoja no dependa de la página que la abre (el top layer de
  // <dialog> ya la saca de cualquier ancestro con transform).
  return createPortal(
    <dialog
      className="sheet"
      ref={sheet}
      aria-labelledby="sheet-title"
      // Tocar fuera de la hoja la cierra (closedby="any"; donde no existe, el clic en el fondo).
      {...({ closedby: "any" } as Record<string, string>)}
      onClose={onClose}
      onClick={(e) => {
        // El clic en el relleno de la hoja también tiene como target el <dialog>: solo cierra
        // si cae fuera de su rectángulo (en el fondo).
        const d = sheet.current;
        if (!d || e.target !== d) return;
        const r = d.getBoundingClientRect();
        if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) d.close();
      }}
    >
        <div className="sheet-head">
          <h2 id="sheet-title">{title}</h2>
          <button type="button" className="icon-button" onClick={() => sheet.current?.close()} aria-label="Cerrar">
            <Icon name="close" />
          </button>
        </div>

        {editing?.fromClose ? (
          <div className="transfer-view">
            <p className="overview-line">
              <strong className="figure">{money(editing.amount, editing.currency)}</strong> · {editing.description}
            </p>
            <p className="hint">
              Esto lo anotó el cierre del mes, así que no se cambia a mano. Si hubo un error, reabran el mes en «La casa»
              y ciérrenlo de nuevo.
            </p>
            <div className="sheet-actions">
              <button type="button" className="button secondary" onClick={() => { onClose(); navigate("/casa"); }}>
                Ir a La casa
              </button>
            </div>
          </div>
        ) : editing && othersContribution ? (
          <div className="transfer-view">
            <p className="overview-line">
              <strong className="figure">{money(editing.amount, editing.currency)}</strong> · {editing.description}
            </p>
            <p className="hint">
              Este aporte también está en el dinero personal de quien lo hizo, así que solo esa persona lo puede cambiar o
              borrar.
            </p>
            <div className="sheet-actions">
              <button type="button" className="button primary" onClick={onClose}>Listo</button>
            </div>
          </div>
        ) : editingTransfer || viewingAdjustment ? (
          <div className="transfer-view">
            {viewingAdjustment ? (
              <>
                <p className="overview-line">
                  {placeName(viewingAdjustment.placeId)} {viewingAdjustment.amount > 0 ? "subió" : "bajó"}{" "}
                  <strong className="figure">{money(Math.abs(viewingAdjustment.amount), viewingAdjustment.currency)}</strong>{" "}
                  para cuadrar.
                </p>
                <p className="hint">
                  No cuenta como gasto ni ingreso. Si encuentras qué faltaba anotar, borra este ajuste y anótalo.
                </p>
              </>
            ) : editingTransfer && (
              <>
                <p className="overview-line">
                  <strong className="figure">{money(editingTransfer.amount, editingTransfer.currency)}</strong>{" "}
                  de {placeName(editingTransfer.fromPlace)} a {placeName(editingTransfer.toPlace)}
                  {editingTransfer.toAmount != null && <>, donde entraron{" "}
                    <strong className="figure">{money(editingTransfer.toAmount, editingTransfer.toCurrency)}</strong></>}.
                </p>
                {editingTransfer.toAmount != null && (
                  <p className="muted">{rateLabel(editingTransfer.currency, editingTransfer.amount, editingTransfer.toAmount)}</p>
                )}
                {editingTransfer.description && <p className="muted">{editingTransfer.description}</p>}
                <p className="hint">Para cambiarlo, bórralo y anótalo de nuevo.</p>
              </>
            )}
            {error && <p className="form-error" role="alert">{error}</p>}
            <div className="sheet-actions">
              {!confirmDelete ? (
                <button type="button" className="button ghost danger" onClick={() => setConfirmDelete(true)}>
                  <Icon name="trash" size={18} /> Borrar
                </button>
              ) : (
                <span className="confirm-inline">
                  ¿Borrarlo?
                  <button type="button" className="button ghost danger" onClick={remove} disabled={busy}>Sí, borrar</button>
                  <button type="button" className="button ghost" onClick={() => setConfirmDelete(false)}>No</button>
                </span>
              )}
              <button type="button" className="button primary" onClick={onClose}>Listo</button>
            </div>
          </div>
        ) : (
          <form onSubmit={submit} noValidate>
            {editing?.contributionId && (
              <p className="notice">
                Es un aporte a La casa: si cambias el monto, la fecha o el mes, cambia en lo tuyo y en La casa. Si lo borras, se
                borra en los dos.
              </p>
            )}
            {/* Un abono siempre es un gasto y un aporte no cambia de tipo: sin pestañas. */}
            {!preset?.debtId && !editing?.contributionId && (
              <div className="segmented" role="group" aria-label="Tipo">
                <button type="button" aria-pressed={kind === "gasto"} onClick={() => chooseKind("gasto")}>Gasto</button>
                <button type="button" aria-pressed={kind === "ingreso"} onClick={() => chooseKind("ingreso")}>Ingreso</button>
                {!editing && activePlaces.length > 1 && (
                  <button type="button" aria-pressed={kind === "mover"} onClick={() => chooseKind("mover")}>Mover</button>
                )}
              </div>
            )}

            <div className="amount-field">
              {kind === "mover" || place ? (
                <span className="currency static" aria-hidden="true">
                  {(kind === "mover" ? fromPlace?.currency ?? "CRC" : currency) === "CRC" ? "₡" : "$"}
                </span>
              ) : (
                <button
                  type="button"
                  className="currency"
                  onClick={() => setCurrency(currency === "CRC" ? "USD" : "CRC")}
                  aria-label={`Moneda: ${currency === "CRC" ? "colones" : "dólares"}. Cambiar`}
                >
                  {currency === "CRC" ? "₡" : "$"}
                </button>
              )}
              <label className="visually-hidden" htmlFor="amount">Monto</label>
              <input
                id="amount"
                data-field="amount"
                {...invalid("amount")}
                ref={amountInput}
                inputMode="decimal"
                autoComplete="off"
                placeholder="0"
                maxLength={18}
                value={amount}
                onChange={(e) => setAmount(amountChange(e))}
              />
            </div>
            {fieldError("amount")}

            {kind === "mover" ? (
              <>
                <PlaceChips legend="Sale de" places={activePlaces} selected={from}
                            field="from" error={fieldError("from")}
                            onSelect={(p) => { setFrom(p.id); if (to === p.id) setTo(""); }} />
                <PlaceChips legend="Va a" places={destinations} selected={to} onSelect={(p) => setTo(p.id)}
                            field="to" error={fieldError("to")}
                            empty="Elige primero de dónde sale." />
                {exchanging && (
                  <label className="field" data-field="received">
                    <span>¿Cuánto entró a {toPlace.name}, en {toPlace.currency === "CRC" ? "colones" : "dólares"}?</span>
                    <input inputMode="decimal" autoComplete="off" maxLength={18} value={received} placeholder="0"
                           onChange={(e) => setReceived(amountChange(e))} {...invalid("received")} />
                    <span className="hint">
                      {Number(parseAmount(amount)) > 0 && Number(parseAmount(received)) > 0
                        ? `${rateLabel(fromPlace.currency, Number(parseAmount(amount)), Number(parseAmount(received)))} Revisa que coincida con tu banco.`
                        : `Arriba va lo que salió de ${fromPlace.name}, en ${fromPlace.currency === "CRC" ? "colones" : "dólares"}. No cuenta como gasto ni ingreso.`}
                    </span>
                    {fieldError("received")}
                  </label>
                )}
              </>
            ) : (
              <>
                <label className="field">
                  <span>Descripción</span>
                  <input value={description} maxLength={200} onChange={(e) => setDescription(e.target.value)}
                         data-field="description" {...invalid("description")}
                         placeholder={kind === "gasto" ? "Súper de la semana" : "Salario del mes"} />
                  {fieldError("description")}
                </label>

                {activePlaces.length > 0 && (
                  <PlaceChips legend={kind === "gasto" ? "Sale de" : "Entra a"} places={activePlaces}
                              selected={placeId ?? ""} onSelect={choosePlace}
                              field="place" error={fieldError("place")} />
                )}
                {activePlaces.length === 0 && (
                  <div className="notice">
                    <p>Todo lo que anotas sale de una cuenta o entra a una. Primero agrega la tuya.</p>
                    <button type="button" className="button secondary small" onClick={() => { onClose(); navigate("/lugares"); }}>
                      Agregar una cuenta
                    </button>
                  </div>
                )}

                <fieldset className="chips" data-field="category" {...invalid("category")}>
                  <legend>
                    Categoría
                    {suggested && !categoryTouched && <span className="suggested"> · sugerida por lo que anotaste antes</span>}
                  </legend>
                  {options.map(({ group, items }) => items.length > 0 && (
                    <div key={group} className="chip-group">
                      {kind === "gasto" && <span className="chip-group-label">{GROUP_LABEL[group]}</span>}
                      <div className="chip-row">
                        {items.map((c) => (
                          <button
                            key={c.id}
                            type="button"
                            className="chip"
                            aria-pressed={c.id === categoryId}
                            onClick={() => { setCategoryId(c.id); setCategoryTouched(true); }}
                          >
                            {c.name}
                          </button>
                        ))}
                      </div>
                    </div>
                  ))}
                  {fieldError("category")}
                </fieldset>

                {kind === "ingreso" && (
                  <div className="tithe">
                    <label className="check tithe-check">
                      <span className="tithe-glow" ref={titheGlow} aria-hidden="true" />
                      <input type="checkbox" checked={tithe} onChange={(e) => setTithe(e.target.checked)} />
                      <span>
                        Dar diezmo
                        {titheAmount > 0 && <> · <strong className="figure">{money(titheAmount, currency)}</strong></>}
                      </span>
                    </label>
                    {tithe && (
                      <>
                        <p className="muted small tithe-help">
                          Es el 10 % del bruto. Se suma a «Diezmo por dar»; cuando lo des, anótalo como gasto en «Diezmo».
                        </p>
                        <label className="field">
                          <span>Monto bruto</span>
                          <input inputMode="decimal" maxLength={18} value={gross} placeholder={amount || "Igual al monto"}
                                 data-field="gross" {...invalid("gross")}
                                 onChange={(e) => { setGross(amountChange(e)); setGrossTouched(true); }} />
                          {fieldError("gross")}
                        </label>
                      </>
                    )}
                  </div>
                )}
                {editing?.titheOf && (
                  <p className="muted small">Este diezmo se anotó con su ingreso: si cambias el ingreso, se ajusta solo.</p>
                )}
                {askDebt && debts && (debtOptions.length > 0 ? (
                  <label className="field" data-field="debt">
                    <span>¿A cuál deuda?</span>
                    <select value={debtId} onChange={(e) => setDebtId(e.target.value)} {...invalid("debt")}
                            aria-describedby={debtRoom != null ? "debt-room" : undefined}>
                      <option value="">Elige la deuda</option>
                      {debtOptions.map((d) => (
                        <option key={d.id} value={d.id}>{d.creditor} · {d.concept}</option>
                      ))}
                    </select>
                    {debtRoom != null && (
                      <span className="hint" id="debt-room">
                        {(() => {
                          const left = debtRoom - Number(parseAmount(amount) ?? 0);
                          return left >= 0
                            ? `Le quedarán ${money(left, currency)} de ${money(chosenDebt!.amount, currency)}.`
                            : `A esa deuda solo le faltan ${money(debtRoom, currency)}.`;
                        })()}
                      </span>
                    )}
                    {fieldError("debt")}
                  </label>
                ) : (
                  <div className="notice" data-field="debt">
                    <p>Para que este pago rebaje lo que debes, primero anota la deuda en Deudas.</p>
                    <button type="button" className="button secondary small" onClick={() => { onClose(); navigate("/deudas"); }}>
                      Ir a Deudas
                    </button>
                    {fieldError("debt")}
                  </div>
                ))}
                {fixedOptions.length === 1 ? (
                  <label className="check next-month">
                    <input type="checkbox" checked={fixedId === fixedOptions[0]!.key} aria-describedby="fixed-help"
                           onChange={(e) => { setFixedId(e.target.checked ? fixedOptions[0]!.key : ""); setFixedTouched(true); }} />
                    <span>
                      Es tu pago fijo «{fixedOptions[0]!.name}»
                      {fixedOptions[0]!.month && ` atrasado de ${monthNameOf(fixedOptions[0]!.month)}`}
                      <span className="muted small" id="fixed-help">
                        {fixedId ? `Así sale de «Por pagar» de ${monthNameOf(fixedOptions[0]!.month ?? budgetIso)} y no se cuenta dos veces.`
                          : "Déjalo sin marcar si es otro gasto de esta categoría."}
                      </span>
                    </span>
                  </label>
                ) : fixedOptions.length > 1 && (
                  <label className="field">
                    <span>¿Es un pago fijo?</span>
                    <select value={fixedId} onChange={(e) => { setFixedId(e.target.value); setFixedTouched(true); }}>
                      <option value="">No es un pago fijo</option>
                      {fixedOptions.map((f) => <option key={f.key} value={f.key}>
                        {f.name} de {monthNameOf(f.month ?? budgetIso)}{f.month && " (atrasado)"}
                      </option>)}
                    </select>
                    {chosenFixed && <span className="hint">Así sale de «Por pagar» y no se cuenta dos veces.</span>}
                  </label>
                )}
                {kind === "gasto" && linkable && !chosenFixed && debtOptions.length > 0 && (
                  <label className="field">
                    <span>Es un abono a</span>
                    <select value={debtId} onChange={(e) => setDebtId(e.target.value)} aria-describedby="debt-room">
                      <option value="">No es un abono</option>
                      {debtOptions.map((d) => (
                        <option key={d.id} value={d.id}>{d.creditor} · {d.concept}</option>
                      ))}
                    </select>
                    {debtRoom != null && (
                      <span className="hint" id="debt-room">Le faltan {money(debtRoom, currency)}, contando este gasto.</span>
                    )}
                  </label>
                )}
              </>
            )}

            <div className="field-row">
              {kind === "mover" && (
                <label className="field grow">
                  <span>Nota (opcional)</span>
                  <input value={description} maxLength={200} onChange={(e) => setDescription(e.target.value)}
                         placeholder="Ahorro del mes" />
                </label>
              )}
              <label className="field">
                <span>Fecha</span>
                <input type="date" value={date} min="2000-01-01" onChange={(e) => setDate(e.target.value)} />
              </label>
            </div>
            {beforeOpening && (
              <p className="hint">
                «{beforeOpening.name}» empieza el {dateLabel(beforeOpening.openingDate)}.{" "}
                {kind === "mover" ? "Lo de antes de ese día no cambia su saldo."
                  : "Esto se anota en su mes, pero no cambia el saldo de esa cuenta."}
              </p>
            )}
            {showNextMonth && (
              <label className="check next-month">
                <input type="checkbox" checked={nextMonth} onChange={(e) => setNextMonth(e.target.checked)}
                       aria-describedby="next-month-help" />
                <span>
                  Es para el mes siguiente
                  <span className="muted small" id="next-month-help">
                    {nextMonth
                      ? `Cuenta en el presupuesto de ${followingMonthName(date)}. El saldo de tu cuenta ${kind === "ingreso" ? "sube" : "baja"} en la fecha de arriba.`
                      : `Márcalo si es para vivir ${followingMonthName(date)}, como el salario de fin de mes.`}
                  </span>
                </span>
              </label>
            )}

            {/* Los errores de un campo van bajo ese campo; aquí, los del servidor o la conexión. */}
            {error && !errorField && <p className="form-error" role="alert">{error}</p>}
            {duplicate && (
              <div className="duplicate" role="alert" ref={duplicateBox}>
                <p>
                  ¿Ya lo anotaste? Hay <strong>{duplicate.description}</strong> por{" "}
                  <strong className="figure">{money(duplicate.amount, duplicate.currency)}</strong> el mismo día
                  {(space.members.length > 1) && <>, anotado por {memberName(duplicate.createdBy)}</>}.
                </p>
                <div className="actions start">
                  <button type="submit" className="button secondary small">Sí, anotarlo igual</button>
                  <button type="button" className="button ghost small" onClick={onClose}>No, cancelar</button>
                </div>
              </div>
            )}

            <div className="sheet-actions">
              {editing && !confirmDelete && (
                <button type="button" className="button ghost danger" onClick={() => setConfirmDelete(true)}>
                  <Icon name="trash" size={18} /> Borrar
                </button>
              )}
              {editing && confirmDelete && (
                <span className="confirm-inline">
                  ¿Borrarlo?
                  <button type="button" className="button ghost danger" onClick={remove} disabled={busy}>Sí, borrar</button>
                  <button type="button" className="button ghost" onClick={() => setConfirmDelete(false)}>No</button>
                </span>
              )}
              <button type="submit" className="button primary" disabled={busy}>
                {busy ? "Guardando…" : editing ? "Guardar cambios" : kind === "mover" ? "Mover" : "Anotar"}
              </button>
            </div>
          </form>
        )}
    </dialog>,
    document.body,
  );
}

/** Un pago fijo al que se puede ligar un gasto. {@link month}: el mes atrasado, o null si es el del gasto. */
interface FixedOption {
  key: string;
  id: string;
  name: string;
  month: string | null;
  expectedAmount: number | null;
}

function fixedKeyOf(id: string, month: string | null): string {
  return month ? `${id}|${month}` : id;
}

/** «Cambio: ₡503 por dólar.» a partir de lo que salió (en esa moneda) y lo que entró (en la otra). */
function rateLabel(from: Currency, out: number, into: number): string {
  return `Cambio: ${money(from === "USD" ? into / out : out / into, "CRC")} por dólar.`;
}

function PlaceChips({ legend, places, selected, onSelect, empty, field, error }: {
  legend: string;
  places: Place[];
  selected: string;
  onSelect: (place: Place) => void;
  empty?: string;
  field?: Field;
  error?: ReactNode;
}) {
  // La moneda solo se marca si hay lugares en colones y en dólares.
  const mixed = new Set(places.map((p) => p.currency)).size > 1;
  return (
    <fieldset className="chips" data-field={field}
              {...(error && field ? { "aria-invalid": true, "aria-describedby": `error-${field}` } : {})}>
      <legend>{legend}</legend>
      {places.length === 0 && empty && <p className="muted small">{empty}</p>}
      <div className="chip-row">
        {places.map((p) => (
          <button key={p.id} type="button" className="chip" aria-pressed={p.id === selected} onClick={() => onSelect(p)}>
            {p.name}{mixed && <span className="chip-note"> {p.currency === "USD" ? "$" : "₡"}</span>}
          </button>
        ))}
      </div>
      {error}
    </fieldset>
  );
}
