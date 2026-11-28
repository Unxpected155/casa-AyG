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

const root = document.getElementById("root");
if (root) {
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
}
