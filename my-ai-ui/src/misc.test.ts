import { describe, expect, it } from 'vitest'
import { describeRoles, ROLE_LABEL, formatTime } from './admin'
import { formatLogTime } from './actions'
import { describeRunResult } from './alerts'

describe('describeRoles', () => {
  it('沒有角色時明確標示尚未指派，不假裝有預設角色', () => {
    expect(describeRoles([])).toBe('（尚未指派角色）')
  })

  it('已知角色用中文標籤，未知角色原樣顯示', () => {
    expect(describeRoles(['MANAGER', 'AUDITOR'])).toBe(`${ROLE_LABEL.MANAGER}、AUDITOR`)
  })
})

describe('formatTime / formatLogTime', () => {
  it('空值顯示破折號，無法解析的字串原樣顯示', () => {
    expect(formatTime(null)).toBe('—')
    expect(formatTime('不是日期')).toBe('不是日期')
  })

  it('formatLogTime 取到分鐘', () => {
    expect(formatLogTime('2026-12-15T19:46:03.123')).toBe('2026-12-15 19:46')
  })
})

describe('describeRunResult', () => {
  it('沒有基準日代表沒有日報可分析', () => {
    expect(describeRunResult({ asOf: null, created: 0, resolved: 0, open: 0 })).toBe(
      '沒有可分析的日報資料。',
    )
  })

  it('寫出新增、解除與未解除數量', () => {
    expect(describeRunResult({ asOf: '2026-12-09', created: 2, resolved: 1, open: 3 })).toBe(
      '檢查完成（基準日 2026-12-09）：新增 2 則、解除 1 則、目前未解除共 3 則。',
    )
  })
})
