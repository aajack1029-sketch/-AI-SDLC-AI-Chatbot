import { describe, expect, it } from 'vitest'
import { donutSegments, STATUS_ORDER } from './handover'

describe('donutSegments', () => {
  it('回傳空陣列：沒有任何任務時不畫圖', () => {
    expect(donutSegments({}, 100)).toEqual([])
    expect(donutSegments({ DONE: 0, BLOCKED: 0 }, 100)).toEqual([])
  })

  it('略過數量為 0 的狀態，並照固定順序排列', () => {
    const segments = donutSegments({ BLOCKED: 1, DONE: 3 }, 100)
    expect(segments.map((s) => s.status)).toEqual(
      STATUS_ORDER.filter((status) => status === 'DONE' || status === 'BLOCKED'),
    )
  })

  it('各段弧長加總等於圓周，且每一段接在前一段後面', () => {
    const segments = donutSegments({ DONE: 1, IN_PROGRESS: 2, BLOCKED: 1 }, 200)
    const total = segments.reduce((sum, s) => sum + s.dash[0], 0)
    expect(total).toBeCloseTo(200)
    expect(segments[0].offset).toBeCloseTo(0)
    expect(segments[1].offset).toBeCloseTo(-segments[0].dash[0])
    expect(segments[2].offset).toBeCloseTo(-(segments[0].dash[0] + segments[1].dash[0]))
    expect(segments.map((s) => s.fraction)).toEqual([0.25, 0.5, 0.25])
  })
})
