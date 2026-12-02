import { Component, useEffect, type ErrorInfo, type ReactNode } from "react";
import { HOUSE_NAME } from "../houseName";
import { navigate } from "../router";
import { useApp } from "../state";
import { Icon } from "./Icon";

/** Pantalla completa y tranquila para cuando algo impide mostrar la app. */
function ProblemScreen({ title, children, actions }: { title: string; children: ReactNode; actions: ReactNode }) {
  return (
    <main className="problem" id="contenido">
      <span className="boot-mark" aria-hidden="true">{HOUSE_NAME}</span>
      <h1>{title}</h1>
      {children}
      <div className="problem-actions">{actions}</div>
    </main>
  );
}

/**
 * Al abrir la app no se pudo preguntar por la sesión. Antes se mandaba a la pantalla de entrar,
 * como si se hubiera cerrado la sesión; ahora se dice qué pasó. Al volver el internet, se
 * reintenta solo.
 */
export function Unreachable({ reason }: { reason: "offline" | "server" }) {
  const { reloadSession } = useApp();
  useEffect(() => {
    const retry = () => void reloadSession();
    window.addEventListener("online", retry);
    return () => window.removeEventListener("online", retry);
  }, [reloadSession]);
  const offline = reason === "offline";
  return (
    <ProblemScreen
      title={offline ? "No hay conexión" : "La app no responde"}
      actions={<button type="button" className="button primary" onClick={() => void reloadSession()}>Reintentar</button>}
    >
      <p>
        {offline
          ? "Revisa el internet del teléfono. Tu sesión sigue abierta y tus datos están a salvo."
          : "No es tu teléfono: el servidor de la casa no contesta en este momento. Tus datos están a salvo. Intenta de nuevo en un rato."}
      </p>
    </ProblemScreen>
  );
}

/** Franja arriba mientras el teléfono no tiene internet. Se quita sola al volver. */
export function OfflineStrip({ online }: { online: boolean }) {
  return (
    <div role="status" className="offline-slot">
      {!online && (
        <p className="offline-strip">
          <Icon name="offline" size={18} />
          Sin conexión. Lo que ves puede no estar al día.
        </p>
      )}
    </div>
  );
}

interface BoundaryState {
  failed: boolean;
}

/**
 * Red de seguridad: si una pantalla falla al dibujarse, React borraría todo y quedaría en
 * blanco. Aquí se muestra qué pasó y cómo seguir. Reintentar vuelve a dibujar la misma pantalla.
 */
export class ErrorBoundary extends Component<{ children: ReactNode }, BoundaryState> {
  state: BoundaryState = { failed: false };

  static getDerivedStateFromError(): BoundaryState {
    return { failed: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    // Solo en la consola del navegador: no se envía a ningún lado.
    console.error("Casa A&G: una pantalla falló", error, info.componentStack);
  }

  private retry = () => this.setState({ failed: false });

  private goHome = () => {
    navigate("/");
    this.setState({ failed: false });
  };

  render(): ReactNode {
    if (!this.state.failed) return this.props.children;
    return (
      <ProblemScreen
        title="Algo salió mal en esta pantalla"
        actions={
          <>
            <button type="button" className="button primary" onClick={this.retry}>Reintentar</button>
            <button type="button" className="button ghost" onClick={this.goHome}>Ir al Mes</button>
          </>
        }
      >
        <p>Fue un error de la app, no tuyo. Tus datos están a salvo.</p>
      </ProblemScreen>
    );
  }
}
