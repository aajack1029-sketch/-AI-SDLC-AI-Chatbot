import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  fetchMonitoringSummary,
  formatMs,
  formatPercent,
  stageShares,
  type MonitoringSummary,
} from './monitoring'
import './MonitoringPanel.css'

interface MonitoringPanelProps {
  user: User
  baseUrl: string
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    if (error.response?.status === 403) return '只有主管可以查看系統監控。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到監控 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '監控資料載入失敗。'
}

/** 系統監控面板（主管專用）：最近請求的回應時間、錯誤率、Gemini 呼叫次數與各階段耗時。 */
export default function MonitoringPanel({ user, baseUrl }: MonitoringPanelProps) {
  const [summary, setSummary] = useState<MonitoringSummary | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  const fetchSummary = useCallback(async (): Promise<MonitoringSummary> => {
    try {
      return await fetchMonitoringSummary(baseUrl, await getIdToken(user))
    } catch (caught) {
      if (!(caught instanceof AxiosError) || caught.response?.status !== 401) throw caught
      return fetchMonitoringSummary(baseUrl, await getIdToken(user, true))
    }
  }, [baseUrl, user])

  useEffect(() => {
    let cancelled = false
    fetchSummary()
      .then((data) => {
        if (!cancelled) setSummary(data)
      })
      .catch((caught) => {
        if (!cancelled) setError(describeError(caught))
      })
    return () => {
      cancelled = true
    }
  }, [fetchSummary])

  const refresh = async () => {
    setLoading(true)
    setError('')
    try {
      setSummary(await fetchSummary())
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setLoading(false)
    }
  }

  const stages = summary ? stageShares(summary.stagesMeanMs) : []
  const maxIntentCount = summary ? Math.max(1, ...summary.byIntent.map((item) => item.count)) : 1

  return (
    <section className="monitor-panel" aria-label="系統監控">
      <div className="monitor-header">
        <h3>📈 系統監控</h3>
        <button type="button" onClick={() => void refresh()} disabled={loading}>
          {loading ? '更新中…' : '重新整理'}
        </button>
      </div>
      <p className="monitor-hint">
        只統計最近的聊天請求（不含問題或回答內容），後端重新啟動後歸零；未登入、權限不足、格式錯誤與被頻率限制的請求不納入。
      </p>
      {error && <p className="monitor-error" role="alert">{error}</p>}
      {summary && summary.windowSize === 0 && (
        <p className="monitor-empty">還沒有可統計的請求，先問幾個問題再重新整理。</p>
      )}
      {summary && summary.windowSize > 0 && (
        <>
          <p className="monitor-meta">
            統計範圍：最近 {summary.windowSize} 次請求（上限 {summary.capacity} 次，啟動後累計{' '}
            {summary.totalRecorded} 次）
          </p>
          <dl className="monitor-tiles">
            <div>
              <dt>回應時間 P50</dt>
              <dd>{formatMs(summary.latency.p50)}</dd>
            </div>
            <div>
              <dt>回應時間 P95</dt>
              <dd>{formatMs(summary.latency.p95)}</dd>
            </div>
            <div>
              <dt>最慢一次</dt>
              <dd>{formatMs(summary.latency.max)}</dd>
            </div>
            <div>
              <dt>系統錯誤率</dt>
              <dd className={summary.errorRate > 0 ? 'monitor-bad' : undefined}>
                {formatPercent(summary.errorRate)}
              </dd>
            </div>
            <div>
              <dt>平均 Gemini 呼叫</dt>
              <dd>{summary.geminiCallsMean.toFixed(2)} 次</dd>
            </div>
          </dl>

          <h4>各意圖的請求數與中位數時間</h4>
          <table className="monitor-table">
            <thead>
              <tr>
                <th scope="col">意圖</th>
                <th scope="col">請求數</th>
                <th scope="col">P50</th>
                <th scope="col">平均 Gemini 呼叫</th>
              </tr>
            </thead>
            <tbody>
              {summary.byIntent.map((item) => (
                <tr key={item.intent}>
                  <th scope="row">{item.intent}</th>
                  <td>
                    <span
                      className="monitor-bar"
                      style={{ width: `${Math.round((item.count / maxIntentCount) * 80)}px` }}
                      aria-hidden="true"
                    />
                    {item.count}
                  </td>
                  <td>{formatMs(item.p50Ms)}</td>
                  <td>{item.geminiCallsMean.toFixed(2)}</td>
                </tr>
              ))}
            </tbody>
          </table>

          {stages.length > 0 && (
            <>
              <h4>各階段平均耗時</h4>
              <ul className="monitor-stages">
                {stages.map((item) => (
                  <li key={item.stage}>
                    <span>{item.label}</span>
                    <span>
                      {formatMs(item.ms)}（{formatPercent(item.share)}）
                    </span>
                  </li>
                ))}
              </ul>
            </>
          )}

          <h4>回應狀態</h4>
          <p className="monitor-status">
            {Object.entries(summary.byStatus)
              .map(([status, count]) => `${status} ${count}`)
              .join('・')}
          </p>
        </>
      )}
    </section>
  )
}
