import { useEffect, useRef, useState } from 'react'
import { AiCore } from './components/AiCore'

const PHASE_TITLE: Record<BootStatus['phase'], string> = {
  setup: 'Setup',
  backend: 'Starting system',
  ready: 'Ready',
  error: 'Start failed'
}

/** Startstatus aus dem Electron-Hauptprozess (im Browser: sofort bereit). */
export function useBootStatus(): BootStatus {
  const [status, setStatus] = useState<BootStatus>({ phase: 'backend', message: 'Starting …', log: [] })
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

  // Fortschritt grob schätzen: wächst mit jeder Meldung, nähert sich 1
  const progress = status.phase === 'error' ? 0.3 : 1 - Math.exp(-(status.log.length + 3) / 25)

  return (
    <div className="boot">
      <div className="boot-core">
        <AiCore mode={status.phase === 'error' ? 'OFFLINE' : 'BOOT'} gaze={null} progress={progress} />
      </div>
      <div className="boot-text">
        <h1 className="glitch" data-text="OFFICE//COMPANION">
          OFFICE<span>//</span>COMPANION
        </h1>
        <h2 className={status.phase === 'error' ? 'error' : ''}>{PHASE_TITLE[status.phase]}</h2>
        <p className="boot-message">{status.message}</p>
        {status.log.length > 0 && (
          <pre className="boot-log">
            {status.log.slice(-40).join('\n')}
            <div ref={logEnd} />
          </pre>
        )}
        {status.phase === 'error' && (
          <div className="boot-actions">
            <button className="neon-button" onClick={() => void window.officeCompanion?.boot.retry()}>
              Try again
            </button>
            <button className="neon-button danger" onClick={() => void window.officeCompanion?.app.quit()}>
              Shut down
            </button>
          </div>
        )}
      </div>
    </div>
  )
}
