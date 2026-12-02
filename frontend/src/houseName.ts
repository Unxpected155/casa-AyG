// El nombre de la app en esta instalación (cada casa del servidor tiene el suyo). Lo escribe el
// servidor en index.html (HouseNamePages.java); en desarrollo queda «Casa A&G».
export const HOUSE_NAME =
  document.querySelector<HTMLMetaElement>('meta[name="application-name"]')?.content.trim() || "Casa A&G";
