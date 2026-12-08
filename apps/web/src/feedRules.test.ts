import { describe, expect, it } from 'vitest'
import { dayPart, defaultTitle, drawingPath } from './feedRules'

describe('default title', () => {
  it('names the part of the day', () => {
    expect([4, 5, 12, 18, 22].map(dayPart)).toEqual(['Night', 'Morning', 'Afternoon', 'Evening', 'Night'])
  })
  it('uses the local hour of the start', () => {
    expect(defaultTitle('RUN', new Date(2026, 0, 1, 9).toISOString())).toBe('Run · Morning')
  })
})

describe('route drawing', () => {
  it('fits the box and keeps the lines apart', () => {
    const path = drawingPath(
      [
        [
          [0, 0],
          [1, 0],
        ],
        [
          [1, 1],
          [0, 1],
        ],
      ],
      100,
      100,
    )
    expect(path).toBe('M0.0 100.0L100.0 100.0M100.0 0.0L0.0 0.0')
  })
  it('draws nothing without two different points', () => {
    expect(drawingPath([], 100, 100)).toBe('')
    expect(
      drawingPath(
        [
          [
            [1, 1],
            [1, 1],
          ],
        ],
        100,
        100,
      ),
    ).toBe('')
  })
})
