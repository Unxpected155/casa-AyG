# Product

## Register
product

## Propósito
Llevar las finanzas personales y del hogar durante toda la vida, para ser responsable con el
dinero: saber cuánto tengo, cuánto entra y sale, si voy bien, y avanzar hacia cualquier meta
(fondo de emergencia, casarse, un carro, el retiro). En colones y dólares, sin hojas de cálculo.

Para quién: hoy, una pareja (gabito y Alli). En prueba con familia y amigos (una persona sola y
dos parejas), cada casa con su propia app y su propia base de datos en el servidor de Gabito (ver
[docs/casas-en-mi-servidor.md](docs/casas-en-mi-servidor.md)); quien prefiera su propio servidor
sigue [docs/instalar-para-amigos.md](docs/instalar-para-amigos.md). No es un servicio público: la
prueba sirve para ver si la app le sirve a más gente antes de pensar en venderla.

## Usuario principal
Personas que no usan mucha tecnología ni saben de finanzas. La app se entiende sin explicación
desde la primera vez. Momentos de uso: de pie y con prisa al pagar (anotar en menos de 10 s),
y con calma en la noche (revisar cómo va el mes).

## Principios (no negociables)
1. Todo estado vacío explica qué falta y ofrece un botón para crearlo ahí mismo.
2. Lenguaje claro, sin jerga financiera; si una palabra es inevitable, se explica donde aparece.
3. Los estados llevan texto, no solo color. Nada de rojo de alarma: calma con el dinero.
4. Los saldos se muestran en tiempo real: lo que anota la otra persona aparece solo, sin recargar.
5. Un solo camino claro para empezar: cuenta, ingreso, gasto.
6. Privada y segura: se entra con huella o cara (passkeys), nunca con contraseñas.
7. La app registra y calcula; las decisiones con el dinero son de las personas.

## Reglas de dominio

### Dinero: tres partes
- **Ahorrado:** el saldo de los lugares marcados como «de ahorro» (los CDP, y sobres o cuentas
  que la persona marque así). Dejar dinero en la cuenta principal NO es ahorro.
- **Disponible:** lo que está en las cuentas que no son de ahorro.
- **Te sobra:** lo disponible menos lo que falta gastar del presupuesto del mes, los pagos
  fijos pendientes y las cuotas de deudas pendientes. Es lo que se puede usar sin tocar lo
  ahorrado ni lo planeado. Un gasto anotado con fecha futura de este mes (o lo que se moverá a un
  ahorro) sigue restándose hasta que llega su día.
- **Ningún movimiento hace aparecer o desaparecer dinero:** mover dinero necesita una fecha que
  cuente en las dos cuentas, y una cuenta con saldo no se archiva.
- **Cambiar colones y dólares:** es mover dinero entre dos cuentas, con dos montos: cuánto salió y
  cuánto entró, como dice el comprobante. No es gasto ni ingreso, y la app no pone el tipo de
  cambio. Si va a un ahorro (o sale de él), cuenta lo que salió de lo disponible o volvió a él.
- **Pagos fijos atrasados:** uno sin pagar al terminar su mes pasa al siguiente como atrasado,
  arriba en «Por pagar», y se resta de «Te sobra» con el dinero de su categoría (si el presupuesto
  de la categoría ya alcanza para cubrirlo, no se resta otra vez). Se va al pagarlo (el gasto cuenta
  en el mes en que se paga) o con «Quitar», que solo quita ese mes. Pausarlo quita sus atrasados.
- **Cuadrar con el banco:** la persona escribe el saldo que dice el banco (con sus sobres, si
  tiene) o el que contó, y la diferencia queda como «Ajuste»: cambia el saldo, pero no es gasto, ingreso,
  ahorro del mes ni dinero apartado. No se edita: se borra y se cuadra de nuevo.
- **«Es para el mes siguiente»:** un movimiento puede contar en el presupuesto del mes que
  viene (el salario del último día hábil, y el diezmo o el alquiler que se pagan con él). El
  saldo de la cuenta sigue la fecha real; el presupuesto, el resumen, el ahorro del mes, los
  avisos, los pagos fijos, las cuotas y el cierre de La casa lo cuentan en el mes siguiente.
  La casilla sale siempre en los ingresos y, en los últimos 7 días del mes, también en los gastos.

### Ahorro
- El ahorro es una transferencia hacia un lugar de ahorro, no un gasto.
- Dos métricas separadas, en tiempo real:
  (a) **Saldo ahorrado actual.**
  (b) **Tasa de ahorro del mes en curso:** lo que entró neto a lugares de ahorro este mes,
      dividido entre los ingresos del mes, comparada con el promedio de los meses cerrados.
