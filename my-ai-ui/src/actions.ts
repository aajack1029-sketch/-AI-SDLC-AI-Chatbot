// 代理人操作（Step 4d）：確認卡片與稽核紀錄的型別與 API 呼叫。
import axios from 'axios'

export interface ActionCardField {
  label: string
  value: string
}

/** 需要使用者確認的動作。按鈕只是把 confirmMessage / cancelMessage 當成聊天訊息送出。 */
export interface ActionCardData {
  type: string
  title: string
  fields: ActionCardField[]
  expiresAt?: string
  confirmLabel: string
  confirmMessage: string
  cancelLabel: string
  cancelMessage: string
}

export type ActionStatus = 'PROPOSED' | 'EXECUTED' | 'CANCELLED' | 'EXPIRED' | 'FAILED'

export interface ActionLogEntry {
  id: number
  actorEmail: string
  actorRole: string
  actionType: string
  summary: string
  status: ActionStatus
  resultRef: string | null
  createdAt: string
  updatedAt: string
}

export const ACTION_STATUS_LABEL: Record<ActionStatus, string> = {
  PROPOSED: '等待確認',
  EXECUTED: '已執行',
  CANCELLED: '已取消',
  EXPIRED: '已逾時',
  FAILED: '失敗',
}

export const ACTION_TYPE_LABEL: Record<string, string> = {
  IT_TICKET: 'IT 工單',
  HANDOVER_ISSUE: '建立交接 Issue',
  ACTION_LOG_SHARE: '分享操作紀錄',
  AUDIT_CLEANUP: '清理操作紀錄',
  ONBOARDING_START_DATE: '核准新人到職日',
  ADMIN_USER_CREATE: '建立帳號',
  ADMIN_ROLE_CHANGE: '變更角色',
}

export interface CleanupRequest {
  id: number
  cutoffAt: string
  recordCount: number
  status: 'PENDING' | 'APPROVED' | 'REJECTED'
  createdAt: string
  decidedAt: string | null
  decidedBy: string | null
  deletedCount: number
}

export interface CleanupStatus {
  pending: CleanupRequest | null
  retentionDays: number
}

export interface ShareStatus {
  shared: boolean
  sharedAt: string | null
  expiresAt: string | null
}

export async function fetchActionLogs(baseUrl: string, token: string): Promise<ActionLogEntry[]> {
  return (await axios.get<ActionLogEntry[]>(baseUrl, { headers: { Authorization: `Bearer ${token}` } })).data
}

const authHeader = (token: string) => ({ headers: { Authorization: `Bearer ${token}` } })

export async function fetchShareStatus(baseUrl: string, token: string): Promise<ShareStatus> {
  return (await axios.get<ShareStatus>(`${baseUrl}/share`, authHeader(token))).data
}

export async function revokeShare(baseUrl: string, token: string): Promise<ShareStatus> {
  return (await axios.post<ShareStatus>(`${baseUrl}/share/revoke`, null, authHeader(token))).data
}

export async function fetchCleanup(baseUrl: string, token: string): Promise<CleanupStatus> {
  return (await axios.get<CleanupStatus>(`${baseUrl}/cleanup`, authHeader(token))).data
}

export async function runCleanupCheck(baseUrl: string, token: string): Promise<CleanupStatus> {
  return (await axios.post<CleanupStatus>(`${baseUrl}/cleanup/run`, null, authHeader(token))).data
}

export async function decideCleanup(
  baseUrl: string,
  token: string,
  id: number,
  decision: 'approve' | 'reject',
): Promise<CleanupRequest> {
  return (await axios.post<CleanupRequest>(`${baseUrl}/cleanup/${id}/${decision}`, null, authHeader(token))).data
}

export function formatLogTime(value: string): string {
  return value.replace('T', ' ').slice(0, 16)
}
