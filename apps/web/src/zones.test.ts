import { describe, expect, test } from 'vitest'
import { DEFAULT_RADIUS_M, MAX_ZONES, trackStart, zoneProblem } from './zones'

const home = { latitude: 45.4, longitude: 9.1, radiusM: DEFAULT_RADIUS_M, label: 'Home' }

describe('zoneProblem', () => {
  test('accepts a zone inside the limits', () => {
    expect(zoneProblem([], home)).toBeNull()
    expect(zoneProblem([], { ...home, radiusM: 50 })).toBeNull()
    expect(zoneProblem([], { ...home, radiusM: 2000 })).toBeNull()
  })

  test('refuses the eleventh zone, a radius out of range, a long label and a place off the globe', () => {
    expect(zoneProblem(Array(MAX_ZONES).fill(home), home)).toBe('full')
    expect(zoneProblem([], { ...home, radiusM: 49 })).toBe('radius')
    expect(zoneProblem([], { ...home, radiusM: 2001 })).toBe('radius')
    expect(zoneProblem([], { ...home, radiusM: 100.5 })).toBe('radius')
    expect(zoneProblem([], { ...home, label: 'x'.repeat(41) })).toBe('label')
    expect(zoneProblem([], { ...home, latitude: 91 })).toBe('place')
    expect(zoneProblem([], { ...home, longitude: Number.NaN })).toBe('place')
  })
})

describe('trackStart', () => {
  test('is the first valid point, skipping a bad one', () => {
    expect(
      trackStart([
        [
          [200, 45],
          [9.1, 45.4],
        ],
        [[9.3, 45.6]],
      ]),
    ).toEqual({ latitude: 45.4, longitude: 9.1 })
  })

  test('is null when there is no point', () => {
    expect(trackStart(null)).toBeNull()
    expect(trackStart([[]])).toBeNull()
  })
})
