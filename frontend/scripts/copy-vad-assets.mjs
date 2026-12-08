// Kopiert die Dateien für die Sprachaktivitätserkennung (Silero VAD + ONNX Runtime WASM) nach
// src/renderer/public/vad/. Sie werden lokal ausgeliefert – die Bibliothek würde sie sonst von
// einem CDN laden (Datenschutz: keine Verbindungen nach außen).
import { copyFileSync, existsSync, mkdirSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = join(dirname(fileURLToPath(import.meta.url)), '..')
const target = join(root, 'src', 'renderer', 'public', 'vad')
const files = [
  ['node_modules/@ricky0123/vad-web/dist', 'vad.worklet.bundle.min.js'],
  ['node_modules/@ricky0123/vad-web/dist', 'silero_vad_v5.onnx'],
  ['node_modules/onnxruntime-web/dist', 'ort-wasm-simd-threaded.wasm'],
  ['node_modules/onnxruntime-web/dist', 'ort-wasm-simd-threaded.mjs']
]

mkdirSync(target, { recursive: true })
for (const [dir, name] of files) {
  const source = join(root, dir, name)
  if (!existsSync(source)) {
    console.error(`VAD-Datei fehlt: ${source} – npm install ausführen.`)
    process.exit(1)
  }
  copyFileSync(source, join(target, name))
}
console.log(`VAD-Dateien nach ${target} kopiert (${files.length}).`)
