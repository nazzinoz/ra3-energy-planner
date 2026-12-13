// Theme.ts: giá trị lưu trong localStorage chỉ nhận sáng hay tối, còn lại là theo hệ thống.
import { describe, expect, it } from 'vitest'
import { parseTheme } from '../src/Theme.ts'

describe('Theme', () => {
  it('parseTheme', () => {
    expect(parseTheme('light')).toBe('light')
    expect(parseTheme('dark')).toBe('dark')
    expect(parseTheme(null)).toBe('system')
    expect(parseTheme('system')).toBe('system')
    expect(parseTheme('blue')).toBe('system')
  })
})
