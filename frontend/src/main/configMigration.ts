import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const ENGLISH_VOICE = 'en_US-lessac-high'

type Json = Record<string, unknown>
const obj = (v: unknown): Json | null => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Json) : null)

/**
 * Die App läuft nur noch auf Englisch. Ältere config.json-Dateien (aus der deutschen Version) enthalten
 * noch deutsche Stimme, Sprache "de", deutschen Systemprompt und deutsche Begrüßung – und die haben
 * Vorrang vor den neuen Standardwerten. Hier werden sie vor der Einrichtung (die die Stimme lädt) und vor
 * dem Backend auf Englisch umgestellt. Läuft bei jedem Start, ändert nur, was nicht passt.
 *
 * @returns Liste der Änderungen (für das Startprotokoll)
 */
export function migrateConfigToEnglish(home: string): string[] {
  const file = join(home, 'config.json')
  if (!existsSync(file)) return []
  let root: Json
  try {
    root = JSON.parse(readFileSync(file, 'utf8').replace(/^﻿/, ''))
  } catch {
    return []
  }
  const oc = obj(root.officecompanion)
  if (!oc) return []
  const changes: string[] = []

  const stt = obj(oc.stt)
  if (stt && typeof stt.language === 'string' && !['en', 'auto'].includes(stt.language)) {
    changes.push(`speech recognition language ${stt.language} → en`)
    stt.language = 'en'
  }
  const piper = obj(obj(oc.tts)?.piper)
  if (piper && typeof piper.voice === 'string' && !piper.voice.startsWith('en_')) {
    changes.push(`Piper voice ${piper.voice} → ${ENGLISH_VOICE}`)
    piper.voice = ENGLISH_VOICE
  }
  const assistant = obj(oc.assistant)
  const prompt = assistant?.['system-prompt']
  if (assistant && typeof prompt === 'string' && /\b(Du bist|Antworte|Deutsch)\b/.test(prompt)) {
    changes.push('German system prompt → English default')
    delete assistant['system-prompt']
  }
  const face = obj(oc.face)
  const greeting = face?.['guest-greeting']
  if (face && typeof greeting === 'string' && /\b(Hallo|Schön|dass du|Wie kann ich dir)\b/.test(greeting)) {
    changes.push('German guest greeting → English default')
    delete face['guest-greeting']
  }
  // Alter Standardwert: zu groß, Personen weiter hinten wurden nicht erkannt.
  if (face && face['min-face-size'] === 60) {
    changes.push('minimum face size 60 → new default')
    delete face['min-face-size']
  }

  if (changes.length) writeFileSync(file, JSON.stringify(root, null, 2), 'utf8')
  return changes
}