- Un depósito a mitad de mes cuenta de inmediato en ambas. Sacar dinero de un ahorro la baja.
- **Toda meta (también el fondo de emergencia) tiene al menos una cuenta, y solo de ahorro.**
  A una cuenta con una meta no se le puede quitar «Es de ahorro» sin cambiar antes la meta.
  Ligar una cuenta de gastos haría que todo su saldo, y cada ingreso y gasto, contara como avance.
  Al crear la meta se elige «¿Dónde está el dinero?»:
  - **En una cuenta aparte:** un CDP, o una cuenta o sobre marcado «Es de ahorro».
  - **Dentro de mi cuenta de gastos:** la app crea dentro de esa cuenta un sobre de ahorro con el
    nombre de la meta y le mueve lo que ya está apartado. Los gastos siguen saliendo de la cuenta;
    el sobre no se toca. En Cuentas, debajo de los sobres de un banco, sale el total del banco
    (lo que dice el estado de cuenta).

### Apartados (definido el 2026-12-04)
Juntar desde ya, poco a poco o de una vez, el dinero de un gasto futuro, y que al llegar su
fecha se sume solo al presupuesto de ese mes.
- **Qué es:** un sobre ligado a una **fecha y una categoría de gasto** («Marchamo · 15 abr 2027»).
  No es ahorro: no es meta, no cuenta en la tasa de ahorro, el planeador ni el diezmo. Vive en
  una cuenta de La casa o personal, en la moneda de esa cuenta. Un sobre normal puede volverse
  apartado (lo que tiene cuenta desde ese momento) y un apartado puede volver a ser sobre normal.
- **Monto a juntar:** opcional. **Fecha estricta** («tiene que estar ese día», por defecto) o
  **flexible** («se puede aplazar»); se puede cambiar después.
- **Repetir:** cada X semanas, cada X meses, un día fijo en los meses elegidos, o sin repetir.
  Solo existe la siguiente: se crea cuando se usa o se cierra la anterior, con la misma meta.
- **Recomendación del mes:** con monto, lo que falta entre los meses que quedan antes de la fecha
  (si la fecha cae este mes, lo que falta completo). Si «Te sobra» no alcanza, primero los
  estrictos por fecha y luego los flexibles; si no alcanza para uno, se dice con calma y el campo
  queda vacío para que la persona escriba su cifra. Sin monto, solo se muestra cuánto sobra.
- **Antes de la fecha:** el saldo del apartado sigue en Disponible pero se resta de «Te sobra» y
  no se reparte al cerrar el mes. Sacar dinero antes es quitarlo del apartado.
- **En el mes de la fecha:** el presupuesto de la categoría es lo escrito **más** lo apartado
  (saldo del sobre al empezar el mes más lo que se le agregue ese mes, menos lo que se deje o se
  pase para después), con el desglose a la vista.
  En dólares se convierte con el tipo de cambio del BCCR del día 1, fijo todo el mes. Desde ese
  mes ya no se resta aparte de «Te sobra». «Saqué dinero de este sobre» pide monto (lleno con
  todo) y cuenta destino, y queda como una transferencia.
- **Si falta dinero al llegar la fecha:** flexible, la app ofrece aplazarlo; estricto, se usa lo
  que haya y Plan muestra cuánto faltó.
- **Resumen y cierre:** el mes en que se aparta muestra «Apartado para {mes}» (resta de lo que
  quedó); el mes de la fecha, «Viene de {mes}» (suma, solo lo juntado en meses anteriores). Lo que
  se deja para la próxima vez cuenta otra vez como apartado. No es ingreso. El cierre de La casa usa
  esos números. Si al cerrar el mes de la fecha quedó dinero, la app pregunta: devolverlo a la
  cuenta, pasarlo a otro sobre o dejarlo para la próxima vez.
- **Dónde se ve:** en Plan, una línea «Ver mis apartados · N tocan este mes» que abre la lista;
  en Plan de un mes futuro, en cada categoría, «Ya tienes ₡X en…» o «Apartar desde ya»; en
  Cuentas, como sobres con su fecha. Sin pestaña nueva ni avisos push.

### Fondo de emergencia
- Meta por defecto: 3 meses de gastos, configurable por la persona.
- Gastos de referencia: promedio de los meses cerrados que tienen datos (hasta 3). Si todavía
  no hay meses cerrados con gastos, se usa el presupuesto del mes, que en cada categoría nunca es
  menos que sus pagos fijos.
