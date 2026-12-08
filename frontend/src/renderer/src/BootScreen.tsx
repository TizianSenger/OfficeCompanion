import { useEffect, useRef, useState } from 'react'

const PHASE_TITLE: Record<BootStatus['phase'], string> = {
  setup: 'Einrichtung',
  backend: 'Starte Backend',
  ready: 'Bereit',
  error: 'Start fehlgeschlagen'
}

/** Liefert den Startstatus aus dem Electron-Hauptprozess (im Browser: sofort bereit). */
export function useBootStatus(): BootStatus {
  const [status, setStatus] = useState<BootStatus>({ phase: 'backend', message: 'Starte …', log: [] })
  useEffect(() => {
    const bridge = window.officeCompanion
    if (!bridge) {
      setStatus({ phase: 'ready', message: '', log: [] })
      return
    }
    void bridge.boot.get().then(setStatus)
    const off = bridge.boot.onStatus(setStatus)
    return () => {
      if (typeof off === 'function') off()
    }
  }, [])
  return status
}

export function BootScreen({ status }: { status: BootStatus }) {
  const logEnd = useRef<HTMLDivElement>(null)
  // Geschweifte Klammern sind wichtig: scrollIntoView() gibt in aktuellem Chromium ein Promise
  // zurück, das React sonst für eine Aufräumfunktion hält (und abstürzt).
  useEffect(() => {
    logEnd.current?.scrollIntoView()
  }, [status.log.length])

  return (
    <div className="boot">
      <div className="boot-card">
        <h1>OfficeCompanion</h1>
        <h2 className={status.phase === 'error' ? 'error' : ''}>{PHASE_TITLE[status.phase]}</h2>
        <p>{status.message}</p>
        {status.phase !== 'error' && <div className="spinner" />}
        {status.log.length > 0 && (
          <pre className="boot-log">
            {status.log.slice(-60).join('\n')}
            <div ref={logEnd} />
          </pre>
        )}
        {status.phase === 'error' && (
          <button onClick={() => void window.officeCompanion?.boot.retry()}>Erneut versuchen</button>
        )}
      </div>
    </div>
  )
}
