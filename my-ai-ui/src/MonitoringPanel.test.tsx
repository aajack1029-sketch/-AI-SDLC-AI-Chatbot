import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { User } from 'firebase/auth'
import { AxiosError, AxiosHeaders } from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import MonitoringPanel from './MonitoringPanel'
import * as monitoring from './monitoring'

vi.mock('firebase/auth', () => ({ getIdToken: vi.fn().mockResolvedValue('token') }))
vi.mock('./monitoring', async (importOriginal) => {
  const original = await importOriginal<typeof import('./monitoring')>()
  return { ...original, fetchMonitoringSummary: vi.fn() }
})

const user = {} as User
const summary: monitoring.MonitoringSummary = {
  since: '2026-12-16T00:00:00Z',
  capacity: 500,
  totalRecorded: 12,
  windowSize: 10,
  errorRate: 0.1,
  latency: { p50: 2140, p95: 12570, max: 24240, mean: 4000 },
  geminiCallsMean: 1.65,
  byStatus: { SUCCESS: 9, ERROR: 1 },
  byIntent: [{ intent: 'DAILY_STATUS', count: 6, p50Ms: 2640, geminiCallsMean: 2.06 }],
  stagesMeanMs: { classify: 1000, llm_answer: 3000 },
  recent: [],
}

beforeEach(() => vi.resetAllMocks())

describe('MonitoringPanel', () => {
  it('shows the latency tiles, intent table and stage shares', async () => {
    vi.mocked(monitoring.fetchMonitoringSummary).mockResolvedValue(summary)

    render(<MonitoringPanel user={user} baseUrl="/api/v1/monitoring" />)

    expect(await screen.findByText('2.1 秒')).toBeInTheDocument()
    expect(screen.getByText('12.6 秒')).toBeInTheDocument()
    expect(screen.getByText('10.0%')).toBeInTheDocument()
    expect(screen.getByText('DAILY_STATUS')).toBeInTheDocument()
    expect(screen.getByText('模型回答')).toBeInTheDocument()
    expect(screen.getByText(/SUCCESS 9・ERROR 1/)).toBeInTheDocument()
  })

  it('tells the manager when nothing has been recorded yet', async () => {
    vi.mocked(monitoring.fetchMonitoringSummary).mockResolvedValue({
      ...summary,
      windowSize: 0,
      totalRecorded: 0,
      byIntent: [],
    })

    render(<MonitoringPanel user={user} baseUrl="/api/v1/monitoring" />)

    expect(await screen.findByText(/還沒有可統計的請求/)).toBeInTheDocument()
  })

  it('explains a 403 and reloads when the refresh button is pressed', async () => {
    const denied = new AxiosError('forbidden', '403', undefined, undefined, {
      status: 403,
      statusText: 'Forbidden',
      headers: {},
      config: { headers: new AxiosHeaders() },
      data: {},
    })
    vi.mocked(monitoring.fetchMonitoringSummary)
      .mockRejectedValueOnce(denied)
      .mockResolvedValueOnce(summary)

    render(<MonitoringPanel user={user} baseUrl="/api/v1/monitoring" />)

    expect(await screen.findByRole('alert')).toHaveTextContent('只有主管可以查看系統監控。')

    await userEvent.click(screen.getByRole('button', { name: '重新整理' }))

    await waitFor(() => expect(screen.getByText('2.1 秒')).toBeInTheDocument())
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
