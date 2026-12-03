// El nombre de la app en esta instalación (cada casa del servidor tiene el suyo). Lo escribe el
// servidor en index.html (HouseNamePages.java); en desarrollo queda «Casa A&G».
export const HOUSE_NAME =
  document.querySelector<HTMLMetaElement>('meta[name="application-name"]')?.content.trim() || "Casa A&G";

// Para el encabezado: la primera palabra normal y el resto resaltado («Casa *SyJ*»).
const space = HOUSE_NAME.indexOf(" ");
export const HOUSE_NAME_LEAD = space < 0 ? HOUSE_NAME : HOUSE_NAME.slice(0, space);
export const HOUSE_NAME_REST = space < 0 ? "" : HOUSE_NAME.slice(space + 1);
