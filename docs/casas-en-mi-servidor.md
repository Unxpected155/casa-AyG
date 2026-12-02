# Casas de prueba en mi servidor

Guía para darle Casa A&G a familia y amigos **en tu mismo servidor**, sin que creen cuentas de
Oracle ni de Google. Cada casa tiene **su propia app, su propia base de datos y su propia
dirección** (`https://casa-<nombre>.<tu-red>.ts.net`). Lo que haga una casa, incluso borrar todo,
no toca a las demás.

- **Tú** = Gabito, quien administra el servidor.
- **La casa** = la persona o pareja que va a usar la app (por ejemplo `mami`, `jhoel`, `sebas`).

**Tiempo:** la preparación de una sola vez (sección 1) toma unos 30 minutos. Después, cada casa
nueva toma unos **20 minutos**, con la persona al lado para su teléfono.

Si alguien prefiere su propio servidor, sigue [instalar-para-amigos.md](instalar-para-amigos.md).

```
Teléfono de mami ──(Tailscale, máquina compartida)──▶ casa-mami ──▶ app de mami ──▶ BD de mami
Teléfono de Sebas ─(Tailscale, máquina compartida)──▶ casa-sebas ─▶ app de Sebas ─▶ BD de Sebas
Tu teléfono ───────(tu red de Tailscale)────────────▶ casa-ayg ───▶ tu app ───────▶ tu BD
                                     todo dentro de tu servidor de Oracle
```

---

## 0. Lo que tienen que saber ellos (díganlo en persona)

- **Sus datos viven en el servidor de Gabito.** Nadie más los ve, pero Gabito, como administrador,
  técnicamente podría. Si eso no les parece, la otra opción es su propio servidor.
- **Los respaldos se cifran con la llave de Gabito** y se guardan en su Drive. Si quieren, también
  con una llave de ellos (sección 5).
- **Es una prueba.** Si un día la dejan de usar, Gabito borra su casa y sus datos.
- **El nombre corto de su casa es para siempre** (va en la dirección y la huella se ata a él).
  Elíjanlo bien: minúsculas, sin espacios ni tildes (`mami`).
- **El nombre de su app sí se puede cambiar** (el que ven en la pantalla de inicio, p. ej.
  «Casa de Mami»).

---

## 1. Una sola vez

### 1.1 Más memoria para el servidor (gratis)

Hoy el servidor tiene 1 núcleo y 6 GB. Con tres casas más conviene subirlo a **2 núcleos y 12 GB**,
que sigue dentro de lo gratuito (Always Free permite hasta 4 núcleos y 24 GB en total).

> ⚠️ Tu cuenta de Oracle es **Free Tier** con un período **Promo** (los créditos de prueba de 30
> días desde el 17 de noviembre). Cuando la promo termina, Oracle **detiene y borra lo que no sea
> Always Free**. Por eso, al cambiar la máquina, confirma que diga **Always Free-eligible**.

1. Primero un respaldo, por si acaso:
   ```bash
   sudo systemctl start casa-ayg-backup.service && sudo journalctl -u casa-ayg-backup.service -n 5
   ```
2. En Oracle: menú ☰ → **Compute** → **Instances** → `casa-ayg` → **Edit** → **Edit shape**.
3. Deja `VM.Standard.A1.Flex` y pon **2** OCPU y **12** GB. Debe decir **Always Free-eligible**.
4. **Save changes.** La máquina se reinicia sola (unos minutos) y la app vuelve a arrancar sola.
5. Revisa desde tu teléfono que tu app abre.

### 1.2 Reglas de Tailscale

Las casas de prueba llevan la etiqueta `tag:casa`. Las reglas hacen tres cosas:
- dejan que tú pongas esa etiqueta;
- dejan que las personas con quien compartes una casa entren **solo a la app** (puerto 443);
- impiden que las máquinas de las casas lleguen a tus otros dispositivos.

En <https://login.tailscale.com/admin/acls/file> ya tienes reglas (por ejemplo `"hosts"`).
**No las borres.** Agrega, dentro de las llaves principales `{ }`:

```jsonc
  // Quién puede ponerle la etiqueta tag:casa a una máquina: los Admin y el Owner.
  "tagOwners": {
    "tag:casa": ["autogroup:admin"]
  },
```

