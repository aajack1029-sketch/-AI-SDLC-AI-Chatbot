// 待辦中心（審查待辦 14）：型別與 API 呼叫。清單由後端依角色彙整，前端只負責呈現。
import axios from 'axios'

export type InboxItemType = 'START_DATE_APPROVAL' | 'ALERT' | 'ONBOARDING_STEP'

export interface InboxItem {
  type: InboxItemType
  title: string
  detail: string
  action: string
}

export interface Inbox {
  role: 'MANAGER' | 'DEVELOPER'
  /** 所有待辦的實際數量，可能大於 items 的筆數（每種最多顯示 10 筆） */
  total: number
  items: InboxItem[]
}

export const TYPE_LABEL: Record<InboxItemType, string> = {
  START_DATE_APPROVAL: '到職日核准',
  ALERT: '停滯提醒',
  ONBOARDING_STEP: '新人導引',
}

export async function fetchInbox(baseUrl: string, token: string): Promise<Inbox> {
  return (await axios.get<Inbox>(baseUrl, { headers: { Authorization: `Bearer ${token}` } })).data
}

/** 標題旁的數量說明：沒有待辦、全部顯示，或只顯示一部分。 */
export function describeCount(inbox: Inbox): string {
  if (inbox.total === 0) return '目前沒有需要處理的事項。'
  if (inbox.items.length < inbox.total) {
    return `共 ${inbox.total} 項待辦，這裡列出 ${inbox.items.length} 項。`
  }
  return `共 ${inbox.total} 項待辦。`
}