- Un fondo completo sigue saliendo en «¿Voy bien?»; si se usa, se dice cuánto falta para volver a llenarlo.
- Los gastos en dólares se convierten a colones con el tipo de cambio del BCCR. Los colones
  van siempre primero.

### Diezmo
- La casilla «Dar diezmo» viene apagada por defecto en cada ingreso; la persona decide si aplica.
- La casilla muestra el monto (10 % del bruto) mientras se escribe el ingreso, y destella una
  sola vez, en ocre, cuando se escribe el monto. Nunca palpita en bucle.
- Marcarla no anota el gasto: suma a **«Diezmo por dar»**. Anotar un gasto en la categoría
  «Diezmo» lo baja.
- Lo pendiente se arrastra de mes a mes hasta darlo.
- Lo que se da cubre primero lo pendiente en su moneda; lo que se dio de más cubre lo de la otra,
  al tipo de cambio del BCCR del día en que se dio.
- Los intereses del CDP son ingresos: si se marca al renovar, también suman.

### CDP
- La persona define todos los datos al crear Y al renovar: plazo, tasa, impuesto, base de
  días, capital y aporte. Al renovar se ofrecen los de la vez anterior, ya llenos.
- Al renovar se puede retirar parte del capital o sumarle. Lo que se suma sale de la cuenta de
  los intereses; lo que se retira va a la cuenta que la persona elija.
- El interés del plazo que terminó se calcula con los datos de ese plazo; los que se escriben
  al renovar valen para el plazo que empieza.
- Al renovar, el CDP no puede quedar en cero: para cerrarlo se saca el dinero y se archiva.
- La app calcula intereses e impuesto con esos datos, nunca con valores fijos.

### Deudas
- Lo que falta sale de los abonos (y de lo pagado antes y lo perdonado).
- Un gasto en «Pago de deudas» siempre es un abono: al anotarlo se elige a cuál deuda va. Si no
  hay deudas anotadas, la app pide anotarla primero en Deudas.
- Con fecha límite: «Necesitas ₡X al mes para terminar a tiempo; tu promedio es ₡Y», con estado.
- El mes en curso no baja el promedio hasta que pasa el día de la cuota (sin día, el fin de mes),
  y su pago cuenta entre los que faltan mientras no se haya hecho.
- Sin fecha límite: lo que llevas, lo que falta, y «a tu ritmo terminarías en…» como estimado.

### La casa
- Todo el dinero de la pareja entra a la casa; cada quien conserva su espacio personal.
- Un aporte de lo personal a la casa cuenta como ingreso de la casa. Sus dos lados se corrigen y se
  borran juntos, y solo lo hace quien aportó (un lado está en su espacio personal).
- Lo que entra directo a un ahorro de la casa es ahorro: no se reparte al cerrar el mes.
- Ambos editan todo, con historial de quién cambió qué.
- **Dinero personal: no es fijo ni obligatorio.** Se decide juntos al cerrar el mes:
  1. La app muestra cuánto se puede repartir sin tocar ahorros ni lo que necesita el mes
     siguiente (presupuesto, pagos fijos, cuotas).
  2. Sugerencia: «el porcentaje que les recomiendo es X», con un botón «Usar la sugerencia»
     que llena el mismo monto para los dos.
  3. Cada monto se puede cambiar, y puede ser distinto para cada uno, o «este mes no».
  4. Uno propone y el otro aprueba con passkey. Sin el sí de los dos no se paga nada.
  5. Queda registrado en el historial del mes.

### Facturas
- Se leen del buzón de correo las facturas Y los tiquetes electrónicos. Nada se anota solo:
  la persona elige dónde va. La categoría se sugiere por lo que eligió antes en ese comercio.
- Un tiquete es de quien diga su cédula, si la trae; si no, de la persona dueña de la variante
  del correo de la casa a la que llegó (casa+usuario@...). Cada quien ve la suya en Facturas.
- Un tiquete puede entrar sin la respuesta de Hacienda: se muestra «sin confirmar por Hacienda»
  y se marca confirmado si la respuesta llega después. Una factura siempre necesita la respuesta.

### Planeador de metas (reemplaza al simulador actual)
Responde, con los datos reales, dos preguntas:
1. **«¿Cuándo llego a cada meta?»** Toma lo que de verdad se puede apartar al mes (según la
   historia) y lo reparte entre todas las metas por prioridad, con una fecha realista para cada una.
2. **«¿Voy como planeé?»** Se guarda un plan y cada mes se compara contra lo que pasó.
Los cálculos son exactos y en código, sin IA.
- Apartar para metas es opcional: nada se aparta solo, guardar un plan es opcional y la
  comparación muestra los números sin juicios ni avisos («planearon ₡X · apartaron ₡Y»).
