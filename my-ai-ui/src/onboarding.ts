// 新人導引進度（Step 3b）：型別與 API 呼叫。狀態判斷全在後端，前端只負責呈現。
import axios from 'axios'

export type StepState = 'DONE' | 'DUE' | 'UPCOMING'

export interface OnboardingStep {
  step: number
  dayFrom: number
  title: string
  description: string
  docRef: string | null
  state: StepState
}

export interface OnboardingProgress {
  startDate: string
  dayNumber: number
  programDays: number
  mentor: string | null
  mentorContact: string | null
  totalSteps: number
  completedSteps: number
  steps: OnboardingStep[]
}

export const STATE_LABEL: Record<StepState, string> = {
  DONE: '已完成',
  DUE: '現在該做',
  UPCOMING: '之後',
}

export async function fetchOnboardingProgress(
  baseUrl: string,
  token: string,
): Promise<OnboardingProgress> {
  const response = await axios.get<OnboardingProgress>(`${baseUrl}/progress`, {
    headers: { Authorization: `Bearer ${token}` },
  })
  return response.data
}

export async function completeOnboardingStep(
  baseUrl: string,
  token: string,
  step: number,
): Promise<OnboardingProgress> {
  const response = await axios.post<OnboardingProgress>(
    `${baseUrl}/steps/${step}/complete`,
    null,
    { headers: { Authorization: `Bearer ${token}` } },
  )
  return response.data
}
