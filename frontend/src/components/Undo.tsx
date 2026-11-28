import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { messageOf } from "../api";
import { useApp } from "../state";
import { Icon } from "./Icon";

/** Cuánto se puede deshacer un borrado antes de que ocurra de verdad. */
const UNDO_MS = 6000;
/** Cuánto se ve un aviso de que algo salió bien («Anotado: …»). */
const NOTICE_MS = 4000;

interface Notice {
  text: string;
  action?: { label: string; run: () => void };
}

interface Pending {
  id: string;
  label: string;
  run: () => Promise<unknown>;
  timer: number;
}

interface UndoState {
  /** Lo que ya no se muestra porque está por borrarse. */
  hidden: ReadonlySet<string>;
  /** Borra en unos segundos; mientras tanto se puede deshacer. */
  schedule: (id: string, label: string, run: () => Promise<unknown>) => void;
  /**
   * Aviso corto de que algo salió bien, abajo y uno a la vez. Si hay un «Deshacer» a la
   * vista, no lo tapa: deshacer importa más.
   */
  notify: (text: string, action?: Notice["action"]) => void;
}

const Ctx = createContext<UndoState | null>(null);

export function useUndo(): UndoState {
  const value = useContext(Ctx);
  if (!value) throw new Error("useUndo fuera de UndoProvider");
  return value;
}

/**
 * Borrar con «Deshacer»: lo borrado desaparece al instante, pero el borrado de verdad ocurre
 * UNDO_MS después. Deshacer solo cancela; no se vuelve a crear nada (así no cambia quién lo
 * anotó ni le llega a la pareja un aviso de algo que no se borró). Si la app se cierra antes,
 * el borrado se intenta en ese momento; si no alcanza, el movimiento sigue ahí (nada se pierde).
 */
export function UndoProvider({ children }: { children: ReactNode }) {
  const { touch } = useApp();
  const [pending, setPending] = useState<Pending | null>(null);
  const [error, setError] = useState<string | null>(null);
  // Lo que falló al borrar, para poder intentarlo de nuevo desde el aviso.
  const [failed, setFailed] = useState<Pending | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const noticeTimer = useRef(0);
  const current = useRef<Pending | null>(null);
  const toast = useRef<HTMLDivElement>(null);

  const commit = useCallback(async (p: Pending) => {
    window.clearTimeout(p.timer);
    if (current.current === p) {
      current.current = null;
      setPending(null);
    }
    try {
      await p.run();
    } catch (e) {
      setError(messageOf(e, "No se pudo borrar."));
      setFailed(p);
    } finally {
      touch();
    }
  }, [touch]);

  const schedule = useCallback((id: string, label: string, run: () => Promise<unknown>) => {
    if (current.current) void commit(current.current);
    const p: Pending = { id, label, run, timer: 0 };
    // Si el foco está en «Deshacer» cuando se acaba el tiempo, se espera a que salga:
    // quien está por tocarlo con teclado o lector de pantalla no lo pierde.
    const expire = () => {
      if (toast.current?.contains(document.activeElement)) p.timer = window.setTimeout(expire, 1000);
      else void commit(p);
    };
    p.timer = window.setTimeout(expire, UNDO_MS);
    current.current = p;
    setError(null);
    setFailed(null);
    setNotice(null);
    setPending(p);
  }, [commit]);

  const notify = useCallback((text: string, action?: Notice["action"]) => {
    if (current.current) return;
    window.clearTimeout(noticeTimer.current);
    setError(null);
    setFailed(null);
    setNotice({ text, action });
    // Igual que «Deshacer»: si el foco está en el aviso, se espera a que salga.
    const expire = () => {
      if (toast.current?.contains(document.activeElement)) noticeTimer.current = window.setTimeout(expire, 1000);
      else setNotice(null);
    };
    noticeTimer.current = window.setTimeout(expire, NOTICE_MS);
  }, []);

  useEffect(() => () => window.clearTimeout(noticeTimer.current), []);

  const retryFailed = () => {
    const p = failed;
    setError(null);
    setFailed(null);
    if (p) void commit(p);
  };

  const undo = () => {
    const p = current.current;
    if (!p) return;
    window.clearTimeout(p.timer);
    current.current = null;
    setPending(null);
  };

  useEffect(() => {
    const flush = () => {
      if (current.current) void commit(current.current);
    };
    window.addEventListener("pagehide", flush);
    return () => window.removeEventListener("pagehide", flush);
  }, [commit]);

  const value = useMemo<UndoState>(() => ({
    hidden: pending ? new Set([pending.id]) : new Set<string>(),
    schedule,
    notify,
  }), [pending, schedule, notify]);

  return (
    <Ctx.Provider value={value}>
      {children}
      {/* La región existe desde el inicio (si no, los lectores de pantalla no anuncian lo que
          entra) y tiene nombre, para encontrar los avisos siempre en el mismo lugar. */}
      <div role="region" aria-label="Avisos">
        <div aria-live="polite">
          {(pending || error) ? (
            <div ref={toast} className={`undo-toast${error ? " error" : ""}`}>
              {error && <Icon name="alert" size={18} />}
              <span>{error ?? pending?.label}</span>
              {pending && !error && (
                <button type="button" className="button secondary small" onClick={undo}>Deshacer</button>
              )}
              {error && failed && (
                <button type="button" className="button secondary small" onClick={retryFailed}>Reintentar</button>
              )}
              {error && (
                <button type="button" className="icon-button" onClick={() => { setError(null); setFailed(null); }}
                        aria-label="Cerrar aviso">
                  <Icon name="close" size={18} />
                </button>
              )}
            </div>
          ) : notice && (
            <div ref={toast} className="undo-toast">
              <Icon name="check" size={18} />
              <span>{notice.text}</span>
              {notice.action && (
                <button type="button" className="button secondary small"
                        onClick={() => { notice.action?.run(); setNotice(null); }}>
                  {notice.action.label}
                </button>
              )}
            </div>
          )}
        </div>
      </div>
    </Ctx.Provider>
  );
}