- El monto viene lleno con una recomendación: «Recomiendo apartar ₡X al mes para llegar a
  {meta} en {mes}» (el mínimo para que todas las metas con fecha lleguen a tiempo); sin metas con
  fecha, lo que en promedio sobró (ingresos menos gastos de los últimos 3 meses completos).
- Reparto mes a mes por prioridad: cada meta con fecha recibe lo que necesita para llegar a
  tiempo, mientras alcance; lo que sobra va a la meta más importante sin terminar.

### Primer uso y ritmo (guía interactiva, definida el 2026-11-30)
- **Primer día, lo mínimo:** (1) entrar: código, passkey y agregar la app a la pantalla de
  inicio; (2) tus cuentas: dónde está el dinero hoy; (3) tus pagos fijos: con su día.
- **Cuando lo necesites:** presupuesto, metas, deudas, CDP y diezmo, facturas, avisos, La casa.
- **El ritmo:** cuando pase algo, anotarlo (no es diario: hay días sin movimientos); cada semana,
  revisar «¿Voy bien?», facturas y movimientos; cada mes, cerrar el mes y planear el siguiente.
- **Guía dentro de la app, interactiva:** un asistente de preguntas el primer día que deja
  listas las cuentas y los pagos fijos (se puede saltar), y globos cortos la primera vez que se
  abren Anotar, «¿Voy bien?» y Cerrar el mes. Todo se vuelve a ver en Más → Guía.

### Notificaciones push
- Nunca llevan montos en el texto.
- Tipos:
  - **Seguridad** (siempre encendidas): passkey nueva o uso de un código de recuperación.
  - **Por pagar:** un pago fijo o la cuota de una deuda vence en N días.
  - **CDP:** el día antes y el día que vence (no insiste después).
  - **Presupuesto:** una categoría llegó al 80 % o al 100 %, una vez por mes.
  - **La casa:** propuesta de dinero personal; el mes está listo para cerrar (día 1).
  - **Facturas:** un resumen al día (6 p. m.), no una por factura.
  - **Diezmo:** un recordatorio cada quincena si hay diezmo por dar (días 1 y 16, 9 a. m.).
  - **Metas:** una meta llegó al 25, 50, 75 o 100 %.
  - **Nunca:** cada movimiento que anota la otra persona.
- Cada tipo se enciende y apaga desde Perfil (menos seguridad).
- Horas de silencio de 9 p. m. a 7 a. m. (menos seguridad): lo que pase en ese rato se guarda y
  llega a las 7 a. m.
- Como máximo, un aviso de cada tipo al día.

## Alcance
**Dentro:** cuentas y sobres, movimientos, presupuesto, metas y planeador, CDP, deudas, La casa
y el dinero personal, facturas y tiquetes, historia, «¿Voy bien?», notificaciones push.

**Fuera:**
- Consejos de inversión (decirle a alguien en qué invertir o cuándo comprar dólares).
- IA de pago.
- Tarjetas de crédito [PENDIENTE: hoy no las usan; ¿se quedan fuera?].

## Criterios de calidad (una pantalla está bien si…)
- Alguien nuevo sabe qué hacer en 5 segundos, sin leer el glosario.
- Cada estado vacío tiene su explicación y su botón.
- Ningún número aparece sin una frase que diga qué significa.
- Contraste 4.5:1, toques de 44 px, foco visible, el lector de pantalla lee bien ₡ y $.
- Funciona a 375 px, en modo noche y con las animaciones apagadas.
- Se revisa en el teléfono antes del merge.

