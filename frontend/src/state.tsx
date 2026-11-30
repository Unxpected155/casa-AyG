import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api, ApiError, isNetworkError } from "./api";
import { currentMonth, shiftMonth, type YearMonth } from "./format";
import { applyTheme } from "./theme";
import type { Category, Me, Place, Space } from "./types";

/** Lo que enseña la guía del primer uso (V31). */
export type HintId = "BIENVENIDA" | "ANOTAR" | "VOY_BIEN" | "CERRAR_MES";

export type Session =
  | { kind: "loading" }
  | { kind: "anonymous" }
  | { kind: "enrolling" } // sesión de código: solo puede registrar passkeys
  | { kind: "ready"; me: Me }
  // No se pudo preguntar si hay sesión: sin internet, o el servidor no responde. No es
  // lo mismo que no tener sesión: no se manda a la pantalla de entrar.
  | { kind: "unreachable"; reason: "offline" | "server" };

interface AppState {
  session: Session;
  reloadSession: () => Promise<void>;
  spaces: Space[];
  space: Space | null;
  selectSpace: (id: string) => void;
  categories: Category[];
  /** Lugares del espacio (incluye archivados), con su saldo a hoy. */
  places: Place[];
  /** Ya llegaron los lugares del espacio actual (para no confundir «cargando» con «sin cuentas»). */
  placesReady: boolean;
  /** La guía: lo que esta persona ya vio, y marcar o volver a ver. */
  hintsSeen: HintId[];
  seeHint: (id: HintId) => void;
  resetHints: () => Promise<void>;
  month: YearMonth;
  moveMonth: (delta: number) => void;
  /** Sube cada vez que cambian los datos, para que las pantallas recarguen. */
  version: number;
  touch: () => void;
  memberName: (userId: string) => string;
}

const Ctx = createContext<AppState | null>(null);

export function useApp(): AppState {
  const value = useContext(Ctx);
  if (!value) throw new Error("useApp fuera de AppProvider");
  return value;
}

