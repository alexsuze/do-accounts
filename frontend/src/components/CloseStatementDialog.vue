<template>
  <AppDialog :open="open" :title="`結帳 · ${account?.name ?? ''}`" :width="680" no-auto-focus
    description="勾選要放進這張帳單的項目，沒勾的會留到下次結帳。帳單金額在結帳後固定。" @update:open="v => emit('update:open', v)">
    <div class="flex flex-col gap-4">
      <p v-if="loading" class="m-0 text-sm text-muted">讀取中…</p>
      <EmptyState v-else-if="!items.length" title="沒有未結帳的項目" text="這張卡的消費與繳款都已經在帳單裡了。" />
      <template v-else>
        <div class="flex items-center gap-3">
          <label class="flex min-h-11 items-center gap-2 text-sm">
            <input type="checkbox" class="size-[18px] accent-[var(--accent)]" :checked="allChecked" :indeterminate.prop="someChecked" @change="toggleAll">全選
          </label>
          <span class="num ml-auto text-xs text-muted">已選 {{ selected.size }} / {{ items.length }} 筆</span>
        </div>
        <div class="flex max-h-[400px] flex-col gap-3 overflow-y-auto">
          <section v-for="g in groups" :key="g.type" class="flex flex-col gap-1.5">
            <div class="flex items-baseline gap-2">
              <h3 class="lbl m-0">{{ g.label }}</h3>
              <span v-if="g.hint" class="text-xs text-muted">{{ g.hint }}</span>
              <span class="num ml-auto text-xs text-muted">{{ g.items.length }} 筆</span>
            </div>
            <ul class="m-0 flex flex-col rounded-[12px] border border-line p-0">
              <li v-for="i in g.items" :key="i.id" class="list-none border-b border-line last:border-b-0">
                <label class="flex min-h-12 cursor-pointer items-center gap-3 px-3 py-2 hover:bg-panel2">
                  <input type="checkbox" class="size-[18px] shrink-0 accent-[var(--accent)]" :checked="selected.has(i.id)"
                    :aria-label="label(i)" @change="toggle(i.id)">
                  <span class="num w-12 shrink-0 text-xs text-muted">{{ shortDate(i.transaction?.date ?? account.opening_date) }}</span>
                  <span class="flex min-w-0 flex-1 flex-col">
                    <span class="truncate text-sm">{{ i.transaction?.title ?? '初始餘額' }}</span>
                    <span class="truncate text-xs text-muted">{{ meta(i) }}</span>
                  </span>
                  <Amount :value="i.amount" :currency="account.currency" class="text-sm" />
                </label>
              </li>
            </ul>
          </section>
        </div>
        <div class="flex items-baseline justify-between rounded-[12px] bg-panel2 px-4 py-3">
          <span class="lbl">本期應繳</span>
          <span class="num text-xl font-semibold">{{ formatAmount(owed, account.currency, { symbol: true }) }}</span>
        </div>
        <div class="grid gap-3 sm:grid-cols-2">
          <DateField v-model="dueDate" label="繳款期限（選填）" :hint="account?.credit?.due_day ? `依繳款日 ${account.credit.due_day} 號帶入，可修改` : ''" />
          <TextField v-model="note" label="備註（選填）" :maxlength="200" placeholder="例如：11 月帳單" />
        </div>
      </template>
    </div>
    <template #footer>
      <AppButton variant="ghost" class="ml-auto" @click="emit('update:open', false)">取消</AppButton>
      <AppButton :disabled="!selected.size" :loading="saving" @click="save">結帳</AppButton>
    </template>
  </AppDialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import Amount from './ui/Amount.vue'
import AppButton from './ui/AppButton.vue'
import AppDialog from './ui/AppDialog.vue'
import DateField from './ui/DateField.vue'
import EmptyState from './ui/EmptyState.vue'
import TextField from './ui/TextField.vue'
import api from '../services/api'
import { useCategoriesStore } from '../stores/categories'
import { useAccountsStore } from '../stores/accounts'
import { toast } from '../stores/toast'
import { shortDate, today } from '../utils/date'
import { formatAmount } from '../utils/money'
import { ITEM_GROUPS, nextDueDate, owedOf } from '../utils/statement'

// 信用卡手動結帳（SD 4.12）：列出未結帳的交易，預設全選，可取消勾選留到下次
const props = defineProps({ open: Boolean, account: { type: Object, default: null } })
const emit = defineEmits(['update:open', 'created'])
const categories = useCategoriesStore()
const accounts = useAccountsStore()

const items = ref([])
const selected = ref(new Set())
const dueDate = ref('')
const note = ref('')
const loading = ref(false)
const saving = ref(false)

const owed = computed(() => owedOf(items.value, selected.value))
const groups = computed(() => ITEM_GROUPS.map(g => ({ ...g, items: items.value.filter(i => i.type === g.type) })).filter(g => g.items.length))
const allChecked = computed(() => items.value.length > 0 && selected.value.size === items.value.length)
const someChecked = computed(() => selected.value.size > 0 && !allChecked.value)

watch(() => props.open, async (v) => {
  if (!v || !props.account) return
  loading.value = true
  items.value = []
  note.value = ''
  dueDate.value = nextDueDate(props.account.credit?.due_day, today())
  try {
    const { data } = await api.get(`/accounts/${props.account.id}/statements/unbilled`)
    items.value = data.items
    selected.value = new Set(data.items.map(i => i.id))
  } finally {
    loading.value = false
  }
})

function toggle (id) {
  const s = new Set(selected.value)
  s.has(id) ? s.delete(id) : s.add(id)
  selected.value = s
}
function toggleAll () {
  selected.value = allChecked.value ? new Set() : new Set(items.value.map(i => i.id))
}

function label (i) {
  return i.transaction ? `${i.transaction.date} ${i.transaction.title}` : `期初欠款 ${props.account.opening_date}`
}

function meta (i) {
  const t = i.transaction
  if (!t) return `開戶日期 ${props.account.opening_date}`
  if (t.kind === 'transfer') {
    const other = t.entries.find(e => e.account_id !== props.account.id && e.role !== 'fee')
    const name = accounts.byId(other?.account_id)?.name ?? '?'
    return i.type === 'payment' ? `繳款 ← ${name}` : `轉帳 → ${name}`
  }
  return [t.kind === 'income' ? '退款／收入' : '', categories.path(t.category_id)].filter(Boolean).join(' · ')
}

async function save () {
  if (saving.value || !selected.value.size) return
  saving.value = true
  try {
    // 依畫面順序送出
    const ids = items.value.map(i => i.id).filter(id => selected.value.has(id))
    const { data } = await api.post(`/accounts/${props.account.id}/statements`, { transaction_ids: ids, due_date: dueDate.value || null, note: note.value })
    toast.success(`已結帳，本期應繳 ${formatAmount(data.amount, props.account.currency, { symbol: true })}`)
    emit('created', data)
    emit('update:open', false)
  } finally {
    saving.value = false
  }
}
</script>
