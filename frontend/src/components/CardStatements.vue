<template>
  <AppCard :padded="false" class="overflow-hidden">
    <div class="flex flex-wrap items-center gap-3 border-b border-line px-5 py-3.5">
      <h2 class="m-0 mr-auto font-head text-base font-semibold">帳單</h2>
      <AppButton v-if="!account.archived_at" size="sm" @click="closing = true"><ReceiptText :size="16" aria-hidden="true" />結帳</AppButton>
    </div>
    <EmptyState v-if="loaded && !list.length" title="還沒有帳單" text="按「結帳」把目前的欠款與消費整理成一張帳單，之後轉帳時可以選擇繳哪一張。" :icon="ReceiptText" />
    <ul v-else class="m-0 p-0">
      <li v-for="s in list" :key="s.id" class="list-none border-b border-line last:border-b-0">
        <div class="flex flex-wrap items-center gap-x-4 gap-y-2 px-5 py-3">
          <button type="button" class="flex min-h-11 min-w-0 flex-1 items-center gap-3 text-left text-text" :aria-expanded="open === s.id" @click="toggle(s)">
            <ChevronRight :size="16" class="shrink-0 text-muted transition-transform" :class="open === s.id && 'rotate-90'" aria-hidden="true" />
            <span class="flex min-w-0 flex-col gap-0.5">
              <span class="flex flex-wrap items-center gap-2 text-sm font-medium">
                <span class="num">{{ s.closed_on }} 結帳</span>
                <Badge :tone="STATUS[s.status].tone">{{ STATUS[s.status].label }}</Badge>
                <span v-if="s.note" class="truncate text-xs font-normal text-muted">{{ s.note }}</span>
              </span>
              <span class="num text-xs text-muted">{{ s.count }} 筆 · {{ shortDate(s.period_from) }}–{{ shortDate(s.period_to) }}<template v-if="s.due_date"> · 繳款期限 {{ s.due_date }}<span v-if="dueText(s)" :class="dueTone(s)"> {{ dueText(s) }}</span></template></span>
            </span>
          </button>
          <div class="num flex flex-col items-end text-right">
            <span class="text-[15px] font-semibold">{{ formatAmount(s.amount, s.currency) }}</span>
            <span v-if="s.status === 'partial'" class="text-xs text-warn">剩 {{ formatAmount(s.remaining, s.currency) }}</span>
            <span v-else-if="s.status === 'paid'" class="text-xs text-muted">已繳 {{ formatAmount(s.paid, s.currency) }}</span>
          </div>
          <AppButton v-if="s.status !== 'paid' && !account.archived_at" size="sm" variant="ghost" @click="pay(s)"><Banknote :size="16" aria-hidden="true" />繳費</AppButton>
        </div>
        <div v-if="open === s.id" class="border-t border-line bg-panel2 px-5 py-3">
          <p v-if="!detail" class="m-0 text-sm text-muted">讀取中…</p>
          <template v-else>
            <h3 class="lbl m-0 mb-1">帳單內容</h3>
            <ul class="m-0 p-0">
              <li v-for="i in detail.items" :key="i.id" class="flex min-h-10 list-none items-center gap-3 text-sm">
                <span class="num w-12 shrink-0 text-xs text-muted">{{ shortDate(i.transaction?.date ?? account.opening_date) }}</span>
                <button v-if="i.transaction" type="button" class="min-w-0 flex-1 truncate text-left text-text" @click="ui.openTx({ transaction: i.transaction })">
                  {{ i.transaction.title }}<span v-if="i.type === 'payment'" class="text-xs text-muted"> · 前期已繳</span>
                </button>
                <span v-else class="min-w-0 flex-1 truncate">期初欠款<span class="text-xs text-muted"> · 初始餘額</span></span>
                <Amount :value="i.amount" :currency="s.currency" />
              </li>
            </ul>
            <p v-if="detail.items.filter(i => i.transaction).length < s.count" class="m-0 mt-1 text-xs text-muted">有 {{ s.count - detail.items.filter(i => i.transaction).length }} 筆交易已被刪除，帳單金額仍以結帳時為準。</p>
            <h3 class="lbl m-0 mt-3 mb-1">繳費紀錄</h3>
            <p v-if="!detail.payments.length" class="m-0 text-sm text-muted">還沒有繳費。</p>
            <ul v-else class="m-0 p-0">
              <li v-for="p in detail.payments" :key="p.id" class="flex min-h-10 list-none items-center gap-3 text-sm">
                <span class="num w-12 shrink-0 text-xs text-muted">{{ shortDate(p.date) }}</span>
                <button type="button" class="min-w-0 flex-1 truncate text-left text-text" @click="ui.openTx({ transaction: p })">{{ payFrom(p) }}</button>
                <Amount :value="paidIn(p)" :currency="s.currency" kind="income" />
              </li>
            </ul>
            <div v-if="!detail.payments.length" class="mt-3 flex justify-end">
              <AppButton size="sm" variant="danger" @click="removing = s"><Trash2 :size="16" aria-hidden="true" />刪除帳單</AppButton>
            </div>
          </template>
        </div>
      </li>
    </ul>
  </AppCard>

  <CloseStatementDialog v-model:open="closing" :account="account" @created="load" />
  <ConfirmDialog :open="!!removing" danger title="刪除這張帳單？" description="帳單裡的交易會回到未結帳，下次結帳時可以重新選擇。交易本身不會被刪除。"
    confirm-text="刪除" @update:open="v => !v && (removing = null)" @confirm="remove" />
