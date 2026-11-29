// 停滯提醒（Step 4c）：型別與 API 呼叫。偵測與狀態都在後端，前端只負責呈現與「確認」。
import axios from 'axios'

export type AlertStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED'

export interface Alert {
  id: number
  author: string
  taskName: string
  message: string
  stagnantDays: number
  asOf: string
  status: AlertStatus
  createdAt: string
  updatedAt: string
}

export interface RunResult {
  asOf: string | null
  created: number
  resolved: number
  open: number
}

export const STATUS_LABEL: Record<AlertStatus, string> = {
  OPEN: '未確認',
  ACKNOWLEDGED: '已確認',
  RESOLVED: '已解除',
}

const authHeader = (token: string) => ({ headers: { Authorization: `Bearer ${token}` } })

export async function fetchAlerts(baseUrl: string, token: string): Promise<Alert[]> {
  return (await axios.get<Alert[]>(baseUrl, authHeader(token))).data
}

export async function acknowledgeAlert(baseUrl: string, token: string, id: number): Promise<Alert> {
  return (await axios.post<Alert>(`${baseUrl}/${id}/ack`, null, authHeader(token))).data
}

export async function runAlertCheck(baseUrl: string, token: string): Promise<RunResult> {
  return (await axios.post<RunResult>(`${baseUrl}/run`, null, authHeader(token))).data
}

export function describeRunResult(result: RunResult): string {
  if (!result.asOf) return '沒有可分析的日報資料。'
  return `檢查完成（基準日 ${result.asOf}）：新增 ${result.created} 則、解除 ${result.resolved} 則、目前未解除共 ${result.open} 則。`
}
