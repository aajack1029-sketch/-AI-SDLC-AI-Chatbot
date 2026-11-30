// 每週進度趨勢（Step 4b）：型別、API 呼叫與圖表計算。
// 數字全部來自後端 /api/v1/analytics/weekly（SQL 計算），前端只負責呈現。
import axios from 'axios'

export interface WeekPoint {
  weekStart: string
  reportCount: number
  taskCount: number
  doneCount: number
  blockedCount: number
  avgProgress: number | null
  completionPercent: number | null
  /** 加權回報量（依優先度與卡關狀態加權後加總；不是績效評分） */
  weightedVolume: number
  weightedAvgProgress: number | null
}

export interface MetricWeights {
  high: number
  medium: number
  low: number
  blockedFactor: number
}

export interface WeekSeries {
  author: string
  weeks: WeekPoint[]
}

export interface WeeklyTrend {
  asOf: string | null
  from: string | null
  weekStarts: string[]
  series: WeekSeries[]
  team: WeekSeries | null
  weights?: MetricWeights
}

export type MetricKey =
  | 'avgProgress'
  | 'completionPercent'
  | 'blockedCount'
  | 'weightedVolume'
  | 'weightedAvgProgress'

export const METRICS: Record<
  MetricKey,
  { label: string; unit: string; fixedMax: number | null }
> = {
  avgProgress: { label: '平均進度', unit: '%', fixedMax: 100 },
  completionPercent: { label: '完成率', unit: '%', fixedMax: 100 },
  blockedCount: { label: '卡關任務數', unit: '項', fixedMax: null },
  weightedVolume: { label: '加權回報量', unit: '點', fixedMax: null },
  weightedAvgProgress: { label: '加權平均進度', unit: '%', fixedMax: 100 },
}

/** 驗證過的分類色（固定順序，顏色跟著「人」走，不會因篩選而重新分配）。 */
export const SERIES_COLORS = [
  '#257de0',
  '#f47230',
  '#00b894',
  '#f2a600',
  '#ee7fac',
  '#008a17',
  '#6a4ce2',
  '#ec4647',
]
export const TEAM_COLOR = '#6b7280'

export function valueOf(point: WeekPoint, metric: MetricKey): number | null {
  return point[metric]
}

/** 依姓名排序後指派顏色，同一個人永遠同一個顏色。 */
export function colorMap(authors: string[]): Record<string, string> {
  const sorted = [...authors].sort((a, b) => a.localeCompare(b, 'zh-Hant'))
  const map: Record<string, string> = {}
  sorted.forEach((author, index) => {
    map[author] = SERIES_COLORS[index % SERIES_COLORS.length]
  })
  return map
}

/** 把一串可能含空值的數字轉成折線的各段（空值會讓線斷開，不用 0 補）。 */
export function lineSegments(
  values: (number | null)[],
  x: (index: number) => number,
  y: (value: number) => number,
): string[] {
  const segments: string[] = []
  let current: string[] = []
  values.forEach((value, index) => {
    if (value === null) {
      if (current.length) segments.push(current.join(' '))
      current = []
      return
    }
    current.push(`${current.length ? 'L' : 'M'}${x(index).toFixed(1)},${y(value).toFixed(1)}`)
  })
  if (current.length) segments.push(current.join(' '))
  return segments
}

/** 卡關數這類沒有固定上限的指標：把上限進位成好看的整數刻度。 */
export function niceMax(max: number): number {
  if (max <= 4) return 4
  const step = max <= 10 ? 2 : max <= 20 ? 5 : 10
  return Math.ceil(max / step) * step
}

/** 把加權係數寫成一行說明文字（顯示在圖表下方）。 */
export function describeWeights(weights: MetricWeights | undefined): string {
  if (!weights) return ''
  const n = (value: number) => String(Number(value.toFixed(2)))
  return `加權回報量＝每項回報的任務依優先度加權（高 ${n(weights.high)}／中 ${n(weights.medium)}／低 ${n(
    weights.low,
  )}），卡關且未完成再乘 ${n(weights.blockedFactor)}，加總而得；係數是暫定值、可調整，不是績效評分。`
}

export function formatWeek(weekStart: string): string {
  return weekStart.slice(5).replace('-', '/')
}

export function formatValue(value: number | null, metric: MetricKey): string {
  if (value === null) return '—'
  const text = Number.isInteger(value) ? String(value) : value.toFixed(1)
  const unit = METRICS[metric].unit
  return `${text}${unit === '%' ? '%' : ` ${unit}`}`
}

export async function fetchWeeklyTrend(
  baseUrl: string,
  token: string,
  weeks: number,
): Promise<WeeklyTrend> {
  const response = await axios.get<WeeklyTrend>(`${baseUrl}/weekly`, {
    headers: { Authorization: `Bearer ${token}` },
    params: { weeks },
  })
  return response.data
}
