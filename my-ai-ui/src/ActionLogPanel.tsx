import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  ACTION_STATUS_LABEL,
  ACTION_TYPE_LABEL,
  decideCleanup,
  fetchActionLogs,
  fetchCleanup,
  fetchShareStatus,
  formatLogTime,
  revokeShare,
  runCleanupCheck,
  type ActionLogEntry,
  type CleanupStatus,
  type ShareStatus,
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
  const [share, setShare] = useState<ShareStatus | null>(null)
  const [cleanup, setCleanup] = useState<CleanupStatus | null>(null)
  const [cleanupNotice, setCleanupNotice] = useState('')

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

  const fetchEntries = useCallback(
    () => withToken((token) => fetchActionLogs(baseUrl, token)),
    [baseUrl, withToken],
  )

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

  useEffect(() => {
    if (isManager) return
    let cancelled = false
    withToken((token) => fetchShareStatus(baseUrl, token))
      .then((data) => {
        if (!cancelled) setShare(data)
      })
      .catch(() => {
        /* 分享狀態讀不到時只是不顯示，不影響紀錄清單 */
      })
    return () => {
      cancelled = true
    }
  }, [baseUrl, isManager, withToken])

  useEffect(() => {
    if (!isManager) return
    let cancelled = false
    withToken((token) => fetchCleanup(baseUrl, token))
      .then((data) => {
        if (!cancelled) setCleanup(data)
      })
      .catch(() => {
        /* 清理狀態讀不到時只是不顯示，不影響紀錄清單 */
      })
    return () => {
      cancelled = true
    }
  }, [baseUrl, isManager, withToken])

  const act = async (action: () => Promise<void>) => {
    setLoading(true)
    setError('')
    try {
      await action()
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setLoading(false)
    }
  }

  const checkCleanup = () =>
    act(async () => {
      const status = await withToken((token) => runCleanupCheck(baseUrl, token))
      setCleanup(status)
      setCleanupNotice(
        status.pending ? '' : `目前沒有超過 ${status.retentionDays} 天的操作紀錄，不需要清理。`,
      )
    })

  const decide = (decision: 'approve' | 'reject') =>
    act(async () => {
      if (!cleanup?.pending) return
      const result = await withToken((token) => decideCleanup(baseUrl, token, cleanup.pending!.id, decision))
      setCleanup({ pending: null, retentionDays: cleanup.retentionDays })
      setCleanupNotice(
        decision === 'approve' ? `已刪除 ${result.deletedCount} 筆過期的操作紀錄。` : '已略過，這次不會刪除。',
      )
      setEntries(await fetchEntries())
    })

  const stopSharing = async () => {
    setLoading(true)
    setError('')
    try {
      setShare(await withToken((token) => revokeShare(baseUrl, token)))
      setEntries(await fetchEntries())
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setLoading(false)
    }
  }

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
        {isManager
          ? '（你自己的，加上員工主動分享給你的）。'
          : '（只有你看得到；需要時可在聊天說「把我的操作紀錄分享給主管」）。'}
      </p>
      {!isManager && share?.shared && (
        <p className="action-log-share" role="status">
          已分享給主管，到 {formatLogTime(share.expiresAt ?? '')} 為止。
          <button type="button" onClick={() => void stopSharing()} disabled={loading}>
            取消分享
          </button>
        </p>
      )}
      {isManager && (
        <div className="action-log-cleanup">
          <div className="action-log-cleanup-header">
            <span>
              🧹 資料保留：{cleanup ? `${cleanup.retentionDays} 天` : '—'}（超過的要經你確認才會刪除）
            </span>
            <button type="button" onClick={() => void checkCleanup()} disabled={loading}>
              檢查過期紀錄
            </button>
          </div>
          {cleanup?.pending && (
            <div className="action-card" role="group" aria-label="待確認的清理">
              <div className="action-card-title">🧹 清理過期的操作紀錄（尚未刪除）</div>
              <dl>
                <dt>範圍</dt>
                <dd>{formatLogTime(cleanup.pending.cutoffAt)} 之前建立的紀錄</dd>
                <dt>筆數</dt>
                <dd>{cleanup.pending.recordCount} 筆</dd>
              </dl>
              <div className="action-card-buttons">
                <button type="button" disabled={loading} onClick={() => void decide('approve')}>
                  ✅ 確認刪除
                </button>
                <button type="button" disabled={loading} onClick={() => void decide('reject')}>
                  ✖ 略過
                </button>
              </div>
              <p className="action-card-hint">刪除後無法復原；你的決定也會留下紀錄。</p>
            </div>
          )}
          {cleanupNotice && <p className="action-log-notice" role="status">{cleanupNotice}</p>}
        </div>
      )}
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
