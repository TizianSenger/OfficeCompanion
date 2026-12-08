/**
 * Aktuelle Audiopegel (0..1) für die Visualisierung. Bewusst ein einfaches, veränderliches Objekt:
 * Die Animation liest es 60-mal pro Sekunde, ohne React neu rendern zu lassen.
 */
export const levels = {
  /** Mikrofon (nur während Sprache erkannt wird sinnvoll). */
  mic: 0,
  /** Sprachausgabe des Assistenten – wird von AudioPlayer bei Abfrage berechnet. */
  speaker: () => 0
}
