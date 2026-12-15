import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { User } from 'firebase/auth'
import { AxiosError, AxiosHeaders } from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import AlertPanel from './AlertPanel'
import * as alerts from './alerts'

vi.mock('firebase/auth', () => ({ getIdToken: vi.fn().mockResolvedValue('token') }))
vi.mock('./alerts', async (importOriginal) => {
  const original = await importOriginal<typeof import('./alerts')>()
  return { ...original, fetchAlerts: vi.fn(), acknowledgeAlert: vi.fn(), runAlertCheck: vi.fn() }
})

const user = {} as User
const open = {
  id: 1,
  author: '王小明',
  taskName: '資料清洗',
  message: '',
  stagnantDays: 9,
  asOf: '2026-12-09',
  status: 'OPEN' as const,
  createdAt: '',
  updatedAt: '',
}

beforeEach(() => vi.resetAllMocks())

describe('AlertPanel', () => {
  it('顯示提醒與未確認數量', async () => {
    vi.mocked(alerts.fetchAlerts).mockResolvedValue([open])
    render(<AlertPanel user={user} baseUrl="/alerts" isManager={false} />)

    expect(await screen.findByText(/資料清洗/)).toBeInTheDocument()
    expect(screen.getByText('1 則未確認')).toBeInTheDocument()
  })

  it('員工看不到「立即檢查」，主管看得到', async () => {
    vi.mocked(alerts.fetchAlerts).mockResolvedValue([])
    const { unmount } = render(<AlertPanel user={user} baseUrl="/alerts" isManager={false} />)
    await screen.findByText('目前沒有尚未解除的提醒。')
    expect(screen.queryByRole('button', { name: '立即檢查' })).toBeNull()
    unmount()

    render(<AlertPanel user={user} baseUrl="/alerts" isManager />)
    expect(await screen.findByRole('button', { name: '立即檢查' })).toBeInTheDocument()
  })

  it('按「確認」後該則改為已確認，且不再有確認按鈕', async () => {
    vi.mocked(alerts.fetchAlerts).mockResolvedValue([open])
    vi.mocked(alerts.acknowledgeAlert).mockResolvedValue({ ...open, status: 'ACKNOWLEDGED' })
    render(<AlertPanel user={user} baseUrl="/alerts" isManager={false} />)

    await userEvent.click(await screen.findByRole('button', { name: '確認' }))

    await waitFor(() => expect(screen.getByText(/已確認/)).toBeInTheDocument())
    expect(screen.queryByRole('button', { name: '確認' })).toBeNull()
  })

  it('後端回 403 時顯示沒有權限，而不是空白', async () => {
    const error = new AxiosError('forbidden', '403', undefined, undefined, {
      status: 403,
      statusText: 'Forbidden',
      data: {},
      headers: {},
      config: { headers: new AxiosHeaders() },
    })
    vi.mocked(alerts.fetchAlerts).mockRejectedValue(error)
    render(<AlertPanel user={user} baseUrl="/alerts" isManager={false} />)

    expect(await screen.findByRole('alert')).toHaveTextContent('沒有權限執行這個操作。')
  })
})
