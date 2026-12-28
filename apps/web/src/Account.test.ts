import { expect, test } from 'vitest'
import { scopesToOffer } from './Account'

test('the instance decides which consents are asked', () => {
  expect(scopesToOffer([], [])).toEqual([])
  expect(scopesToOffer(['rr_recording'], [])).toEqual(['rr_recording'])
  expect(scopesToOffer(['rr_recording'], [{ scope: 'rr_recording' }])).toEqual([])
})

test('a server that does not say asks for all of them', () => {
  expect(scopesToOffer(undefined, [])).toHaveLength(4)
  // Its classifier is not good enough (ADR-0042): not offered, even by a server that asks for it.
  expect(scopesToOffer(['stress_monitoring'], [])).toEqual([])
  expect(scopesToOffer(null, [{ scope: 'raw_signals' }])).not.toContain('raw_signals')
})
