import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import type { ActionLogEntry } from './actions'
import {
  ADMIN_ACTION_LABEL,
  ROLE_LABEL,
  ROLE_OPTIONS,
  changeUserRole,
  createUser,
  describeRoles,
  fetchHistory,
  fetchUsers,
  formatTime,
  type AdminRole,
  type AdminUser,
} from './admin'
import './AdminPanel.css'

interface AdminPanelProps {
  user: User
  baseUrl: string
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    const body = error.response?.data as { error?: string } | undefined
    if (typeof body?.error === 'string') return body.error
    if (error.response?.status === 403) return '沒有權限執行這個操作（需要後台管理者角色）。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到後台管理 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '後台管理操作失敗。'
}

/** 後台使用者管理：看使用者與角色、建立新帳號、變更角色 (只有後台管理者看得到，後端也會再檢查)。 */
export default function AdminPanel({ user, baseUrl }: AdminPanelProps) {
  const [users, setUsers] = useState<AdminUser[] | null>(null)
  const [history, setHistory] = useState<ActionLogEntry[]>([])
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [role, setRole] = useState<AdminRole>('DEVELOPER')
  const [authorName, setAuthorName] = useState('')
  const [pending, setPending] = useState<{ email: string; role: AdminRole } | null>(null)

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
    withToken((token) => fetchUsers(baseUrl, token))
      .then((data) => {
        if (!cancelled) setUsers(data)
      })
      .then(() => withToken((token) => fetchHistory(baseUrl, token)))
      .then((entries) => {
        if (!cancelled) setHistory(entries)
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
    setNotice('')
    try {
      await action()
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setBusy(false)
    }
  }

  const reload = async () => {
    setUsers(await withToken((token) => fetchUsers(baseUrl, token)))
    setHistory(await withToken((token) => fetchHistory(baseUrl, token)))
  }

  const submitCreate = (event: FormEvent) => {
    event.preventDefault()
    void act(async () => {
      const created = await withToken((token) =>
        createUser(baseUrl, token, { email, password, role, authorName }),
      )
      setNotice(
        `已建立帳號 ${created.email}（${describeRoles(created.roles)}）。請用這個帳號登入測試；` +
          '初始密碼請私下告知對方，並提醒登入後自行更換。',
      )
      setEmail('')
      setPassword('')
      setAuthorName('')
      await reload()
    })
  }

  const confirmRole = () => {
    if (!pending) return
    const target = pending
    void act(async () => {
      const updated = await withToken((token) =>
        changeUserRole(baseUrl, token, target.email, target.role),
      )
      setPending(null)
      setNotice(`已將 ${updated.email} 的角色改為 ${describeRoles(updated.roles)}；對方需要重新登入才會生效。`)
      await reload()
    })
  }

  const self = user.email?.toLowerCase()

  return (
    <section className="admin-panel" aria-label="後台使用者管理">
      <div className="admin-header">
        <h3>🛠️ 後台使用者管理</h3>
        <button type="button" onClick={() => void act(reload)} disabled={busy}>重新整理</button>
      </div>
      <p className="admin-hint">
        角色由 Firebase 的 roles claim 決定；變更後對方需重新登入。所有建立與變更都會寫進操作紀錄。
      </p>
      {notice && <p className="admin-notice" role="status">{notice}</p>}
      {error && <p className="admin-error" role="alert">{error}</p>}

      <form className="admin-form" onSubmit={submitCreate}>
        <h4>建立新帳號</h4>
        <label>
          Email
          <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
        </label>
        <label>
          初始密碼（至少 8 碼）
          <input
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            minLength={8}
            autoComplete="new-password"
            required
          />
        </label>
        <label>
          角色
          <select value={role} onChange={(e) => setRole(e.target.value as AdminRole)}>
            {ROLE_OPTIONS.map((option) => (
              <option key={option} value={option}>{ROLE_LABEL[option]}</option>
            ))}
          </select>
        </label>
        <label>
          日報作者姓名（選填，員工與主管才需要）
          <input
            value={authorName}
            onChange={(e) => setAuthorName(e.target.value)}
            disabled={role === 'ADMIN'}
            placeholder="例如：林小華"
          />
        </label>
        <button type="submit" disabled={busy}>{busy ? '處理中…' : '建立帳號'}</button>
      </form>

      <h4>使用者與角色</h4>
      {users && users.length === 0 && <p className="admin-empty">目前沒有任何帳號。</p>}
      {users && users.length > 0 && (
        <div className="admin-table-wrap">
          <table className="admin-table">
            <thead>
              <tr><th>Email</th><th>目前角色</th><th>最近登入</th><th>變更角色</th></tr>
            </thead>
            <tbody>
              {users.map((item) => {
                const isSelf = item.email === self
                const confirming = pending?.email === item.email
                return (
                  <tr key={item.email}>
                    <td>{item.email}{isSelf && <span className="admin-self">（你）</span>}</td>
                    <td>{describeRoles(item.roles)}</td>
                    <td>{formatTime(item.lastSignInAt)}</td>
                    <td>
                      {isSelf ? (
                        <span className="admin-muted">不能變更自己</span>
                      ) : confirming ? (
                        <span className="admin-confirm">
                          改為 {ROLE_LABEL[pending.role]}？
                          <button type="button" onClick={confirmRole} disabled={busy}>確定</button>
                          <button type="button" onClick={() => setPending(null)} disabled={busy}>取消</button>
                        </span>
                      ) : (
                        <select
                          aria-label={`變更 ${item.email} 的角色`}
                          value=""
                          onChange={(e) => {
                            const next = e.target.value as AdminRole
                            if (next) setPending({ email: item.email, role: next })
                          }}
                        >
                          <option value="">選擇新角色…</option>
                          {ROLE_OPTIONS.filter((option) => !item.roles.includes(option) || item.roles.length > 1)
                            .map((option) => (
                              <option key={option} value={option}>{ROLE_LABEL[option]}</option>
                            ))}
                        </select>
                      )}
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}

      <h4>我的後台操作紀錄</h4>
      {history.length === 0 && <p className="admin-empty">還沒有操作紀錄。</p>}
      {history.length > 0 && (
        <ul className="admin-history">
          {history.map((entry) => (
            <li key={entry.id}>
              <strong>{ADMIN_ACTION_LABEL[entry.actionType] ?? entry.actionType}</strong> {entry.summary}
              <div className="admin-muted">{formatTime(entry.createdAt)}{entry.resultRef ? `・${entry.resultRef}` : ''}</div>
            </li>
          ))}
        </ul>
      )}
    </section>
  )
}
