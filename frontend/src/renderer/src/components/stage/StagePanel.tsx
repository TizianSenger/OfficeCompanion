import { useEffect, useState } from 'react'
import type { StageEntry } from '../../useAssistant'
import { DataView } from './DataView'
import { WeatherView } from './WeatherView'

/**
 * Die Bühne neben der KI: zeigt die grafische Aufbereitung zum Gespräch (Wetter, Diagramme, Tabellen,
 * später Bilder). Neue Karten erscheinen automatisch vorne; ältere lassen sich durchblättern.
 */
export function StagePanel({ cards, onDismiss }: { cards: StageEntry[]; onDismiss: (id: string) => void }) {
  const [index, setIndex] = useState(cards.length - 1)
  const newest = cards[cards.length - 1]?.id
  // neue Karte → nach vorne springen
  useEffect(() => {
    setIndex(cards.length - 1)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [newest])
  const i = Math.min(Math.max(index, 0), cards.length - 1)
  const entry = cards[i]
  if (!entry) return null
  const { card } = entry
  const title = card.kind === 'weather' ? card.place : card.title
  const kicker = card.kind === 'weather' ? 'Weather' : card.chart === 'pie' && card.display !== 'table' ? 'Shares' : 'Overview'

  return (
    <section className="panel stage-panel" key={entry.id}>
      <header className="stage-head">
        <div>
          <span className="stage-kicker">{kicker}</span>
          <h2 className="stage-title">{title}</h2>
          {card.kind === 'data' && card.subtitle && <p className="stage-sub">{card.subtitle}</p>}
        </div>
        <div className="stage-tools">
          {cards.length > 1 && (
            <>
              <button className="chip-button" onClick={() => setIndex(i - 1)} disabled={i === 0} aria-label="Previous">
                ‹
              </button>
              <span className="stage-count mono">
                {i + 1}/{cards.length}
              </span>
              <button className="chip-button" onClick={() => setIndex(i + 1)} disabled={i === cards.length - 1} aria-label="Next">
                ›
              </button>
            </>
          )}
          <button className="chip-button" onClick={() => onDismiss(entry.id)} aria-label="Close">
            ✕
          </button>
        </div>
      </header>
      <div className="stage-body">{card.kind === 'weather' ? <WeatherView card={card} /> : <DataView card={card} />}</div>
    </section>
  )
}
