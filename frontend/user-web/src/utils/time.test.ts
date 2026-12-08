import { describe, expect, it } from 'vitest'
import { formatUtcTime } from './time'

describe('formatUtcTime', () => {
  it('renders a placeholder for empty values', () => {
    expect(formatUtcTime()).toBe('-')
    expect(formatUtcTime(null)).toBe('-')
  })

  it('keeps unparseable values readable', () => {
    expect(formatUtcTime('not-a-date')).toBe('not-a-date')
  })

  it('formats UTC timestamps for display', () => {
    expect(formatUtcTime('2026-12-07T06:05:00')).toContain('2026')
    expect(formatUtcTime('2026-12-07T06:05:00Z')).toContain('2026')
  })
})
