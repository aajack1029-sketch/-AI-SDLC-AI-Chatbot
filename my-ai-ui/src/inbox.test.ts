import { describe, expect, it } from 'vitest'
import { describeCount, type Inbox } from './inbox'

const item = { type: 'ALERT' as const, title: 't', detail: 'd', action: 'a' }

describe('describeCount', () => {
  it('says nothing is waiting when the inbox is empty', () => {
    const inbox: Inbox = { role: 'MANAGER', total: 0, items: [] }
    expect(describeCount(inbox)).toBe('目前沒有需要處理的事項。')
  })

  it('reports the full count when everything is shown', () => {
    const inbox: Inbox = { role: 'DEVELOPER', total: 2, items: [item, item] }
    expect(describeCount(inbox)).toBe('共 2 項待辦。')
  })

  it('tells the user when only part of the list is shown', () => {
    const inbox: Inbox = { role: 'MANAGER', total: 37, items: Array(20).fill(item) }
    expect(describeCount(inbox)).toBe('共 37 項待辦，這裡列出 20 項。')
  })
})
