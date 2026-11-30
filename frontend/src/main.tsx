import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
// Fuentes empaquetadas con la app (la CSP solo permite 'self', nada de CDNs).
import "@fontsource/ibm-plex-serif/400.css";
import "@fontsource/ibm-plex-serif/500.css";
import "@fontsource/ibm-plex-serif/600.css";
import "@fontsource/ibm-plex-serif/400-italic.css";
import "@fontsource/ibm-plex-serif/500-italic.css";
import "@fontsource/ibm-plex-serif/600-italic.css";
import "@fontsource-variable/ibm-plex-sans";
import "./styles/tokens.css";
import "./styles/base.css";
import "./styles/app.css";
import "./styles/messages.css";
import { App } from "./App";
import { AppProvider } from "./state";
import { UndoProvider } from "./components/Undo";
import { ErrorBoundary } from "./components/Problem";

/**
 * Espera a que lleguen las letras que se ven al abrir (precargadas en index.html), como máximo
 * 1 segundo: así no se ve un instante la letra de respaldo y luego el cambio. Con una red muy
 * lenta, la app se dibuja igual al segundo y la letra cambia cuando llegue.
 */
function fontsReady(): Promise<unknown> {
  if (!("fonts" in document)) return Promise.resolve();
  const faces = ['16px "IBM Plex Sans Variable"', '600 40px "IBM Plex Serif"', '500 32px "IBM Plex Serif"',
    'italic 400 20px "IBM Plex Serif"'];
  return Promise.race([
    Promise.all(faces.map((f) => document.fonts.load(f))).catch(() => undefined),
    new Promise((resolve) => window.setTimeout(resolve, 1000)),
  ]);
}

const root = document.getElementById("root");
if (root) void fontsReady().then(() => {
  createRoot(root).render(
    <StrictMode>
      {/* La red de seguridad va por fuera de todo: si algo falla al dibujarse, nunca queda en blanco. */}
      <ErrorBoundary>
        <AppProvider>
          <UndoProvider>
            <App />
          </UndoProvider>
        </AppProvider>
      </ErrorBoundary>
    </StrictMode>,
  );
});
