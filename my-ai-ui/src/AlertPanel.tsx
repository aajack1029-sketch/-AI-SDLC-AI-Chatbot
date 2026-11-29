import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  STATUS_LABEL,
  acknowledgeAlert,
  describeRunResult,
  fetchAlerts,
  runAlertCheck,
  type Alert,
} from './alerts'
import './AlertPanel.css'

interface AlertPanelProps {
  user: User
  baseUrl: string
  isManager: boolean
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    const body = error.response?.data as { error?: string } | undefined
    if (typeof body?.error === 'string') return body.error
    if (error.response?.status === 403) return '沒有權限執行這個操作。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到提醒 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '提醒載入失敗。'
}

/** 停滯提醒面板：員工看自己的、主管看全部；可標記「已確認」，主管可手動執行檢查。 */
export default function AlertPanel({ user, baseUrl, isManager }: AlertPanelProps) {
  const [alerts, setAlerts] = useState<Alert[] | null>(null)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')

  const withToken = useCallback(
    async <T,>(call: (token: string) => Promise<T>): Promise<T> => {
      try {
        return await call(await getIdToken(user))
      } catch (caught) {
        if (!(caught instanceof AxiosError) || caught.response?.status !== 401) throw caught
        return call(await getIdToken(user, true))
      }
    },
    [user],
  )

  useEffect(() => {
    let cancelled = false
    withToken((token) => fetchAlerts(baseUrl, token))
      .then((data) => {
        if (!cancelled) setAlerts(data)
      })
      .catch((caught) => {
        if (!cancelled) setError(describeError(caught))
      })
    return () => {
      cancelled = true
    }
  }, [baseUrl, withToken])

  const act = async (action: () => Promise<void>) => {
    setBusy(true)
    setError('')
    try {
      await action()
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setBusy(false)
    }
  }

  const acknowledge = (id: number) =>
    act(async () => {
      const updated = await withToken((token) => acknowledgeAlert(baseUrl, token, id))
      setAlerts((current) => current?.map((alert) => (alert.id === id ? updated : alert)) ?? null)
    })

  const runCheck = () =>
    act(async () => {
      const result = await withToken((token) => runAlertCheck(baseUrl, token))
      setNotice(describeRunResult(result))
      setAlerts(await withToken((token) => fetchAlerts(baseUrl, token)))
    })

  const unconfirmed = alerts?.filter((alert) => alert.status === 'OPEN').length ?? 0

  return (
    <section className="alert-panel" aria-label="停滯提醒">
      <div className="alert-header">
        <h3>
          🔔 提醒{unconfirmed > 0 && <span className="alert-count">{unconfirmed} 則未確認</span>}
        </h3>
        {isManager && (
          <button type="button" onClick={() => void runCheck()} disabled={busy}>
            {busy ? '檢查中…' : '立即檢查'}
          </button>
        )}
      </div>
      <p className="alert-hint">系統會定時偵測停滯的任務（預設平日 09:30）。</p>
      {notice && <p className="alert-notice" role="status">{notice}</p>}
      {error && <p className="alert-error" role="alert">{error}</p>}
      {alerts && alerts.length === 0 && <p className="alert-empty">目前沒有尚未解除的提醒。</p>}
      {alerts && alerts.length > 0 && (
        <ul className="alert-list">
          {alerts.map((alert) => (
            <li key={alert.id} className={`alert-item status-${alert.status.toLowerCase()}`}>
              <div>
                <strong>{alert.author}</strong>｜{alert.taskName}
                <div className="alert-meta">
                  已停滯約 {alert.stagnantDays} 天・基準日 {alert.asOf}・{STATUS_LABEL[alert.status]}
                </div>
              </div>
              {alert.status === 'OPEN' && (
                <button type="button" onClick={() => void acknowledge(alert.id)} disabled={busy}>
                  確認
                </button>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
