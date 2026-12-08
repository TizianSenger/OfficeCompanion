/**
 * Demo-Modus (start.bat -Demo): Eine simulierte Besucherin ersetzt Kamera und Mikrofon. Das Backend
 * spielt das Drehbuch; hier wird nur angezeigt und die Stimme der Besucherin abgespielt.
 * Der Hauptprozess setzt dafür ?demo=1 in die Adresse.
 */
export const DEMO = new URLSearchParams(window.location.search).has('demo')

/**
 * Spielt die Stimme der Besucherin ab – mit {@code rate} schneller und dadurch höher als der Assistent,
 * damit man die beiden unterscheiden kann (beide nutzen dieselbe Stimme der Sprachausgabe).
 */
export function playVisitor(base64Wav: string, rate: number, onEnd: () => void): () => void {
  const bytes = Uint8Array.from(atob(base64Wav), (c) => c.charCodeAt(0))
  const url = URL.createObjectURL(new Blob([bytes], { type: 'audio/wav' }))
  const audio = new Audio(url)
  audio.preservesPitch = false
  audio.playbackRate = rate
  let done = false
  const finish = () => {
    if (done) return
    done = true
    URL.revokeObjectURL(url)
    onEnd()
  }
  audio.onended = finish
  audio.onerror = finish
  void audio.play().catch(finish)
  return () => {
    audio.pause()
    finish()
  }
}
