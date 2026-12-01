// 信用卡帳單（SD 4.12）：結帳視窗的合計、繳款期限預設值、狀態標籤
import Decimal from 'decimal.js-light'
import { monthRange, shiftMonth } from './date.js'

export const STATUS = {
  unpaid: { label: '未繳', tone: 'exp' },
  partial: { label: '部分繳', tone: 'warn' },
  paid: { label: '已繳清', tone: 'inc' }
}

/** 結帳項目的分區（後端 Item.type） */
export const ITEM_GROUPS = [
  { type: 'opening', label: '期初欠款', hint: '開始記帳前就欠的金額（帳戶初始餘額），只會進一張帳單' },
  { type: 'spending', label: '消費與退款', hint: '' },
  { type: 'payment', label: '沒指定帳單的繳款', hint: '之前轉進這張卡、沒有選帳單的繳款，當作前期已繳從應繳扣除' }
]

/**
 * 勾選項目的應繳合計（字串）。amount 是對信用卡的影響：欠款、消費為負，退款、繳款為正，應繳 = −合計。
 */
export function owedOf (items, selected) {
  const sum = items.filter(i => selected.has(i.id))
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

/**
 * 總覽信用卡列顯示的金額：餘額扣掉已出帳未繳（只剩還沒結帳的欠款）。例：餘額 −71,678、已出帳未繳 71,178 → −500
 */
export function unbilledBalance (balance, outstanding) {
  return new Decimal(balance ?? 0).plus(new Decimal(outstanding ?? 0)).toString()
}
