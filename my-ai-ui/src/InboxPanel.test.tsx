import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { User } from 'firebase/auth'
import { AxiosError, AxiosHeaders } from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import InboxPanel from './InboxPanel'
import * as inbox from './inbox'

vi.mock('firebase/auth', () => ({ getIdToken: vi.fn().mockResolvedValue('token') }))
vi.mock('./inbox', async (importOriginal) => {
  const original = await importOriginal<typeof import('./inbox')>()
  return { ...original, fetchInbox: vi.fn() }
})

const user = {} as User
const managerInbox: inbox.Inbox = {
  role: 'MANAGER',
  total: 2,
  items: [
    {
      type: 'START_DATE_APPROVAL',
      title: '待核准到職日：new@example.com',
      detail: '建議到職日 2026-12-21（週一）',
      action: '在聊天輸入「待核准的到職日」處理',
    },
    {
      type: 'ALERT',
      title: '停滯提醒：林小華｜等待外部安全審查回覆',
      detail: '已停滯約 19 天・基準日 2026-12-09',
      action: '在「🔔 提醒」面板按「確認」',
    },
  ],
}

beforeEach(() => vi.resetAllMocks())

describe('InboxPanel', () => {
  it('lists the items with their type labels, count and what to do next', async () => {
    vi.mocked(inbox.fetchInbox).mockResolvedValue(managerInbox)

    render(<InboxPanel user={user} baseUrl="/api/v1/inbox" />)

    expect(await screen.findByText('待核准到職日：new@example.com')).toBeInTheDocument()
    expect(screen.getByText('到職日核准')).toBeInTheDocument()
    expect(screen.getByText('停滯提醒', { selector: '.inbox-type' })).toBeInTheDocument()
    expect(screen.getByText('共 2 項待辦。')).toBeInTheDocument()
    expect(screen.getByText('在聊天輸入「待核准的到職日」處理')).toBeInTheDocument()
  })

  it('says nothing is waiting when the inbox is empty', async () => {
    vi.mocked(inbox.fetchInbox).mockResolvedValue({ role: 'DEVELOPER', total: 0, items: [] })

    render(<InboxPanel user={user} baseUrl="/api/v1/inbox" />)

    expect(await screen.findByText('目前沒有需要處理的事項。')).toBeInTheDocument()
    expect(screen.queryByRole('list')).not.toBeInTheDocument()
  })

  it('shows an error and recovers when refreshed', async () => {
    const denied = new AxiosError('forbidden', '403', undefined, undefined, {
      status: 403,
      statusText: 'Forbidden',
      headers: {},
      config: { headers: new AxiosHeaders() },
      data: {},
    })
    vi.mocked(inbox.fetchInbox).mockRejectedValueOnce(denied).mockResolvedValueOnce(managerInbox)

    render(<InboxPanel user={user} baseUrl="/api/v1/inbox" />)

    expect(await screen.findByRole('alert')).toHaveTextContent('沒有權限查看待辦中心。')

    await userEvent.click(screen.getByRole('button', { name: '重新整理' }))

    await waitFor(() => expect(screen.getByText('共 2 項待辦。')).toBeInTheDocument())
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
