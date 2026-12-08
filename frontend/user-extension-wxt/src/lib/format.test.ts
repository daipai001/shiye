import { describe, expect, it } from 'vitest';
import { formatCost, formatDate, formatNumber, statusLabel, statusTone } from './format';

describe('format helpers', () => {
  it('formats numbers', () => {
    expect(formatNumber(999)).toBe('999');
    expect(formatNumber(1_500)).toBe('1.5k');
    expect(formatNumber(2_000_000)).toBe('2.0m');
  });

  it('formats cost', () => {
    expect(formatCost()).toBe('¥0.0000');
    expect(formatCost(1.23456)).toBe('¥1.2346');
  });

  it('formats dates', () => {
    expect(formatDate()).toBe('');
    expect(formatDate('not-a-date')).toBe('not-a-date');
    expect(formatDate('2026-12-07T06:05:00')).toContain('2026');
  });

  it('maps status labels and tones', () => {
    expect(statusLabel('RUNNING')).toBe('导入中');
    expect(statusLabel('UNKNOWN')).toBe('UNKNOWN');
    expect(statusTone('READY')).toBe('ok');
    expect(statusTone('FAILED')).toBe('bad');
    expect(statusTone('RUNNING')).toBe('busy');
    expect(statusTone('UNKNOWN')).toBe('');
  });
});
