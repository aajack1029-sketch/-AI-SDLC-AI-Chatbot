import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  ACTION_STATUS_LABEL,
  ACTION_TYPE_LABEL,
  fetchActionLogs,
  formatLogTime,
  type ActionLogEntry,
} from './actions'
import './ActionLogPanel.css'

interface ActionLogPanelProps {
  user: User
  baseUrl: string
  isManager: boolean
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    if (error.response?.status === 403) return '沒有權限查看操作紀錄。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到操作紀錄 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '操作紀錄載入失敗。'
}

/** 操作紀錄：代理人替使用者執行（或被取消）的動作都會留痕。主管看全部、員工看自己的。 */
export default function ActionLogPanel({ user, baseUrl, isManager }: ActionLogPanelProps) {
  const [entries, setEntries] = useState<ActionLogEntry[] | null>(null)
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)

  const fetchEntries = useCallback(async (): Promise<ActionLogEntry[]> => {
    try {
      return await fetchActionLogs(baseUrl, await getIdToken(user))
    } catch (caught) {
      if (!(caught instanceof AxiosError) || caught.response?.status !== 401) throw caught
      return fetchActionLogs(baseUrl, await getIdToken(user, true))
    }
  }, [baseUrl, user])

  useEffect(() => {
    let cancelled = false
    fetchEntries()
      .then((data) => {
        if (!cancelled) setEntries(data)
      })
      .catch((caught) => {
        if (!cancelled) setError(describeError(caught))
      })
    return () => {
      cancelled = true
    }
  }, [fetchEntries])

  const refresh = async () => {
    setLoading(true)
    setError('')
    try {
      setEntries(await fetchEntries())
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setLoading(false)
    }
  }

  return (
    <section className="action-log-panel" aria-label="操作紀錄">
      <div className="action-log-header">
        <h3>🧾 操作紀錄</h3>
        <button type="button" onClick={() => void refresh()} disabled={loading}>
          {loading ? '載入中…' : '重新整理'}
        </button>
      </div>
      <p className="action-log-hint">
        代理人替你建立工單等動作，都要先經過你確認，並留下紀錄
        {isManager ? '（主管可看到全部人員）。' : '（只顯示你自己的）。'}
      </p>
      {error && <p className="action-log-error" role="alert">{error}</p>}
      {entries && entries.length === 0 && <p className="action-log-empty">目前沒有操作紀錄。</p>}
      {entries && entries.length > 0 && (
        <ul className="action-log-list">
          {entries.map((entry) => (
            <li key={entry.id} className={`action-log-item status-${entry.status.toLowerCase()}`}>
              <div>
                <span className="action-log-type">{ACTION_TYPE_LABEL[entry.actionType] ?? entry.actionType}</span>{' '}
                {entry.summary}
                <div className="action-log-meta">
                  {formatLogTime(entry.createdAt)}
                  {isManager && `・${entry.actorEmail}`}
                  {entry.resultRef && `・${entry.resultRef}`}
                </div>
              </div>
              <span className={`action-log-status status-${entry.status.toLowerCase()}`}>
                {ACTION_STATUS_LABEL[entry.status] ?? entry.status}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
