// 信用卡帳單（SD 4.12）：結帳視窗的合計、繳款期限預設值、狀態標籤
import Decimal from 'decimal.js-light'
import { monthRange, shiftMonth } from './date.js'

export const STATUS = {
  unpaid: { label: '未繳', tone: 'exp' },
  partial: { label: '部分繳', tone: 'warn' },
  paid: { label: '已繳清', tone: 'inc' }
}

/**
 * 勾選交易的應繳合計（字串）。amount 是交易對信用卡的影響：消費為負、退款為正，應繳 = −合計。
 */
export function owedOf (items, selected) {
  const sum = items.filter(i => selected.has(i.transaction.id))
    .reduce((s, i) => s.plus(new Decimal(i.amount)), new Decimal(0))
  return sum.neg().toString()
}

/**
 * 繳款期限的預設值：今天之後（含今天）最近的繳款日；繳款日大於該月天數時用月底。沒設定繳款日時回空字串。
 * @param {number|null} dueDay 1～31
 * @param {string} todayStr YYYY-MM-DD
 */
export function nextDueDate (dueDay, todayStr) {
  if (!dueDay) return ''
  const ym = todayStr.slice(0, 7)
  for (const m of [ym, shiftMonth(ym, 1)]) {
    const last = Number(monthRange(m).to.slice(8))
    const d = `${m}-${String(Math.min(dueDay, last)).padStart(2, '0')}`
    if (d >= todayStr) return d
  }
  return ''
}

/** 距離繳款期限的天數（負數表示已逾期） */
export function daysUntil (date, todayStr) {
  if (!date) return null
  const t = (s) => Date.UTC(...s.split('-').map((v, i) => i === 1 ? Number(v) - 1 : Number(v)))
  return Math.round((t(date) - t(todayStr)) / 86400000)
}
