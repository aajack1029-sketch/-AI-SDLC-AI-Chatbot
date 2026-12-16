import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import { TYPE_LABEL, describeCount, fetchInbox, type Inbox } from './inbox'
import './InboxPanel.css'

interface InboxPanelProps {
  user: User
  baseUrl: string
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    if (error.response?.status === 403) return '沒有權限查看待辦中心。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到待辦中心 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '待辦載入失敗。'
}

/** 待辦中心：主管看到待核准的到職日與未確認提醒，員工看到現在該做的導引步驟與自己的提醒。 */
export default function InboxPanel({ user, baseUrl }: InboxPanelProps) {
  const [inbox, setInbox] = useState<Inbox | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  const fetchOnce = useCallback(async (): Promise<Inbox> => {
    try {
      return await fetchInbox(baseUrl, await getIdToken(user))
    } catch (caught) {
      if (!(caught instanceof AxiosError) || caught.response?.status !== 401) throw caught
      return fetchInbox(baseUrl, await getIdToken(user, true))
    }
  }, [baseUrl, user])

  useEffect(() => {
    let cancelled = false
    fetchOnce()
      .then((data) => {
        if (!cancelled) setInbox(data)
      })
      .catch((caught) => {
        if (!cancelled) setError(describeError(caught))
      })
    return () => {
      cancelled = true
    }
  }, [fetchOnce])

  const refresh = async () => {
    setLoading(true)
    setError('')
    try {
      setInbox(await fetchOnce())
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setLoading(false)
    }
  }

  return (
    <section className="inbox-panel" aria-label="待辦中心">
      <div className="inbox-header">
        <h3>
          📥 待辦中心
          {inbox && inbox.total > 0 && <span className="inbox-count">{inbox.total}</span>}
        </h3>
        <button type="button" onClick={() => void refresh()} disabled={loading}>
          {loading ? '更新中…' : '重新整理'}
        </button>
      </div>
      {error && <p className="inbox-error" role="alert">{error}</p>}
      {inbox && <p className="inbox-summary">{describeCount(inbox)}</p>}
      {inbox && inbox.items.length > 0 && (
        <ul className="inbox-list">
          {inbox.items.map((item, index) => (
            <li key={`${item.type}-${index}`} className="inbox-item">
              <span className="inbox-type">{TYPE_LABEL[item.type] ?? item.type}</span>
              <div>
                <strong>{item.title}</strong>
                <div className="inbox-detail">{item.detail}</div>
                <div className="inbox-action">{item.action}</div>
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
