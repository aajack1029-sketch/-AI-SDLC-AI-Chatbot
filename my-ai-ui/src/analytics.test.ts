import { describe, expect, it } from 'vitest'
import {
  SERIES_COLORS,
  colorMap,
  describeWeights,
  formatValue,
  formatWeek,
  lineSegments,
  niceMax,
} from './analytics'

describe('colorMap', () => {
  it('同一個人不論傳入順序都拿到同一個顏色', () => {
    const a = colorMap(['王小明', '李小美', '陳大明'])
    const b = colorMap(['陳大明', '王小明', '李小美'])
    expect(a).toEqual(b)
  })

  it('人數超過色票時循環使用，不會拿到 undefined', () => {
    const authors = Array.from({ length: SERIES_COLORS.length + 2 }, (_, i) => `人${i}`)
    const map = colorMap(authors)
    expect(Object.values(map).every((color) => typeof color === 'string')).toBe(true)
  })
})

describe('lineSegments', () => {
  const x = (i: number) => i * 10
  const y = (v: number) => 100 - v

  it('連續的值畫成一段折線', () => {
    expect(lineSegments([10, 20, 30], x, y)).toEqual(['M0.0,90.0 L10.0,80.0 L20.0,70.0'])
  })

  it('空值讓線斷開，不用 0 補', () => {
    expect(lineSegments([10, null, 30, 40], x, y)).toEqual(['M0.0,90.0', 'M20.0,70.0 L30.0,60.0'])
  })

  it('全部是空值時沒有線段', () => {
    expect(lineSegments([null, null], x, y)).toEqual([])
  })
})

describe('niceMax', () => {
  it.each([
    [0, 4],
    [4, 4],
    [5, 6],
    [10, 10],
    [11, 15],
    [21, 30],
  ])('niceMax(%i) = %i', (input, expected) => {
    expect(niceMax(input)).toBe(expected)
  })
})

describe('格式化', () => {
  it('formatWeek 只留月/日', () => {
    expect(formatWeek('2026-11-09')).toBe('11/09')
  })

  it('formatValue：空值顯示破折號，整數不帶小數，小數取一位', () => {
    expect(formatValue(null, 'blockedCount')).toBe('—')
    expect(formatValue(3, 'blockedCount')).toBe('3 項')
    expect(formatValue(2.345, 'weightedVolume')).toBe('2.3 點')
    expect(formatValue(80, 'completionPercent')).toBe('80%')
  })

  it('describeWeights 沒有係數時回傳空字串，有係數時寫明不是績效評分', () => {
    expect(describeWeights(undefined)).toBe('')
    const text = describeWeights({ high: 1.5, medium: 1, low: 0.7, blockedFactor: 1.2 })
    expect(text).toContain('高 1.5')
    expect(text).toContain('低 0.7')
    expect(text).toContain('不是績效評分')
  })
})
