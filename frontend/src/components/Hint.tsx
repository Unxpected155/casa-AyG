import type { ReactNode } from "react";
import { useApp, type HintId } from "../state";

/**
 * Un globo corto de la guía (PRODUCT.md, «Primer uso y ritmo»): sale una sola vez por persona,
 * junto al botón real, con para qué sirve y «Entendido». Lo visto se guarda en el servidor.
 */
export function Hint({ id, title, children, className = "", when = true }: {
  id: HintId; title: string; children: ReactNode; className?: string; when?: boolean;
}) {
  const { hintsSeen, seeHint } = useApp();
  if (!when || hintsSeen.includes(id)) return null;
  return (
    <aside className={`hint-bubble ${className}`.trim()} aria-label={`Consejo: ${title}`}>
      <p className="hint-bubble-title">{title}</p>
      <p className="hint-bubble-text">{children}</p>
      <button type="button" className="hint-bubble-ok" onClick={() => seeHint(id)}>Entendido</button>
    </aside>
  );
}
