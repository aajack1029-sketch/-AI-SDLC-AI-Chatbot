// 系統監控（審查待辦 12）：型別、API 呼叫與顯示用的小工具。數字全部由後端統計，前端只負責呈現。
import axios from 'axios'

export interface MonitoringLatency {
  p50: number
  p95: number
  max: number
  mean: number
}

export interface IntentStat {
  intent: string
  count: number
  p50Ms: number
  geminiCallsMean: number
}

export interface MonitoringPoint {
  at: string
  intent: string
  status: string
  serverMs: number
}

export interface MonitoringSummary {
  since: string
  capacity: number
  totalRecorded: number
  windowSize: number
  errorRate: number
  latency: MonitoringLatency
  geminiCallsMean: number
  byStatus: Record<string, number>
  byIntent: IntentStat[]
  stagesMeanMs: Record<string, number>
  recent: MonitoringPoint[]
}

export const STAGE_LABEL: Record<string, string> = {
  classify: '意圖分類',
  retrieval: '向量檢索',
  rerank: '文件重排',
  llm_answer: '模型回答',
  other: '其他',
}

export async function fetchMonitoringSummary(
  baseUrl: string,
  token: string,
): Promise<MonitoringSummary> {
  return (
    await axios.get<MonitoringSummary>(`${baseUrl}/summary`, {
      headers: { Authorization: `Bearer ${token}` },
    })
  ).data
}

/** 毫秒顯示：不到 1 秒用毫秒，其餘用秒（一位小數）。 */
export function formatMs(ms: number): string {
  if (!Number.isFinite(ms)) return '—'
  return ms < 1000 ? `${Math.round(ms)} 毫秒` : `${(ms / 1000).toFixed(1)} 秒`
}

export function formatPercent(rate: number): string {
  if (!Number.isFinite(rate)) return '—'
  return `${(rate * 100).toFixed(1)}%`
}

export interface StageShare {
  stage: string
  label: string
  ms: number
  /** 佔所有階段耗時合計的比例（0–1）；沒有任何耗時時為 0 */
  share: number
}

/** 各階段平均耗時與占比，由大到小；占比以階段合計為分母（不含沒有分段資料的時間）。 */
export function stageShares(stagesMeanMs: Record<string, number>): StageShare[] {
  const entries = Object.entries(stagesMeanMs).filter(([, ms]) => Number.isFinite(ms) && ms > 0)
  const total = entries.reduce((sum, [, ms]) => sum + ms, 0)
  return entries
    .map(([stage, ms]) => ({
      stage,
      label: STAGE_LABEL[stage] ?? stage,
      ms,
      share: total > 0 ? ms / total : 0,
    }))
    .sort((a, b) => b.ms - a.ms)
}
