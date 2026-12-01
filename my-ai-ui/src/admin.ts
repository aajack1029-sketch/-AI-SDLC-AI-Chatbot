// 後台使用者管理（Step 5f）：型別與 API 呼叫。所有檢查與寫入都在後端 (/api/v1/admin，只有 ADMIN 角色可用)。
import axios from 'axios'
import type { ActionLogEntry } from './actions'

export type AdminRole = 'DEVELOPER' | 'MANAGER' | 'ADMIN'

export interface AdminUser {
  email: string
  roles: string[]
  disabled: boolean
  createdAt: string | null
  lastSignInAt: string | null
}

export interface CreateUserInput {
  email: string
  password: string
  role: AdminRole
  authorName: string
}

export const ROLE_LABEL: Record<AdminRole, string> = {
  DEVELOPER: '員工（DEVELOPER）',
  MANAGER: '部門主管（MANAGER）',
  ADMIN: '後台管理者（ADMIN）',
}

export const ROLE_OPTIONS: AdminRole[] = ['DEVELOPER', 'MANAGER', 'ADMIN']

const authHeader = (token: string) => ({ headers: { Authorization: `Bearer ${token}` } })

export async function fetchUsers(baseUrl: string, token: string): Promise<AdminUser[]> {
  return (await axios.get<AdminUser[]>(`${baseUrl}/users`, authHeader(token))).data
}

export async function fetchHistory(baseUrl: string, token: string): Promise<ActionLogEntry[]> {
  return (await axios.get<ActionLogEntry[]>(`${baseUrl}/history`, authHeader(token))).data
}

export const ADMIN_ACTION_LABEL: Record<string, string> = {
  ADMIN_USER_CREATE: '建立帳號',
  ADMIN_ROLE_CHANGE: '變更角色',
}

export async function createUser(
  baseUrl: string,
  token: string,
  input: CreateUserInput,
): Promise<AdminUser> {
  const body = {
    email: input.email.trim(),
    password: input.password,
    role: input.role,
    authorName: input.authorName.trim() || null,
  }
  return (await axios.post<AdminUser>(`${baseUrl}/users`, body, authHeader(token))).data
}

export async function changeUserRole(
  baseUrl: string,
  token: string,
  email: string,
  role: AdminRole,
): Promise<AdminUser> {
  return (await axios.post<AdminUser>(`${baseUrl}/users/role`, { email, role }, authHeader(token))).data
}

/** 顯示用：只取 ROLE_LABEL 已知的角色，其他原樣顯示；沒有角色代表還不能使用系統。 */
export function describeRoles(roles: string[]): string {
  if (roles.length === 0) return '（尚未指派角色）'
  return roles.map((role) => ROLE_LABEL[role as AdminRole] ?? role).join('、')
}

export function formatTime(value: string | null): string {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-TW', { hour12: false })
}
