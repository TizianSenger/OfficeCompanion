import type { DataCard } from '../../ws/protocol'
import { BarChart, DonutChart, formatNumber, LineChart, type Series } from './Charts'

/** Daten als Diagramm, Tabelle oder beides (erste Spalte = Beschriftungen). */
export function DataView({ card }: { card: DataCard }) {
  const labels = card.rows.map((r) => String(r[0] ?? ''))
  const series: Series[] = card.series
    .map((name) => {
      const col = card.columns.indexOf(name)
      return { name, values: card.rows.map((r) => (typeof r[col] === 'number' ? (r[col] as number) : null)) }
    })
    .filter((s) => s.values.some((v) => v !== null))
  const showChart = card.display !== 'table' && series.length > 0
  const showTable = card.display !== 'chart' || series.length === 0

  return (
    <div className={`data-view ${showChart && showTable ? 'both' : ''}`}>
      {card.image && <img className="stage-image" src={card.image} alt={card.title} />}
      {showChart &&
        (card.chart === 'pie' ? (
          <DonutChart labels={labels} values={series[0].values.map((v) => v ?? 0)} unit={card.unit} />
        ) : card.chart === 'line' ? (
          <LineChart labels={labels} series={series} unit={card.unit} />
        ) : (
          <BarChart labels={labels} series={series} unit={card.unit} />
        ))}
      {showTable && (
        <div className="stage-table-wrap">
          <table className="stage-table">
            <thead>
              <tr>
                {card.columns.map((c) => (
                  <th key={c}>{c}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {card.rows.map((r, i) => (
                <tr key={i}>
                  {card.columns.map((_, j) => (
                    <td key={j} className={typeof r[j] === 'number' ? 'num' : ''}>
                      {typeof r[j] === 'number' ? formatNumber(r[j] as number) : r[j]}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}
