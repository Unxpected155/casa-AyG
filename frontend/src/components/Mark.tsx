// La marca de Casa A&G (DESIGN.md → Ícono): dos arcos, uno por persona; lo que comparten,
// en arena dorada, es La casa. Es el mismo dibujo de docs/icono/icono.svg, sin el fondo cacao,
// para usarla sobre el lino (claro) o el cacao profundo (oscuro).
export function Mark({ className = "" }: { className?: string }) {
  return (
    <svg className={`mark ${className}`.trim()} viewBox="122 132 268 258" aria-hidden="true">
      <path className="mark-house" d="M216 376V226A80 80 0 0 1 256 156.7A80 80 0 0 1 296 226V376Z" />
      <path className="mark-arcs" pathLength={1}
            d="M136 376V226A80 80 0 0 1 296 226V376ZM216 376V226A80 80 0 0 1 376 226V376Z" />
    </svg>
  );
}