## Decisiones
| Fecha | Decisión | Por qué | Provisional |
|---|---|---|---|
| 2026-11 | El ahorro es una transferencia, no un gasto | Sigue siendo mío | No |
| 2026-11-20 | Aportar a la casa cuenta como ingreso de la casa | Equipo con un mismo objetivo | No |
| 2026-11-23 | El espacio compartido se llama siempre «La casa» | Un solo nombre | No |
| 2026-11-23 | Sin IA de pago, ni en el simulador ni en facturas | Cálculo exacto, sin costo | No |
| 2026-11-26 | La app es para toda la vida, no solo para casarse | Responsabilidad financiera | No |
| 2026-11-26 | Por ahora para la pareja; los amigos, cada uno en su servidor | Privacidad y sin usar recursos ajenos | No |
| 2026-11-26 | Gabito actualiza los servidores de los amigos por Tailscale, salvo que ellos prefieran hacerlo | Ellos no tienen que saber de Docker | No |
| 2026-11-26 | Saldos en tiempo real entre las dos personas | Evitar duplicados al anotar a la vez | No |
| 2026-11-26 | Dinero en tres partes: Ahorrado / Disponible / Te sobra | Saber qué usar sin tocar el ahorro | No |
| 2026-11-26 | Ahorro = lugares de ahorro (CDP); la tasa del mes cuenta depósitos y retiros al instante | Definición humana del ahorro | No |
| 2026-11-26 | Fondo de emergencia: 3 meses por defecto, con el promedio de los meses cerrados con datos, en colones | Dato real, no inflado | No |
| 2026-11-26 | Diezmo apagado por defecto, monto visible y destello único; pendiente acumulado; incluye intereses del CDP | No olvidar darlo, sin molestar | No |
| 2026-11-26 | El CDP se define completo al renovar, con retiro o aporte | Cada renovación es distinta | No |
| 2026-11-26 | El interés del plazo que terminó sale de los datos de ese plazo; los nuevos valen para el siguiente | Que cuadre con el comprobante del banco | No |
| 2026-11-26 | El retiro del CDP va a la cuenta que la persona elija | Puede no ser la cuenta de los intereses | No |
| 2026-11-26 | Al renovar el CDP no queda en cero; para cerrarlo se archiva | Evitar cerrar un CDP por un toque equivocado | No |
| 2026-11-26 | Deudas: necesario contra promedio si hay fecha; estimado si no | Saber si se llega a tiempo | No |
| 2026-11-26 | Dinero personal decidido por los dos al cerrar el mes; sugerencia igual para ambos; montos ajustables y distintos | No es un derecho fijo | No |
| 2026-11-26 | Agregar tiquetes electrónicos al buzón | Quien no está inscrito en Hacienda recibe tiquetes | No |
| 2026-11-26 | El planeador reemplaza al simulador; empieza por «¿cuándo llego?» y «¿voy como planeé?» | El simulador actual no sirve | No |
| 2026-11-26 | Push: la lista de tipos, diezmo quincenal, silencio de 9 p. m. a 7 a. m. | Avisar lo útil, sin ruido | No |
| 2026-11-27 | Tiempo real: el servidor avisa al instante y la pantalla se actualiza sola, sin mensaje; solo mientras la app está a la vista | Ver lo de la otra persona sin ruido ni gasto de batería | No |
| 2026-11-27 | Push: «Metas» se queda como tipo propio (25, 50, 75 y 100 %) | Son buenas noticias y llegan pocas veces | No |
| 2026-11-27 | Push del CDP: el día antes y el día que vence, sin insistir después | Prepararse y no olvidarlo, sin ruido | No |
| 2026-11-27 | Push en horas de silencio: se guarda y sale a las 7 a. m. (sin repetir un tipo que ya salió ese día) | No perder avisos | No |
| 2026-11-27 | Push del diezmo: días 1 y 16 a las 9 a. m. | El día después de cada quincena | No |
| 2026-11-27 | Push de facturas: resumen a las 6 p. m.; presupuesto una vez al día a las 7 p. m.; recordatorio de cierre solo el día 1 | Uno al día por tipo, antes del silencio | Sí |
| 2026-11-27 | Tiquetes: el dueño sale de la cédula o, si no la trae, de la variante del correo de la casa (casa+usuario@) | Los tiquetes casi nunca traen cédula | No |
| 2026-11-27 | Tiquetes sin la respuesta de Hacienda entran marcados «sin confirmar»; las facturas, no | Que entren más tiquetes; la persona revisa antes de anotar | No |
| 2026-11-27 | Planeador: «lo que se puede apartar» parte del promedio de lo que sobró en los últimos 3 meses completos | Lo que pueden apartar si deciden hacerlo | No |
| 2026-11-27 | Planeador: reparto primero por fechas y luego en cascada por prioridad | Respeta fechas y prioridades | No |
| 2026-11-27 | Planeador: apartar es opcional; plan opcional, sin avisos ni juicios; recomendación concreta («Recomiendo apartar ₡X para llegar a…») | En la vida real apartar para metas no es obligatorio | No |
| 2026-11-27 | Diseño: moderna, serena y ordenada; lo esencial arriba y el detalle al tocar; animación moderada con transiciones entre pantallas | Responsabilidad con calma, no ansiedad | No |
| 2026-11-27 | Paleta «Cacao y arena dorada» (60-30-10, acento al 70 %), sin colores vivos | Colores que transmiten paz con un punto de luz | No |
| 2026-11-27 | Tema elegible en Perfil (Automático, Claro, Oscuro), guardado por persona | Cada quien lo usa a su gusto, en todos sus dispositivos | No |
| 2026-11-27 | «Cerca del límite» en naranja tostado | Recomendada, sin respuesta explícita | Sí |
| 2026-11-28 | Letras: IBM Plex Serif (títulos y montos) + IBM Plex Sans (todo lo demás), empaquetadas en la app | Hechas para datos, serenas, una sola familia | No |
| 2026-11-28 | Al anotar, la app confirma con un aviso abajo («Anotado: ₡12.500 en Súper.», 4 s, con «Ver»), en el lugar de «Deshacer» y sin taparlo | Se nota sin estorbar; elegida entre aviso abajo y botón que confirma | No |
| 2026-11-28 | Mensajes: el error de un dato va bajo su campo con ícono y texto, y el foco salta ahí; sin internet no se manda a la pantalla de entrar, sino a «No hay conexión» con «Reintentar»; si una pantalla falla, «Algo salió mal» en vez de pantalla en blanco | Que una persona poco técnica sepa qué pasó y qué hacer; nunca se pierde lo escrito | No |
| 2026-11-28 | Los errores de pantalla solo se escriben en la consola del navegador (no se envían al servidor) | Sin datos que salgan del teléfono; se puede revisar después | Sí |
| 2026-11-28 | Ícono «Los dos y la casa»: dos arcos que se cruzan, lo compartido en dorado, sobre cacao | Cuenta la idea propia de la app (cada quien con su espacio y en medio La casa) y usa la paleta actual | No |
| 2026-11-28 | Pantalla de entrada «Serena»: los dos arcos del ícono sobre el lino (en lugar del techito), que se trazan una vez al abrir; la misma marca en «Cargando» y al crear la passkey | El cambio más tranquilo; elegida entre tres opciones (serena, el ícono con su fondo cacao, portada de cacao) | No |
| 2026-11-29 | La frase de la entrada (y la descripción de la app) es «Tu dinero, con calma.» en lugar de «Las cuentas de la casa.» | Dice cómo se siente usar la app y sirve igual para una persona sola o en pareja; elegida entre tres | No |
| 2026-11-30 | Primer día: entrar, cuentas y pagos fijos; lo demás «cuando lo necesites» | Lo mínimo para empezar sin abrumar | No |
| 2026-11-30 | Ritmo: anotar cuando pase algo (no diario), revisar cada semana, cerrar cada mes | Hay días sin movimientos | No |
| 2026-11-30 | Guía interactiva: asistente de preguntas el primer día + globos cortos; se vuelve a ver en Más → Guía | Lo más fácil para alguien nuevo | No |
| 2026-11-30 | Salario de fin de mes: casilla «Es para el mes siguiente» (opción B) en lugar de fecharlo el día 1 | El salario del último día hábil es para vivir el mes siguiente; el saldo sigue la fecha real | No |
| 2026-11-30 | La casilla también sale en los gastos de los últimos 7 días del mes | Para que el diezmo y el alquiler pagados con ese salario calcen con el presupuesto del mes siguiente | Sí |
| 2026-11-30 | Al anotar un gasto en «Pago de deudas», la app pregunta «¿A cuál deuda?» y el abono rebaja lo que falta; sin deudas, pide anotarla primero | Antes ese gasto no rebajaba ninguna deuda y confundía | No |
| 2026-12-01 | Al anotar un gasto en una categoría con un pago fijo pendiente, la app pregunta «Es tu pago fijo…» (ya marcado si hay uno solo o si coincide el monto); al editar un gasto se puede ligar o soltar | Un gasto anotado desde «Anotar» no salía de «Por pagar» y se contaba dos veces | No |
| 2026-12-01 | Los montos se muestran exactos en toda la app: con céntimos solo si los hay (₡1.234,50), y sin «,00» si no (₡1.234); los dólares siempre con dos decimales | El saldo debe cuadrar al céntimo con el banco; antes la pantalla redondeaba los colones | No |
| 2026-12-01 | Inicio: primero «Hoy tienes», luego el resumen del mes y las categorías (gastado contra presupuesto), luego «Por pagar» y deudas; «¿Voy bien?» al final | Lo que más se consulta a diario es cuánto se ha gastado del presupuesto | No |
| 2026-12-01 | Los pagos fijos son el piso del presupuesto de su categoría: cuenta lo escrito o lo que suman los pagos fijos activos, lo que sea mayor (no se duplican); Plan lo avisa en cada categoría y las alertas del 80/100 % lo usan | Los pagos fijos son gastos que se hacen siempre y ya son parte del presupuesto | No |
| 2026-12-01 | Toda meta tiene al menos una cuenta, y solo cuentas de ahorro | «Cada dinero tiene que estar relacionado con una cuenta»; una cuenta de gastos ligada contaba cada gasto como avance y todo su saldo como ahorrado | No |
| 2026-12-01 | Fondo (o meta) dentro de la cuenta de gastos: un sobre de ahorro dentro de esa cuenta, creado al crear la meta con lo ya apartado (opción A, elegida entre sobre y monto fijo a mano) | Los gastos no tocan el fondo y el total del banco sigue cuadrando; usa los sobres que ya existían | No |
| 2026-12-01 | El nombre de la meta es una sugerencia en gris («Mi meta», «Fondo de emergencia») que cambia con la pestaña; si el fondo queda sin nombre, se llama «Fondo de emergencia» | Cambiar de pestaña dejaba escrito el nombre del otro tipo | No |
| 2026-12-01 | El código de inscripción o de recuperación se formatea solo al escribirlo: mayúsculas y un guion cada 4 caracteres; lo que no puede ir en un código se ignora | La persona no tiene que preocuparse por mayúsculas ni guiones | No |
| 2026-12-01 | Prueba con la mamá de Gabito, Jhoel y Sebas: cada casa con su propia app, base de datos y dirección (`casa-<nombre>`), todas en el servidor de Gabito y compartidas por Tailscale; Gabito actualiza todas a la vez, primero la suya | Instalar en ~20 min en vez de ~3 h por casa, sin que creen cuentas de Oracle ni Google; los datos de cada casa no se tocan entre sí. Reemplaza, para la prueba, «cada uno en su servidor» | Sí |
| 2026-12-01 | Los respaldos de esas casas se cifran con la llave de Gabito (y con la de la casa si la quiere) y van a su Drive | Una persona poco técnica puede perder su llave; Gabito ya administra el servidor | Sí |
| 2026-12-01 | «Ya lo pagué» revisa primero si ya hay un gasto anotado de la misma categoría y moneda en ese mes, sin ligar, y pregunta «¿Es este gasto…?» antes de anotar uno nuevo | Evitar duplicados cuando el pago ya se anotó desde «Anotar» | No |
| 2026-12-01 | Cada instalación tiene su propio nombre de app (p. ej. «Casa de Mami»), que pone Gabito al crear la casa y puede cambiar con un comando; se ve en la pantalla de inicio, la pestaña, la portada, el encabezado de carga, la passkey y la notificación de prueba. Sin nombre, «Casa A&G». El ícono es el mismo para todas | Que cada casa del piloto sienta la app suya y que Gabito distinga en su teléfono la de prueba de la real. Las casas no lo cambian solas desde Perfil: se puede agregar después si hace falta | Sí |
| 2026-12-03 | Los códigos de inscripción de las casas de prueba se pueden mandar por WhatsApp (mejor como foto de «ver una vez»), no solo en persona; `casa-nueva.sh` crea a las personas y muestra sus códigos en el mismo paso | Gabito no siempre puede estar con ellos. Un código robado no alcanza: la app solo abre desde el Tailscale de alguien con la máquina compartida, el código sirve una vez y vence en 24 h | Sí |
| 2026-12-04 | «Apartados»: sobres ligados a una fecha y una categoría para juntar el dinero de un gasto futuro; no son metas ni ahorro | Pagar el presupuesto de un mes con dinero de meses anteriores sin inflar la tasa de ahorro | No |
| 2026-12-04 | Lo apartado se **suma** a lo escrito en el presupuesto de la categoría en el mes de la fecha (no «el mayor»), con desglose | El apartado es dinero extra para ese gasto | No |
| 2026-12-04 | Antes de la fecha, lo apartado se resta de «Te sobra» y no se reparte al cerrar el mes; desde el mes de la fecha ya no se resta aparte | No gastarlo antes ni contarlo dos veces | No |
| 2026-12-04 | Monto a juntar opcional; fecha estricta (por defecto) o flexible; los estrictos tienen prioridad en la recomendación | En la vida real un sobre puede no tener meta; unos gastos no se pueden mover | No |
| 2026-12-04 | Recomendación: lo que falta entre los meses que quedan, solo si «Te sobra» alcanza; si no, mensaje calmado y campo vacío | La decisión es de la persona | No |
| 2026-12-04 | Repetir cada X semanas, cada X meses o un día fijo en los meses elegidos; solo existe la siguiente repetición | Gastos que se repiten sin llenar la lista | No |
| 2026-12-04 | Al llegar la fecha la persona registra «Saqué dinero de este sobre» (monto y cuenta); lo que sobre se decide al cerrar el mes | En el banco el dinero se saca a mano | No |
| 2026-12-04 | Apartados en dólares se manejan en dólares; al sumarse al presupuesto se convierten con el BCCR del día 1 del mes | La conversión es real; el presupuesto no cambia cada día | Sí |
| 2026-12-04 | En el resumen: «Apartado para {mes}» resta en el mes en que se aparta y «Viene de {mes}» suma en el mes de la fecha; no es ingreso | Que el mes del gasto no parezca gastado de más | No |
| 2026-12-04 | Apartados se ven desde una línea en Plan («Ver mis apartados · N tocan este mes»), no en una pestaña nueva | La barra ya tiene 5 pestañas y se usa al planear, no a diario; se revisa si se vuelve de uso diario | Sí |
| 2026-12-22 | Un gasto anotado con fecha futura de este mes sigue restándose de «Te sobra» hasta su día | Anotar el alquiler antes de pagarlo hacía parecer que sobraba más | No |
| 2026-12-22 | «Viene de {mes}» solo suma lo apartado en meses anteriores; lo usado de un apartado no se vuelve a pedir y lo que se deja para la próxima vez se resta una sola vez | Se contaba dos veces el mismo dinero | No |
| 2026-12-22 | No se mueve dinero con una fecha que cuenta en una cuenta y en la otra no; no se archiva una cuenta con saldo | Ese dinero desaparecía de los totales sin aviso | No |
| 2026-12-22 | Un gasto o ingreso anterior a la fecha inicial de su cuenta sí se puede anotar, con un aviso de que no cambia el saldo | Sirve para tener la historia de meses anteriores; el saldo inicial ya lo incluye | Sí |
| 2026-12-22 | Los dos lados de un aporte a la casa se corrigen y se borran juntos; solo lo hace quien aportó | Borrar un lado duplicaba el dinero; el otro lado es privado de quien aportó | Sí |
| 2026-12-22 | Lo que entra directo a un ahorro de la casa cuenta como ahorrado en el resumen y en el cierre | El cierre lo repartía como si sobrara; la tasa de ahorro ya lo contaba así | No |
| 2026-12-24 | Una deuda no sale atrasada por la cuota de este mes antes de su día | Quien paga a tiempo veía «Ojo» cada inicio de mes | No |
| 2026-12-24 | Sin meses cerrados con gastos, el fondo de emergencia se calcula con el presupuesto y, si no hay, con los pagos fijos | Tras la guía del primer día la meta salía en ₡0 | No |
| 2026-12-24 | Un fondo de emergencia completo se sigue mostrando; si baja, se dice cuánto falta, sin cambiar su estado solo | «¿Voy bien?» decía que no había fondo | Sí |
| 2026-12-24 | No se quita «Es de ahorro» a la cuenta de una meta sin archivar | Toda meta vive en una cuenta de ahorro; su dinero pasaba a verse disponible | No |
| 2026-12-24 | El diezmo dado de más en una moneda cubre lo pendiente de la otra, al BCCR del día en que se dio | Lo debido en dólares y dado en colones quedaba pendiente para siempre | Sí |
| 2026-12-24 | «Hoy» es siempre el día de Costa Rica, en la app y en la base de datos | El servidor está en UTC: desde las 6 p. m. los saldos ya usaban la fecha de mañana | No |
| 2026-12-24 | Cambiar de moneda: la persona escribe cuánto salió y cuánto entró; no es gasto ni ingreso | Cuadra exacto con el banco; con el tipo de cambio del BCCR no coincidiría. Difícil de cambiar: queda guardado en cada cambio | No |
| 2026-12-24 | Un pago fijo sin pagar pasa al mes siguiente como atrasado y se resta de «Te sobra»; si no se va a pagar, la persona lo quita | Que no se olvide | No |
| 2026-12-24 | Los atrasos se cuentan desde el mes en que llega esta versión; uno creado o reanudado después de su día empieza el mes siguiente | Los pagos viejos que no se ligaron saldrían como atrasos falsos | Sí |
| 2026-12-24 | Lo atrasado se suma a lo pendiente de su categoría y se compara con lo que queda de su presupuesto (cuenta lo mayor), también los pagos fijos sin día | Es la misma regla de los pagos fijos del mes: al pagarlo, «Te sobra» no cambia | Sí |
| 2026-12-24 | Si el banco dice otro saldo, la diferencia queda como «Ajuste», aparte de gastos e ingresos | Cuadrar sin alterar el resumen del mes. Difícil de cambiar: afecta el historial | No |
| 2026-12-24 | Una cuenta con sobres se cuadra contra el total (la cuenta más sus sobres) y la diferencia queda en la cuenta | El banco no conoce los sobres | Sí |
