import { Fragment, useEffect, useRef, useState, type FormEvent } from 'react'
import axios, { AxiosError } from 'axios'
import { FirebaseError } from 'firebase/app'
import {
  getIdToken,
  getIdTokenResult,
  onAuthStateChanged,
  signInWithEmailAndPassword,
  signOut,
  type User,
} from 'firebase/auth'
import { auth } from './firebase'
import {
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import HandoverPanel from './HandoverPanel'
import AlertPanel from './AlertPanel'
import ActionLogPanel from './ActionLogPanel'
import AdminPanel from './AdminPanel'
import './ActionLogPanel.css'
import type { ActionCardData } from './actions'
import OnboardingPanel from './OnboardingPanel'
import TrendPanel from './TrendPanel'
import MonitoringPanel from './MonitoringPanel'
import InboxPanel from './InboxPanel'
import './App.css'

type Role = 'DEVELOPER' | 'MANAGER' | 'ADMIN'
type ChatStatus =
  | 'SUCCESS'
  | 'GUARDRAIL_BLOCKED'
  | 'RBAC_DENIED'
  | 'NO_DATA'
  | 'VALIDATION_ERROR'
  | 'ERROR'

interface ChatSource {
  label: string
  reference: string
  url?: string
}

interface Message {
  sender: 'user' | 'ai'
  text: string
  status?: ChatStatus
  intent?: string | string[]
  references?: ChatSource[]
  action?: ActionCardData | null
  progressTrend?: ProgressPoint[]
}

interface ProgressPoint {
  projectId: string
  date: string
  progress: number
  taskName: string
}

interface GitHubEventFilters {
  eventType?: string
}

interface QuickScenario {
  label: string
  question: string
  filters?: GitHubEventFilters
}

interface ChatApiResponse {
  status?: ChatStatus
  error?: string
  answer?: string
  reply?: string
  intent?: string | null
  intents?: string[]
  sources?: string[] | null
  references?: (Partial<ChatSource> | string)[] | Partial<ChatSource> | string | null
  sourceUrls?: string[]
  action?: ActionCardData | null
  progressTrend?: ProgressPoint[] | null
  source?: string | string[] | null
}

function ProgressTrendChart({ points }: { points: ProgressPoint[] }) {
  const chartData = points
    .filter((point) =>
      typeof point.date === 'string' &&
      typeof point.progress === 'number' &&
      Number.isFinite(point.progress),
    )
    .reduce<Record<string, { date: string; total: number; count: number }>>((rows, point) => {
      rows[point.date] ??= { date: point.date, total: 0, count: 0 }
      rows[point.date].total += point.progress
      rows[point.date].count += 1
      return rows
    }, {})
  const dailyProgress = Object.values(chartData)
    .map(({ date, total, count }) => ({ date, progress: total / count }))
    .sort((left, right) => left.date.localeCompare(right.date))

  return (
    <div className="progress-trend" aria-label="代理交接每日進度折線圖">
      <strong>📈 近 7 日任務進度</strong>
      <ResponsiveContainer width="100%" height={240}>
        <LineChart data={dailyProgress} margin={{ top: 12, right: 16, left: 0, bottom: 4 }}>
          <CartesianGrid strokeDasharray="3 3" />
          <XAxis dataKey="date" />
          <YAxis domain={[0, 100]} unit="%" />
          <Tooltip formatter={(value) => [`${value}%`, '進度']} />
          <Legend />
          <Line
            type="monotone"
            dataKey="progress"
            name="每日平均進度"
            stroke="#2563eb"
            connectNulls
          />
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}

interface ExtractedDailyReport {
  reportId: string
  author: string
  date: string
  roleAccess: Exclude<Role, 'ADMIN'>
  ipAddress: string
  summary: string
}

interface ReportIngestApiResponse {
  status: 'INGESTED'
  data: ExtractedDailyReport
}

const chatStatusBadges: Record<
  ChatStatus,
  { icon: string; label: string; variant: 'safe' | 'warning' | 'danger' }
> = {
  SUCCESS: {
    icon: '✅',
    label: '已通過安全檢核與權限檢查',
    variant: 'safe',
  },
  GUARDRAIL_BLOCKED: {
    icon: '🛡️',
    label: '資安 Guardrail 觸發',
    variant: 'danger',
  },
  RBAC_DENIED: {
    icon: '🔒',
    label: 'RBAC 權限不足（Layer 2 資料隔離）',
    variant: 'warning',
  },
  NO_DATA: {
    icon: 'ℹ️',
    label: '查無符合條件的紀錄（非權限問題）',
    variant: 'warning',
  },
  VALIDATION_ERROR: {
    icon: '⚠️',
    label: '輸入驗證未通過',
    variant: 'warning',
  },
  ERROR: {
    icon: '❌',
    label: '系統處理失敗',
    variant: 'danger',
  },
}

function isChatStatus(status: unknown): status is ChatStatus {
  return typeof status === 'string' &&
    Object.prototype.hasOwnProperty.call(chatStatusBadges, status)
}

function renderSecurityBadge(status: ChatStatus) {
  const badge = chatStatusBadges[status]
  const isAlert = status === 'GUARDRAIL_BLOCKED' ||
    status === 'RBAC_DENIED' ||
    status === 'ERROR'

  return (
    <div
      className={`security-badge badge-${badge.variant}`}
      role={isAlert ? 'alert' : 'status'}
      aria-label={`回覆狀態：${badge.label}`}
    >
      <span aria-hidden="true">{badge.icon}</span>
      <span>{badge.label}</span>
    </div>
  )
}

const onboardingApiUrl =
  import.meta.env.VITE_ONBOARDING_API_URL ||
  new URL(
    '/api/v1/onboarding',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const analyticsApiUrl =
  import.meta.env.VITE_ANALYTICS_API_URL ||
  new URL(
    '/api/v1/analytics',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const inboxApiUrl =
  import.meta.env.VITE_INBOX_API_URL ||
  new URL(
    '/api/v1/inbox',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const monitoringApiUrl =
  import.meta.env.VITE_MONITORING_API_URL ||
  new URL(
    '/api/v1/monitoring',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const alertsApiUrl =
  import.meta.env.VITE_ALERTS_API_URL ||
  new URL(
    '/api/v1/alerts',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const adminApiUrl =
  import.meta.env.VITE_ADMIN_API_URL ||
  new URL(
    '/api/v1/admin',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const actionsApiUrl =
  import.meta.env.VITE_ACTIONS_API_URL ||
  new URL(
    '/api/v1/actions',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ),
  ).toString()

const handoverApiUrl =
  import.meta.env.VITE_HANDOVER_API_URL ||
  new URL(
    '/api/v1/handover/summary',
    new URL(
      import.meta.env.VITE_CHAT_API_URL || 'http://localhost:8080/api/v1/chat/query',
      window.location.origin,
    ).origin,
  ).toString()

function App() {
  const [input, setInput] = useState('')
  const [messages, setMessages] = useState<Message[]>([])
  const [loading, setLoading] = useState(false)
  const [user, setUser] = useState<User | null>(null)
  const [allowedRoles, setAllowedRoles] = useState<Role[]>([])
  const [authReady, setAuthReady] = useState(false)
  const [authLoading, setAuthLoading] = useState(false)
  const [authError, setAuthError] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [currentRole, setCurrentRole] = useState<Role>('DEVELOPER')
  const isComposing = useRef(false)
  const compositionEndTimeStamp = useRef<number | null>(null)
  const conversationIds = useRef(new Map<string, string>())
  const selectedRole = allowedRoles.includes(currentRole)
    ? currentRole
    : allowedRoles[0]

  useEffect(() => onAuthStateChanged(auth, async (currentUser) => {
    setUser(currentUser)
    setAllowedRoles([])
    setAuthError('')

    if (!currentUser) {
      setAuthReady(true)
      return
    }

    setAuthReady(false)
    try {
      const tokenResult = await getIdTokenResult(currentUser, true)
      const roleClaim = tokenResult.claims.roles
      const roles = Array.isArray(roleClaim)
        ? roleClaim.filter(
            (role): role is Role =>
              role === 'DEVELOPER' || role === 'MANAGER' || role === 'ADMIN',
          )
        : []
      setAllowedRoles([...new Set(roles)])
    } catch (error) {
      console.error('無法讀取 Firebase 使用者角色:', error)
      setAuthError('無法驗證使用者權限，請重新登入或聯絡管理員。')
    } finally {
      setAuthReady(true)
    }
  }), [])

  const handleSignIn = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setAuthLoading(true)
    setAuthError('')
    try {
      await signInWithEmailAndPassword(auth, email.trim(), password)
      setPassword('')
    } catch (error) {
      console.error('Firebase 登入失敗:', error)
      setAuthError(error instanceof FirebaseError && error.code === 'auth/invalid-credential'
        ? '電子郵件或密碼錯誤。'
        : '登入失敗，請確認帳號設定後再試。')
    } finally {
      setAuthLoading(false)
    }
  }

  const handleSignOut = async () => {
    setAuthError('')
    try {
      await signOut(auth)
      if (user) conversationIds.current.delete(user.uid)
      setMessages([])
    } catch (error) {
      console.error('Firebase 登出失敗:', error)
      setAuthError('登出失敗，請稍後再試。')
    }
  }

  const quickScenarios: QuickScenario[] = [
    {
      label: '📄 ENVIRONMENT_DOC・環境文件',
      question: '目前測試機的 IP 是多少？',
    },
    {
      label: '📅 DAILY_STATUS・工作日報',
      question: '最近有哪些工作日報提到測試？',
    },
    {
      label: '📋 HANDOVER_SUMMARY・交接摘要',
      question: '幫我整理我的交接',
    },
    {
      label: '🎓 ONBOARDING_GUIDE・新人導引',
      question: '我是新人，日報要怎麼寫？請給我範例',
    },
    {
      label: '🧭 ONBOARDING_FLOW・導引進度',
      question: '新人導引進度',
    },
    {
      label: '🛠️ IT_SUPPORT_TICKET・IT 工單',
      question: '開 IT 工單：筆電無法連上公司 VPN',
    },
    {
      label: '📉 ANALYTICS_STAGNATION・停滯任務',
      question: '哪些任務停滯了？',
    },
    {
      label: '📈 ANALYTICS_TREND・每週趨勢',
      question: '本週績效指標如何？',
    },
    {
      label: '🔔 ALERT_LIST・停滯提醒',
      question: '目前有哪些提醒？',
    },
    {
      label: '🐙 GITHUB_SDLC・GitHub Issue',
      question: '請說明測試 Issue 的內容',
      filters: { eventType: 'issue' },
    },
  ]

  const handleSend = async (
    textToSend?: string,
    filters?: GitHubEventFilters,
  ) => {
    const currentInput = (textToSend ?? input).trim()
    if (!currentInput || loading) return
    if (!user || !selectedRole || selectedRole === 'ADMIN') {
      setAuthError('此帳號沒有聊天 API 所需的角色權限，請聯絡管理員。')
      return
    }

    setMessages((previous) => [
      ...previous,
      { sender: 'user', text: currentInput },
    ])
    setInput('')
    setLoading(true)

    try {
      const reportCommand = /^新增日報\s*[:：]/u
      const reportText = reportCommand.test(currentInput)
        ? currentInput.replace(reportCommand, '').trim()
        : null
      const chatApiUrl =
        import.meta.env.VITE_CHAT_API_URL ||
        'http://localhost:8080/api/v1/chat/query'

      if (reportText !== null) {
        const reportApiUrl =
          import.meta.env.VITE_REPORT_INGEST_API_URL ||
          new URL(
            '/api/v1/reports/ingest',
            new URL(chatApiUrl, window.location.origin).origin,
          ).toString()
        const sendReport = (idToken: string) =>
          axios.post<ReportIngestApiResponse>(
            reportApiUrl,
            { rawText: reportText },
            { headers: { Authorization: `Bearer ${idToken}` } },
          )

        let response
        try {
          response = await sendReport(await getIdToken(user))
        } catch (error) {
          if (!(error instanceof AxiosError) || error.response?.status !== 401) {
            throw error
          }
          response = await sendReport(await getIdToken(user, true))
        }

        if (!response.data?.data) {
          throw new Error('日報 API 未回傳結構化提取結果。')
        }

        setMessages((previous) => [
          ...previous,
          {
            sender: 'ai',
            text: `日報已成功提取並寫入 Qdrant，任務也已寫入統計資料庫（可按上方「重新整理」查看交接摘要）：\n${JSON.stringify(response.data.data, null, 2)}`,
            status: 'SUCCESS',
            intent: 'DAILY_REPORT_INGESTED',
          },
        ])
        return
      }

      const conversationId =
        conversationIds.current.get(user.uid) ?? crypto.randomUUID()
      conversationIds.current.set(user.uid, conversationId)
      const requestBody: {
        message: string
        conversationId: string
        filters?: GitHubEventFilters
      } = {
        message: currentInput,
        conversationId,
      }
      if (filters) requestBody.filters = filters
      const sendRequest = (idToken: string) =>
        axios.post<ChatApiResponse>(
          chatApiUrl,
          requestBody,
          { headers: { Authorization: `Bearer ${idToken}` } },
        )

      let response
      try {
        response = await sendRequest(await getIdToken(user))
      } catch (error) {
        if (!(error instanceof AxiosError) || error.response?.status !== 401) {
          throw error
        }
        response = await sendRequest(await getIdToken(user, true))
      }

      const rawReferences =
        response.data.sources ??
        response.data.references ??
        response.data.sourceUrls ??
        response.data.source
      const references = (Array.isArray(rawReferences)
        ? rawReferences
        : rawReferences
          ? [rawReferences]
          : []
      ).map((reference): ChatSource => {
        if (typeof reference === 'string') {
          const isUrl = /^https?:\/\//i.test(reference)
          return {
            label: '資料來源',
            reference: isUrl ? '查看原始資料' : reference,
            url: isUrl ? reference : undefined,
          }
        }

        return {
          label: reference.label || '資料來源',
          reference: reference.reference || reference.url || '來源文件',
          url: reference.url,
        }
      })

      const aiMessage: Message = {
        sender: 'ai',
        text: response.data.answer || response.data.reply || '未收到有效回覆',
        status: isChatStatus(response.data.status) ? response.data.status : undefined,
        intent: response.data.intents?.length
          ? response.data.intents
          : response.data.intent ?? undefined,
        references,
        action: response.data.action ?? undefined,
        progressTrend: Array.isArray(response.data.progressTrend)
          ? response.data.progressTrend
          : [],
      }

      setMessages((previous) => [...previous, aiMessage])
    } catch (error) {
      const apiError = error instanceof AxiosError ? error : undefined
      const responseStatus = apiError?.response?.status
      const errorData = apiError?.response?.data as ChatApiResponse | undefined
      console.error('聊天 API 呼叫失敗:', {
        status: responseStatus,
        authChallenge: apiError?.response?.headers['www-authenticate'],
      })
      const errorMessage = typeof errorData?.error === 'string'
        ? errorData.error
        : typeof errorData?.answer === 'string'
        ? errorData.answer
        : error instanceof Error && !(error instanceof AxiosError)
          ? error.message
        : responseStatus === 401
        ? '後端拒絕 Firebase ID Token。請確認後端的 Firebase 專案 ID、JWT issuer 與 JWKS 設定。'
        : responseStatus === 403
          ? '此帳號沒有聊天 API 權限，請確認 Firebase 使用者已設定 DEVELOPER 或 MANAGER 角色。'
          : '⚠️ 系統連線異常，請確認後端服務與 CORS 設定。'
      const errorChatStatus = isChatStatus(errorData?.status)
        ? errorData.status
        : responseStatus === 403
          ? 'RBAC_DENIED'
          : responseStatus === 400
            ? 'VALIDATION_ERROR'
            : 'ERROR'
      setMessages((previous) => [
        ...previous,
        {
          sender: 'ai',
          text: errorMessage,
          status: errorChatStatus,
        },
      ])
    } finally {
      setLoading(false)
    }
  }

  const handleKeyDown = (event: React.KeyboardEvent<HTMLInputElement>) => {
    if (
      isComposing.current ||
      event.nativeEvent.isComposing ||
      event.nativeEvent.keyCode === 229
    ) {
      return
    }

    if (event.key === 'Enter') {
      event.preventDefault()
      if (
        compositionEndTimeStamp.current !== null &&
        event.timeStamp - compositionEndTimeStamp.current < 100
      ) return
      void handleSend()
    }
  }

  return (
    <div
      style={{
        maxWidth: '850px',
        margin: '0 auto',
        padding: '20px',
        fontFamily: 'sans-serif',
      }}
    >
      <h2>🤖 SDLC AI Chatbot - 工作日報與權威文件檢索系統</h2>

      {!authReady ? (
        <p>正在確認 Firebase 登入狀態...</p>
      ) : !user ? (
        <form
          onSubmit={(event) => void handleSignIn(event)}
          style={{
            maxWidth: '420px',
            margin: '32px auto',
            padding: '24px',
            border: '1px solid #ddd',
            borderRadius: '8px',
            display: 'grid',
            gap: '12px',
            textAlign: 'left',
          }}
        >
          <h3 style={{ margin: 0 }}>使用 Firebase 帳號登入</h3>
          <label htmlFor="email">電子郵件</label>
          <input
            id="email"
            type="email"
            value={email}
            autoComplete="username"
            onChange={(event) => setEmail(event.target.value)}
            required
            disabled={authLoading}
          />
          <label htmlFor="password">密碼</label>
          <input
            id="password"
            type="password"
            value={password}
            autoComplete="current-password"
            onChange={(event) => setPassword(event.target.value)}
            required
            disabled={authLoading}
          />
          {authError && <p role="alert" style={{ color: '#b42318' }}>{authError}</p>}
          <button type="submit" disabled={authLoading}>
            {authLoading ? '登入中...' : '登入'}
          </button>
          <p style={{ fontSize: '13px', color: '#666' }}>
            帳號由管理員在 Firebase Authentication 建立；此介面不提供註冊。
          </p>
          <p style={{ fontSize: '13px', color: '#666' }}>
            示範系統：系統內的日報、公司政策、新人 SOP 與測試機資訊皆為模擬資料。
          </p>
        </form>
      ) : !selectedRole ? (
        <div style={{ margin: '32px auto', maxWidth: '520px' }}>
          <p>已登入 {user.email || user.uid}，但帳號未獲授權使用聊天服務。</p>
          <p role="alert" style={{ color: '#b42318' }}>
            {authError || '請聯絡管理員確認 Firebase ID Token 的 roles claim。'}
          </p>
          <button type="button" onClick={() => void handleSignOut()}>登出</button>
        </div>
      ) : selectedRole === 'ADMIN' ? (
        <>
        <div style={{ margin: '32px auto', maxWidth: '520px' }}>
          <p>已登入 {user.email || user.uid}，角色：後台管理者。</p>
          {allowedRoles.length > 1 && (
            <label>
              切換角色{' '}
              <select
                value={selectedRole}
                onChange={(event) => {
                  const role = allowedRoles.find(
                    (allowedRole) => allowedRole === event.target.value,
                  )
                  if (role) setCurrentRole(role)
                }}
              >
                {allowedRoles.map((role) => (
                  <option key={role} value={role}>
                    {role === 'DEVELOPER'
                      ? '員工'
                      : role === 'MANAGER'
                        ? '部門主管'
                        : '後台管理者'}
                  </option>
                ))}
              </select>
            </label>
          )}
          <p role="status">
            後台管理者可以管理使用者與角色；此角色不能使用聊天或日報檢索 API。
          </p>
          <button type="button" onClick={() => void handleSignOut()}>登出</button>
        </div>
        <AdminPanel key={`admin-${user.uid}`} user={user} baseUrl={adminApiUrl} />
        </>
      ) : (
      <>
      <p role="note" style={{ margin: '0 0 10px', fontSize: '13px', color: '#666' }}>
        示範系統：日報、公司政策、新人 SOP 與測試機資訊皆為模擬資料，並非真實企業資料。
      </p>
      <div
        style={{
          marginBottom: '14px',
          padding: '12px 14px',
          borderRadius: '8px',
          background: '#eef2f7',
          display: 'flex',
          alignItems: 'center',
          gap: '12px',
          flexWrap: 'wrap',
        }}
      >
        <span style={{ fontWeight: 600 }}>👤 {user.email || user.uid}</span>
        <label htmlFor="role-select" style={{ fontWeight: 600 }}>授權角色</label>
        <select
          id="role-select"
          value={selectedRole}
          onChange={(event) => {
            const role = allowedRoles.find(
              (allowedRole) => allowedRole === event.target.value,
            )
            if (role) setCurrentRole(role)
          }}
          disabled={loading || allowedRoles.length < 2}
          style={{ padding: '7px 10px', borderRadius: '6px' }}
        >
          {allowedRoles.map((role) => (
            <option key={role} value={role}>
              {role === 'DEVELOPER'
                ? '員工'
                : role === 'MANAGER'
                  ? '部門主管'
                  : '後台管理者'}
            </option>
          ))}
        </select>
        <span style={{ fontSize: '13px', color: '#666' }}>
          角色由 Firebase 驗證的 ID Token 決定
        </span>
        <button type="button" onClick={() => void handleSignOut()} disabled={loading}>
          登出
        </button>
      </div>
      {authError && <p role="alert" style={{ color: '#b42318' }}>{authError}</p>}

      <InboxPanel
        key={`inbox-${user.uid}-${selectedRole}`}
        user={user}
        baseUrl={inboxApiUrl}
      />

      <HandoverPanel
        key={`${user.uid}-${selectedRole}`}
        user={user}
        isManager={selectedRole === 'MANAGER'}
        apiUrl={handoverApiUrl}
      />

      <AlertPanel
        key={`alerts-${user.uid}-${selectedRole}`}
        user={user}
        baseUrl={alertsApiUrl}
        isManager={selectedRole === 'MANAGER'}
      />

      <ActionLogPanel
        key={`actions-${user.uid}-${selectedRole}`}
        user={user}
        baseUrl={actionsApiUrl}
        isManager={selectedRole === 'MANAGER'}
      />

      <TrendPanel
        key={`trend-${user.uid}-${selectedRole}`}
        user={user}
        baseUrl={analyticsApiUrl}
      />

      {selectedRole === 'MANAGER' && (
        <MonitoringPanel
          key={`monitor-${user.uid}`}
          user={user}
          baseUrl={monitoringApiUrl}
        />
      )}

      {selectedRole === 'DEVELOPER' && (
        <OnboardingPanel
          key={`onb-${user.uid}`}
          user={user}
          baseUrl={onboardingApiUrl}
        />
      )}

      <div style={{ marginBottom: '14px' }}>
        <div style={{ marginBottom: '8px', fontSize: '14px', color: '#666' }}>
          快速體驗十種資料情境：
        </div>
        <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
          {quickScenarios.map((scenario) => (
            <button
              key={scenario.label}
              type="button"
              onClick={() => void handleSend(scenario.question, scenario.filters)}
              disabled={loading}
              style={{
                padding: '8px 12px',
                border: '1px solid #007bff',
                borderRadius: '18px',
                background: '#fff',
                color: '#007bff',
                cursor: loading ? 'not-allowed' : 'pointer',
              }}
            >
              {scenario.label}
            </button>
          ))}
        </div>
      </div>

      <div
        style={{
          border: '1px solid #ccc',
          height: '450px',
          overflowY: 'auto',
          padding: '15px',
          borderRadius: '8px',
          background: '#f9f9f9',
        }}
      >
        {messages.map((message, index) => (
          <div
            key={index}
            className={`message-row ${message.sender}`}
          >
            <div className={`message-bubble ${message.sender}`}>
              {message.sender === 'ai' && message.status
                ? renderSecurityBadge(message.status)
                : null}
              <p className="message-text">{message.text}</p>
              {message.sender === 'ai' &&
              message.status === 'SUCCESS' &&
              (message.intent === 'HANDOVER_SUMMARY' ||
                (Array.isArray(message.intent) && message.intent.includes('HANDOVER_SUMMARY')) ||
                Boolean(message.progressTrend?.length)) ? (
                <ProgressTrendChart points={message.progressTrend ?? []} />
              ) : null}
              {message.sender === 'ai' && message.action ? (
                <div
                  className={`action-card${index === messages.length - 1 ? '' : ' settled'}`}
                  role="group"
                  aria-label="需要確認的動作"
                >
                  <div className="action-card-title">📝 {message.action.title}</div>
                  <dl>
                    {message.action.fields.map((field) => (
                      <Fragment key={field.label}>
                        <dt>{field.label}</dt>
                        <dd>{field.value}</dd>
                      </Fragment>
                    ))}
                  </dl>
                  {index === messages.length - 1 ? (
                    <>
                      <div className="action-card-buttons">
                        <button
                          type="button"
                          disabled={loading}
                          onClick={() => void handleSend(message.action?.confirmMessage)}
                        >
                          ✅ {message.action.confirmLabel}
                        </button>
                        <button
                          type="button"
                          disabled={loading}
                          onClick={() => void handleSend(message.action?.cancelMessage)}
                        >
                          ✖ {message.action.cancelLabel}
                        </button>
                      </div>
                      <p className="action-card-hint">按下「確認」之前不會建立任何東西；10 分鐘內有效。</p>
                    </>
                  ) : (
                    <p className="action-card-hint">此卡片已處理或已失效，請看後續的回覆。</p>
                  )}
                </div>
              ) : null}
              {message.sender === 'ai' && message.references?.length ? (
                <div className="message-sources">
                  <strong>📍 資料來源</strong>
                  <div
                    style={{
                      display: 'flex',
                      flexWrap: 'wrap',
                      gap: '6px',
                      marginTop: '5px',
                    }}
                  >
                    {message.references.map((reference, referenceIndex) => {
                      const content = `${reference.label}：${reference.reference}`
                      const safeUrl = /^https?:\/\//i.test(reference.url || '')

                      return safeUrl ? (
                        <a
                          key={`${reference.url}-${referenceIndex}`}
                          href={reference.url}
                          target="_blank"
                          rel="noopener noreferrer"
                          style={{
                            color: '#176b3a',
                            background: '#e8f5ec',
                            padding: '3px 8px',
                            borderRadius: '12px',
                          }}
                        >
                          {content}
                        </a>
                      ) : (
                        <span
                          key={`${content}-${referenceIndex}`}
                          style={{
                            background: '#e8f5ec',
                            padding: '3px 8px',
                            borderRadius: '12px',
                          }}
                        >
                          {content}
                        </span>
                      )
                    })}
                  </div>
                </div>
              ) : null}
            </div>
            {message.intent && message.intent !== 'UNKNOWN' && (
              <div style={{ fontSize: '12px', color: '#666', marginTop: '4px' }}>
                🏷️ 辨識意圖:{' '}
                {typeof message.intent === 'object'
                  ? JSON.stringify(message.intent)
                  : message.intent}
              </div>
            )}
          </div>
        ))}
        {loading && (
          <div style={{ color: '#888', fontStyle: 'italic' }}>AI 思考中...</div>
        )}
      </div>

      <div style={{ marginTop: '10px', display: 'flex', gap: '10px' }}>
        <input
          type="text"
          value={input}
          onChange={(event) => setInput(event.target.value)}
          onCompositionStart={() => {
            isComposing.current = true
            compositionEndTimeStamp.current = null
          }}
          onCompositionEnd={(event) => {
            isComposing.current = false
            compositionEndTimeStamp.current = event.timeStamp
          }}
          onKeyDown={handleKeyDown}
          placeholder="提問或輸入「新增日報：」後接日報內容"
          style={{
            flex: 1,
            padding: '10px',
            borderRadius: '4px',
            border: '1px solid #ccc',
          }}
          disabled={loading}
        />
        <button
          type="button"
          onClick={() => void handleSend()}
          style={{
            padding: '10px 20px',
            background: '#007bff',
            color: '#fff',
            border: 'none',
            borderRadius: '4px',
            cursor: loading ? 'not-allowed' : 'pointer',
          }}
          disabled={loading || !input.trim()}
        >
          送出
        </button>
      </div>
      </>
      )}
    </div>
  )
}

export default App