import { useEffect, useMemo, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  METRICS,
  TEAM_COLOR,
  colorMap,
  fetchWeeklyTrend,
  describeWeights,
  formatValue,
  formatWeek,
  lineSegments,
  niceMax,
  valueOf,
  type MetricKey,
  type WeekSeries,
  type WeeklyTrend,
} from './analytics'
import './TrendPanel.css'

interface TrendPanelProps {
  user: User
  baseUrl: string
}

const WIDTH = 720
const HEIGHT = 300
const MARGIN = { top: 16, right: 20, bottom: 34, left: 44 }
const PLOT_W = WIDTH - MARGIN.left - MARGIN.right
const PLOT_H = HEIGHT - MARGIN.top - MARGIN.bottom

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    const body = error.response?.data as { error?: string } | undefined
    if (typeof body?.error === 'string') return body.error
    if (error.response?.status === 403) return '沒有權限查看進度趨勢。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到進度趨勢 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '進度趨勢載入失敗。'
}

/** 每週進度折線圖：平均進度／完成率／卡關數，可切換週數與表格檢視。 */
export default function TrendPanel({ user, baseUrl }: TrendPanelProps) {
  const [trend, setTrend] = useState<WeeklyTrend | null>(null)
  const [weeks, setWeeks] = useState(8)
  const [metric, setMetric] = useState<MetricKey>('avgProgress')
  const [showTable, setShowTable] = useState(false)
  const [hover, setHover] = useState<number | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    let cancelled = false
    const load = async () => {
      setLoading(true)
      setError('')
      try {
        let data: WeeklyTrend
        try {
          data = await fetchWeeklyTrend(baseUrl, await getIdToken(user), weeks)
        } catch (caught) {
          if (!(caught instanceof AxiosError) || caught.response?.status !== 401) throw caught
          data = await fetchWeeklyTrend(baseUrl, await getIdToken(user, true), weeks)
        }
        if (!cancelled) setTrend(data)
      } catch (caught) {
        if (!cancelled) setError(describeError(caught))
      } finally {
        if (!cancelled) setLoading(false)
      }
    }
    void load()
    return () => {
      cancelled = true
    }
  }, [baseUrl, user, weeks])

  const colors = useMemo(() => colorMap(trend?.series.map((s) => s.author) ?? []), [trend])
  const lines: { key: string; label: string; color: string; dashed: boolean; series: WeekSeries }[] =
    useMemo(() => {
      if (!trend) return []
      const own = trend.series.map((series) => ({
        key: series.author,
        label: series.author,
        color: colors[series.author],
        dashed: false,
        series,
      }))
      return trend.team
        ? [{ key: '__team', label: trend.team.author, color: TEAM_COLOR, dashed: true, series: trend.team }, ...own]
        : own
    }, [trend, colors])

  const count = trend?.weekStarts.length ?? 0
  const maxValue = useMemo(() => {
    const fixed = METRICS[metric].fixedMax
    if (fixed !== null) return fixed
    const values = lines.flatMap((line) =>
      line.series.weeks.map((week) => valueOf(week, metric) ?? 0),
    )
    return niceMax(Math.max(0, ...values))
  }, [lines, metric])

  const x = (index: number) =>
    MARGIN.left + (count <= 1 ? PLOT_W / 2 : (index / (count - 1)) * PLOT_W)
  const y = (value: number) => MARGIN.top + PLOT_H - (value / maxValue) * PLOT_H
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((fraction) => Math.round(maxValue * fraction * 10) / 10)

  const handleMove = (event: React.PointerEvent<SVGSVGElement>) => {
    if (count === 0) return
    const box = event.currentTarget.getBoundingClientRect()
    const px = ((event.clientX - box.left) / box.width) * WIDTH
    const nearest = Math.round(((px - MARGIN.left) / PLOT_W) * (count - 1))
    setHover(Math.min(count - 1, Math.max(0, nearest)))
  }

  const hasData = lines.some((line) => line.series.weeks.some((week) => week.taskCount > 0))

  return (
    <section className="trend-panel" aria-label="每週進度趨勢">
      <div className="trend-toolbar">
        <h3>📈 進度趨勢</h3>
        <label>
          指標{' '}
          <select value={metric} onChange={(event) => setMetric(event.target.value as MetricKey)}>
            {(Object.keys(METRICS) as MetricKey[]).map((key) => (
              <option key={key} value={key}>{METRICS[key].label}</option>
            ))}
          </select>
        </label>
        <label>
          期間{' '}
          <select value={weeks} onChange={(event) => setWeeks(Number(event.target.value))}>
            {[4, 8, 12].map((value) => (
              <option key={value} value={value}>最近 {value} 週</option>
            ))}
          </select>
        </label>
        <button type="button" onClick={() => setShowTable((value) => !value)}>
          {showTable ? '看圖表' : '看表格'}
        </button>
      </div>
      {error && <p className="trend-error" role="alert">{error}</p>}
      {trend && !hasData && !loading && <p className="trend-empty">這段期間沒有日報資料。</p>}

      {trend && hasData && (
        <div style={{ opacity: loading ? 0.5 : 1 }}>
          <ul className="trend-legend">
            {lines.map((line) => (
              <li key={line.key}>
                <svg width="22" height="8" aria-hidden="true">
                  <line x1="0" y1="4" x2="22" y2="4" stroke={line.color} strokeWidth="2"
                    strokeDasharray={line.dashed ? '5 3' : undefined} />
                </svg>
                {line.label}
              </li>
            ))}
          </ul>

          {!showTable && (
            <div className="trend-chart">
              <svg
                viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
                role="img"
                aria-label={`每週${METRICS[metric].label}折線圖，最近 ${count} 週`}
                onPointerMove={handleMove}
                onPointerLeave={() => setHover(null)}
              >
                {ticks.map((tick) => (
                  <g key={tick}>
                    <line className="trend-grid" x1={MARGIN.left} x2={WIDTH - MARGIN.right}
                      y1={y(tick)} y2={y(tick)} />
                    <text className="trend-axis" x={MARGIN.left - 8} y={y(tick) + 4} textAnchor="end">
                      {tick}
                    </text>
                  </g>
                ))}
                {trend.weekStarts.map((week, index) => (
                  <text key={week} className="trend-axis" x={x(index)} y={HEIGHT - 10} textAnchor="middle">
                    {formatWeek(week)}
                  </text>
                ))}
                {lines.map((line) => {
                  const values = line.series.weeks.map((week) => valueOf(week, metric))
                  return (
                    <g key={line.key}>
                      {lineSegments(values, x, y).map((path, index) => (
                        <path key={index} d={path} fill="none" stroke={line.color} strokeWidth="2"
                          strokeLinecap="round" strokeLinejoin="round"
                          strokeDasharray={line.dashed ? '6 4' : undefined} />
                      ))}
                      {values.map((value, index) =>
                        value === null ? null : (
                          <circle key={index} cx={x(index)} cy={y(value)} r={hover === index ? 5 : 4}
                            fill={line.color} stroke="#fff" strokeWidth="2" />
                        ),
                      )}
                    </g>
                  )
                })}
                {hover !== null && (
                  <line className="trend-crosshair" x1={x(hover)} x2={x(hover)}
                    y1={MARGIN.top} y2={MARGIN.top + PLOT_H} />
                )}
              </svg>
              {hover !== null && (
                <div
                  className="trend-tooltip"
                  style={{
                    left: `${(x(hover) / WIDTH) * 100}%`,
                    transform: hover > count / 2 ? 'translateX(calc(-100% - 12px))' : 'translateX(12px)',
                  }}
                >
                  <div className="trend-tooltip-title">
                    {formatWeek(trend.weekStarts[hover])} 起的一週
                  </div>
                  {lines.map((line) => (
                    <div key={line.key} className="trend-tooltip-row">
                      <svg width="14" height="8" aria-hidden="true">
                        <line x1="0" y1="4" x2="14" y2="4" stroke={line.color} strokeWidth="2"
                          strokeDasharray={line.dashed ? '4 2' : undefined} />
                      </svg>
                      <strong>{formatValue(valueOf(line.series.weeks[hover], metric), metric)}</strong>
                      <span>{line.label}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}

          {showTable && (
            <div className="trend-table-wrap">
              <table className="trend-table">
                <caption>每週{METRICS[metric].label}（週一起算）</caption>
                <thead>
                  <tr>
                    <th scope="col">週</th>
                    {lines.map((line) => <th key={line.key} scope="col">{line.label}</th>)}
                  </tr>
                </thead>
                <tbody>
                  {trend.weekStarts.map((week, index) => (
                    <tr key={week}>
                      <th scope="row">{formatWeek(week)}</th>
                      {lines.map((line) => (
                        <td key={line.key}>{formatValue(valueOf(line.series.weeks[index], metric), metric)}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <p className="trend-note">
            以該週日報裡回報的任務計算；同一任務重複回報會各算一次，代表回報量而非產出量。
          </p>
          {(metric === 'weightedVolume' || metric === 'weightedAvgProgress') && (
            <p className="trend-note">{describeWeights(trend.weights)}</p>
          )}
        </div>
      )}
    </section>
  )
}
