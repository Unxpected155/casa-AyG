// ¿El teléfono tiene internet? navigator.onLine puede decir «sí» con una red que no sale a
// internet, pero cuando dice «no», es seguro que no hay conexión. Se usa solo para avisar.
import { useSyncExternalStore } from "react";

function subscribe(onChange: () => void): () => void {
  window.addEventListener("online", onChange);
  window.addEventListener("offline", onChange);
  return () => {
    window.removeEventListener("online", onChange);
    window.removeEventListener("offline", onChange);
  };
}

export function useOnline(): boolean {
  return useSyncExternalStore(subscribe, () => navigator.onLine);
}