Si ya existe `"tagOwners"`, agrega solo la línea de `tag:casa` dentro.

Y en `"grants"` (si no existe, créala igual que abajo):

```jsonc
  "grants": [
    // Quien acepta que le compartas una casa entra solo a la app, por HTTPS.
    { "src": ["autogroup:shared"], "dst": ["tag:casa"], "ip": ["443"] }
  ],
```

Revisa que **ninguna regla tuya tenga `"src": ["*"]`**. El `*` incluye a las máquinas con
etiqueta: con esa regla, la máquina de una casa podría llegar a tus dispositivos. Si la regla por defecto dice
`{"action": "accept", "src": ["*"], "dst": ["*:*"]}`, cámbiala por
`{"action": "accept", "src": ["autogroup:member"], "dst": ["*:*"]}`. Tus dispositivos siguen
viéndose entre sí, y las casas no entran a ellos.

Toca **Save**. Si marca un error, casi siempre es una coma de más o de menos.

---

## 2. Cada casa nueva

### 2.1 Una llave para unir la máquina (en tu PC)

En <https://login.tailscale.com/admin/settings/keys> → **Generate auth key**:

| Opción | Valor |
|---|---|
| Description | `casa-mami` (el nombre de la casa) |
| Reusable | **No** |
| Expiration | **1 día** |
| Ephemeral | **No** (si no, la máquina desaparece al reiniciar) |
| Pre-approved | Sí, si te lo ofrece |
| Tags | **Sí**, `tag:casa` |

Copia la llave (`tskey-auth-…`). **No la mandes por chat** ni la guardes: se usa una vez.

### 2.2 Crear la casa (en el servidor)

```powershell
ssh ubuntu@casa-ayg
```

```bash
sudo bash /opt/casa-ayg/deploy/casa-nueva.sh mami
```

Te pregunta **cómo se llama la app** de esa casa (lo que verán en la pantalla de inicio, p. ej.
`Casa de Mami`; hasta 24 letras) y después la llave, que pegas y no se ve en pantalla. En unos
minutos termina con
`✓ Casa «mami» lista en https://casa-mami.<tu-red>.ts.net`. La versión de la app es la misma que la tuya.

### 2.3 Crear a cada persona

```bash
sudo bash /opt/casa-ayg/deploy/casa.sh mami usuario mami "Mami"
```

Devuelve un **código de inscripción** de un solo uso que vence en **24 horas**. Dáselo en persona.

Para una pareja, crea a los dos (`... sebas usuario sebas "Sebas"` y `... sebas usuario <pareja> "<Nombre>"`).
Después, uno de los dos entra a **Más → La casa** y le propone al otro unir sus finanzas.

### 2.4 Compartir su máquina

En <https://login.tailscale.com/admin/machines> → `casa-mami` → los tres puntos → **Share…** →
escribe el correo de la persona → **Share**. A cada persona de la casa, su propia invitación.

Compartir no la vuelve miembro de tu red: solo ve **esa** máquina.

### 2.5 En el teléfono de cada persona (con ella al lado)

1. Instalar **Tailscale** (App Store o Play Store) y entrar con su cuenta de Google (cualquiera).
2. Abrir el correo de invitación y **aceptarla**. En la app de Tailscale aparece `casa-mami`.
3. Con Tailscale encendido, abrir `https://casa-mami.<tu-red>.ts.net` → **Tengo un código** →
   escribir el usuario y el código.
4. Registrar la passkey (huella o cara) y **Entrar**.
5. **Agregar a la pantalla de inicio:**
   - iPhone (Safari): botón Compartir → **Agregar a inicio**.
   - Android (Chrome): menú ⋮ → **Instalar app**.
6. En **Más → Perfil y seguridad**:
   - generar los **códigos de recuperación** y guardarlos (una foto en un lugar seguro sirve para la prueba);
   - activar las **notificaciones**.

> **Tailscale tiene que estar encendido** para abrir la app. Si un día «no abre», es lo primero
> que hay que revisar.

---

## 3. Actualizar todas las casas

El mismo comando de siempre, desde la PC o el teléfono:

```bash
sudo bash /opt/casa-ayg/deploy/casa-desplegar.sh
```

