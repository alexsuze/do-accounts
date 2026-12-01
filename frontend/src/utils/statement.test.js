import { test } from 'node:test'
import assert from 'node:assert/strict'
import { daysUntil, nextDueDate, owedOf } from './statement.js'

const item = (id, amount) => ({ transaction: { id }, amount })

test('owedOf：消費為負、退款為正，應繳為合計的相反數', () => {
  const items = [item('a', '-500'), item('b', '-300.5'), item('c', '100')]
  assert.equal(owedOf(items, new Set(['a', 'b', 'c'])), '700.5')
  assert.equal(owedOf(items, new Set(['a'])), '500')
  assert.equal(owedOf(items, new Set()), '0')
})

test('nextDueDate：本月還沒到就用本月，過了用下個月，小月用月底', () => {
  assert.equal(nextDueDate(15, '2026-11-30'), '2026-12-15')
  assert.equal(nextDueDate(15, '2026-11-10'), '2026-11-15')
  assert.equal(nextDueDate(15, '2026-11-15'), '2026-11-15')
  assert.equal(nextDueDate(31, '2027-02-10'), '2027-02-28')
  assert.equal(nextDueDate(5, '2026-12-20'), '2027-01-05')
  assert.equal(nextDueDate(null, '2026-11-30'), '')
})

test('daysUntil', () => {
  assert.equal(daysUntil('2026-12-15', '2026-12-01'), 14)
  assert.equal(daysUntil('2026-11-30', '2026-12-01'), -1)
  assert.equal(daysUntil('', '2026-12-01'), null)
})
