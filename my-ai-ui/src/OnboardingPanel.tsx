import { useCallback, useEffect, useState } from 'react'
import { AxiosError } from 'axios'
import { getIdToken, type User } from 'firebase/auth'
import {
  STATE_LABEL,
  completeOnboardingStep,
  fetchOnboardingProgress,
  type OnboardingProgress,
} from './onboarding'
import './OnboardingPanel.css'

interface OnboardingPanelProps {
  user: User
  baseUrl: string
}

function describeError(error: unknown): string {
  if (error instanceof AxiosError) {
    const body = error.response?.data as { error?: string } | undefined
    if (typeof body?.error === 'string') return body.error
    if (error.response?.status === 403) return '沒有權限查看新人導引進度。'
    if (error.response?.status === 401) return '登入已過期，請重新登入。'
    return '無法連線到新人導引 API，請確認後端服務已啟動。'
  }
  return error instanceof Error ? error.message : '新人導引進度載入失敗。'
}

/** 新人導引進度面板：Day N / 30、步驟清單、標記完成、Mentor。只顯示登入者自己的進度。 */
export default function OnboardingPanel({ user, baseUrl }: OnboardingPanelProps) {
  const [progress, setProgress] = useState<OnboardingProgress | null>(null)
  const [busyStep, setBusyStep] = useState<number | null>(null)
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
    withToken((token) => fetchOnboardingProgress(baseUrl, token))
      .then((data) => {
        if (!cancelled) setProgress(data)
      })
      .catch((caught) => {
        if (!cancelled) setError(describeError(caught))
      })
    return () => {
      cancelled = true
    }
  }, [baseUrl, withToken])

  const complete = async (step: number) => {
    setBusyStep(step)
    setError('')
    try {
      setProgress(await withToken((token) => completeOnboardingStep(baseUrl, token, step)))
    } catch (caught) {
      setError(describeError(caught))
    } finally {
      setBusyStep(null)
    }
  }

  const percent = progress
    ? Math.round((progress.completedSteps / Math.max(progress.totalSteps, 1)) * 100)
    : 0

  return (
    <section className="onboarding-panel" aria-label="新人導引進度">
      <div className="onboarding-header">
        <h3>🎓 新人導引</h3>
        {progress && (
          <span>
            第 {progress.dayNumber} 天 / {progress.programDays} 天・已完成{' '}
            {progress.completedSteps} / {progress.totalSteps} 步
          </span>
        )}
      </div>
      {error && <p className="onboarding-error" role="alert">{error}</p>}
      {progress && (
        <>
          <div
            className="onboarding-bar"
            role="progressbar"
            aria-valuenow={percent}
            aria-valuemin={0}
            aria-valuemax={100}
          >
            <div className="onboarding-bar-fill" style={{ width: `${percent}%` }} />
          </div>
          <p className="onboarding-mentor">
            Mentor：
            {progress.mentor
              ? `${progress.mentor}${progress.mentorContact ? `（${progress.mentorContact}）` : ''}`
              : '尚未指派，請洽部門主管'}
          </p>
          <ol className="onboarding-steps">
            {progress.steps.map((item) => (
              <li key={item.step} className={`onboarding-step state-${item.state.toLowerCase()}`}>
                <div>
                  <strong>
                    第 {item.step} 步・{item.title}
                  </strong>
                  <span className="onboarding-badge">
                    {STATE_LABEL[item.state]}（第 {item.dayFrom} 天起）
                  </span>
                  {item.docRef && <span className="onboarding-doc">{item.docRef}</span>}
                </div>
                {item.state !== 'DONE' && (
                  <button
                    type="button"
                    onClick={() => void complete(item.step)}
                    disabled={busyStep !== null}
                  >
                    {busyStep === item.step ? '記錄中…' : '標記完成'}
                  </button>
                )}
              </li>
            ))}
          </ol>
        </>
      )}
    </section>
  )
}
