import { describe, expect, it } from 'vitest'
import { formatMs, formatPercent, stageShares } from './monitoring'

describe('monitoring helpers', () => {
  it('formats milliseconds and seconds', () => {
    expect(formatMs(850)).toBe('850 毫秒')
    expect(formatMs(2140)).toBe('2.1 秒')
    expect(formatMs(Number.NaN)).toBe('—')
  })

  it('formats rates as percentages', () => {
    expect(formatPercent(0.1)).toBe('10.0%')
    expect(formatPercent(0)).toBe('0.0%')
    expect(formatPercent(Number.NaN)).toBe('—')
  })

  it('computes stage shares from largest to smallest and ignores empty stages', () => {
    const shares = stageShares({ classify: 1000, llm_answer: 3000, retrieval: 0, custom: 1000 })

    expect(shares.map((item) => item.stage)).toEqual(['llm_answer', 'classify', 'custom'])
    expect(shares[0].label).toBe('模型回答')
    expect(shares[0].share).toBeCloseTo(0.6)
    expect(shares[2].label).toBe('custom')
    expect(shares.reduce((sum, item) => sum + item.share, 0)).toBeCloseTo(1)
  })

  it('returns no shares when nothing was measured', () => {
    expect(stageShares({})).toEqual([])
    expect(stageShares({ classify: 0 })).toEqual([])
  })
})