1. Verifica la imagen.
2. Respalda **todas** las casas.
3. Actualiza **primero la tuya**. Si la tuya no queda bien, se detiene y no toca las demás.
4. Después actualiza las casas de prueba, una por una, y revisa que cada una quede sana.

> La primera vez después de instalar estos scripts, el comando todavía corre la versión vieja y
> solo actualiza la tuya. Desde la segunda vez ya incluye todas las casas.

---

## 4. Atender una casa

```bash
sudo bash /opt/casa-ayg/deploy/casa.sh lista                # qué casas hay
sudo bash /opt/casa-ayg/deploy/casa.sh mami estado          # contenedores, versión y dirección
sudo bash /opt/casa-ayg/deploy/casa.sh mami registros       # si algo falla
sudo bash /opt/casa-ayg/deploy/casa.sh mami respaldo        # un respaldo ahora
sudo bash /opt/casa-ayg/deploy/casa.sh mami nombre "Casa de Mami"   # cambiar el nombre de la app
```

Al cambiar el nombre, la app se reinicia un momento. En los teléfonos, el ícono de la pantalla de
inicio conserva el nombre viejo hasta que lo quiten y lo vuelvan a agregar (en iPhone también se
puede renombrar a mano). Tu propia casa se cambia igual, con `principal` en vez de `mami`; sin
nombre se llama «Casa A&G».

Si alguien pierde el teléfono y sus códigos de recuperación, o no usó su código a tiempo, se le
da uno nuevo (el anterior deja de servir):

```bash
sudo bash /opt/casa-ayg/deploy/casa.sh mami codigo mami
```

---

## 5. Respaldos

Todos los días, a la misma hora que los tuyos, se respalda cada casa:
- en el servidor: `/var/backups/casa-ayg-casas/<casa>/` (14 días);
- en tu Drive: `casa-ayg-respaldos-casas/<casa>/` (90 días).

Se cifran con tu llave pública. Para restaurar se usa tu llave privada, igual que con la tuya
([deploy/README.md](../deploy/README.md)), agregando `--casa <casa>`:

```bash
sudo bash /opt/casa-ayg/deploy/restore.sh /var/backups/casa-ayg-casas/mami/<archivo> /tmp/llave.txt --casa mami
```

**Si la casa quiere su propia llave**, además de la tuya: créala con ellos (`age-keygen`, como en
la sección 8.1 de [instalar-para-amigos.md](instalar-para-amigos.md)) y agrega su línea pública:

```bash
echo "age1<la-llave-pública-de-ellos>" | sudo tee -a /etc/casa-ayg/casas/mami/backup-recipients.txt
```

---

## 6. Si dejan de usarla, o se van a su propio servidor

- **Se van a su propio servidor:**
  1. Se instala con [instalar-para-amigos.md](instalar-para-amigos.md).
  2. Se restaura en el servidor nuevo su último respaldo (escenario 2 de [deploy/README.md](../deploy/README.md)).
  3. La dirección cambia, así que cada persona vuelve a registrar su huella.
  4. Después se borra la casa de aquí.
- **Borrar la casa:**
  ```bash
  sudo bash /opt/casa-ayg/deploy/casa.sh mami borrar
  ```
  Hace un último respaldo, pide escribir el nombre de la casa y borra su app y sus datos del
  servidor. Después borra la máquina `casa-mami` en el panel de Tailscale.

---

## 7. Problemas comunes

| Pasa esto | Causa probable | Qué hacer |
|---|---|---|
| La app no abre en su teléfono | Tailscale apagado, o no aceptó la invitación | Encender Tailscale; revisar que `casa-<nombre>` aparezca en su app |
| `casa-nueva.sh` dice que Tailscale le puso `casa-mami-1` | Ya había una máquina `casa-mami` | Borrar las dos en Machines, `casa.sh mami borrar` y crearla de nuevo |
| `casa-nueva.sh` no arranca | Llave vencida o sin `tag:casa`, o falta `tagOwners` | Llave nueva (2.1) y reglas (1.2); `casa.sh mami borrar` y repetir |
| `casa-desplegar.sh` dice que una casa no quedó bien | Algo falló al arrancar | `casa.sh <casa> registros`; volver con el comando que imprime `deploy.sh` |