</template>

<script setup>
import { onMounted, ref, watch } from 'vue'
import { Banknote, ChevronRight, ReceiptText, Trash2 } from 'lucide-vue-next'
import CloseStatementDialog from './CloseStatementDialog.vue'
import Amount from './ui/Amount.vue'
import AppButton from './ui/AppButton.vue'
import AppCard from './ui/AppCard.vue'
import Badge from './ui/Badge.vue'
import ConfirmDialog from './ui/ConfirmDialog.vue'
import EmptyState from './ui/EmptyState.vue'
import api from '../services/api'
import { useAccountsStore } from '../stores/accounts'
import { useUiStore } from '../stores/ui'
import { toast } from '../stores/toast'
import { shortDate, today } from '../utils/date'
import { formatAmount } from '../utils/money'
import { daysUntil, STATUS } from '../utils/statement'

// 信用卡帳單（SD 4.12）：結帳、帳單明細、繳費（開一筆帶好資料的轉帳）
const props = defineProps({ account: { type: Object, required: true } })
const ui = useUiStore()
const accounts = useAccountsStore()
const list = ref([])
const loaded = ref(false)
const open = ref(null)
const detail = ref(null)
const closing = ref(false)
const removing = ref(null)

async function load () {
  const { data } = await api.get(`/accounts/${props.account.id}/statements`)
  list.value = data
  loaded.value = true
  if (open.value) await loadDetail(open.value)
}

async function loadDetail (id) {
  detail.value = null
  const { data } = await api.get(`/accounts/${props.account.id}/statements/${id}`)
  if (open.value === id) detail.value = data
}

function toggle (s) {
  if (open.value === s.id) { open.value = null; return }
  open.value = s.id
  loadDetail(s.id)
}

function pay (s) {
  // 預設從第一個銀行／現金／電子支付帳戶扣款，可在視窗裡改
  const from = accounts.active.find(a => a.id !== props.account.id && ['bank', 'cash', 'e_wallet'].includes(a.kind))
  const preset = { kind: 'transfer', to_account_id: props.account.id, amount: String(s.remaining), title: '繳卡費', statement_id: s.id }
  if (from) preset.account_id = from.id
  ui.openTx({ preset })
}

const dueText = (s) => {
  if (s.status === 'paid') return ''
  const n = daysUntil(s.due_date, today())
  if (n == null) return ''
  return n < 0 ? `（已逾期 ${-n} 天）` : n === 0 ? '（今天）' : `（剩 ${n} 天）`
}
const dueTone = (s) => daysUntil(s.due_date, today()) < 0 ? 'text-exp' : daysUntil(s.due_date, today()) <= 3 ? 'text-warn' : ''

const payFrom = (p) => {
  const out = p.entries.find(e => e.role === 'transfer_out')
  return `${accounts.byId(out?.account_id)?.name ?? '?'} → ${props.account.name}`
}
const paidIn = (p) => p.entries.find(e => e.role === 'transfer_in' && e.account_id === props.account.id)?.amount

async function remove () {
  const s = removing.value
  removing.value = null
  await api.delete(`/accounts/${props.account.id}/statements/${s.id}`)
  toast.success('已刪除帳單')
  if (open.value === s.id) open.value = null
  await load()
}

onMounted(load)
watch(() => props.account.id, load)
watch(() => ui.ledgerVersion, load)
</script>