export function AppProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session>({ kind: "loading" });
  const [spaces, setSpaces] = useState<Space[]>([]);
  const [spaceId, setSpaceId] = useState<string | null>(null);
  const [categories, setCategories] = useState<Category[]>([]);
  const [places, setPlaces] = useState<Place[]>([]);
  const [month, setMonth] = useState<YearMonth>(currentMonth);
  const [version, setVersion] = useState(0);
  const [placesFor, setPlacesFor] = useState<string | null>(null);
  // Lo marcado en esta sesión, antes de que vuelva a llegar /api/me.
  const [justSeen, setJustSeen] = useState<HintId[]>([]);

  const reloadSession = useCallback(async () => {
    try {
      const me = await api.get<Me>("/api/me");
      const list = await api.get<Space[]>("/api/spaces");
      setSpaces(list);
      // Por defecto: el espacio familiar activo si existe; si no, el personal activo.
      setSpaceId((prev) => {
        if (prev && list.some((s) => s.id === prev)) return prev;
        const active = list.filter((s) => !s.archived);
        return (active.find((s) => s.kind === "FAMILIA") ?? active[0] ?? list[0])?.id ?? null;
      });
      setSession({ kind: "ready", me });
      applyTheme(me.theme ?? "AUTO");
    } catch (error) {
      if (error instanceof ApiError && error.status === 403) setSession({ kind: "enrolling" });
      else if (isNetworkError(error)) setSession({ kind: "unreachable", reason: "offline" });
      else if (error instanceof ApiError && error.status >= 500) setSession({ kind: "unreachable", reason: "server" });
      else setSession({ kind: "anonymous" });
    }
  }, []);

  useEffect(() => {
    void reloadSession();
  }, [reloadSession]);

  const space = spaces.find((s) => s.id === spaceId) ?? null;

  useEffect(() => {
    if (!space) {
      setCategories([]);
      setPlaces([]);
      return;
    }
    let cancelled = false;
    api.get<Category[]>(`/api/spaces/${space.id}/categories`)
      .then((list) => !cancelled && setCategories(list))
      .catch(() => !cancelled && setCategories([]));
    api.get<Place[]>(`/api/spaces/${space.id}/places`)
      .then((list) => { if (!cancelled) { setPlaces(list); setPlacesFor(space.id); } })
      .catch(() => !cancelled && setPlaces([]));
    return () => {
      cancelled = true;
    };
  }, [space, version]);

  // Saldos en tiempo real: el servidor avisa cuando cambia algo de este espacio (lo anotó la
  // otra persona, u otro teléfono tuyo) y las pantallas vuelven a pedir sus datos. El aviso no
  // trae datos. Solo se escucha mientras la app está a la vista; al volver, se pone al día.
  const sessionReady = session.kind === "ready";
  const liveSpaceId = space?.id ?? null;
  useEffect(() => {
    if (!sessionReady || !liveSpaceId) return;
    let source: EventSource | null = null;
    let connectedBefore = false;
    let failures = 0;
    let debounce: number | undefined;
    let retry: number | undefined;

    // Varios avisos seguidos (un cierre de mes, por ejemplo) hacen una sola recarga.
    const refresh = () => {
      window.clearTimeout(debounce);
      debounce = window.setTimeout(() => setVersion((v) => v + 1), 300);
    };
    const close = () => {
      source?.close();
      source = null;
      window.clearTimeout(retry);
    };
    const open = () => {
      if (source || document.visibilityState !== "visible") return;
      const es = new EventSource(`/api/spaces/${liveSpaceId}/events`);
      source = es;
      es.addEventListener("ready", () => {
        failures = 0;
        // Al reconectarse pudo haberse perdido algo: se recarga una vez.
        if (connectedBefore) refresh();
        connectedBefore = true;
      });
      es.addEventListener("change", refresh);
      es.onerror = () => {
        // Cerrado del todo (el servidor dijo que no, o se cayó): se reintenta con calma.
        // Si no, el navegador ya está reintentando solo.
        if (es.readyState !== EventSource.CLOSED) return;
        source = null;
        failures += 1;
        retry = window.setTimeout(open, Math.min(60_000, 2_000 * 2 ** Math.min(failures, 5)));
      };
    };
    const onVisibility = () => (document.visibilityState === "visible" ? open() : close());

    open();
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      document.removeEventListener("visibilitychange", onVisibility);
      window.clearTimeout(debounce);
      close();
    };
  }, [sessionReady, liveSpaceId]);

  const seenFromServer = session.kind === "ready" ? (session.me.hintsSeen ?? []) as HintId[] : [];
  const hintsSeen = useMemo(() => [...new Set([...seenFromServer, ...justSeen])],
    [seenFromServer.join(","), justSeen]);

  const value = useMemo<AppState>(() => {
    const names = new Map<string, string>();
    for (const s of spaces) for (const m of s.members) names.set(m.id, m.displayName);
    return {
      session,
      reloadSession,
      spaces,
      space,
      selectSpace: setSpaceId,
      categories,
      places,
      placesReady: space !== null && placesFor === space.id,
      hintsSeen,
      seeHint: (id) => {
        setJustSeen((s) => (s.includes(id) ? s : [...s, id]));
        void api.post(`/api/me/hints/${id}`).catch(() => {});
      },
      resetHints: async () => {
        await api.del("/api/me/hints");
        setJustSeen([]);
        await reloadSession();
      },
      month,
      moveMonth: (delta) => setMonth((m) => shiftMonth(m, delta)),
      version,
      touch: () => setVersion((v) => v + 1),
      memberName: (id) => names.get(id) ?? "Alguien",
    };
  }, [session, reloadSession, spaces, space, categories, places, placesFor, hintsSeen, month, version]);

  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
