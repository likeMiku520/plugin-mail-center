<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, errorMessage, type Contact, type ContactBook, type ContactGroup } from '../api'

const router = useRouter()

const version = __APP_VERSION__

const book = ref<ContactBook>({ groups: [], total: 0 })
const loading = ref(false)
const error = ref('')
const notice = ref('')

const activeTab = ref('all')

const tabs = computed(() => {
  const list = [
    { key: 'all', name: '全部邮箱', count: book.value.total, system: true, removable: false },
  ]
  for (const group of book.value.groups) {
    list.push({
      key: group.key,
      name: group.name,
      count: group.contacts.length,
      system: group.system,
      removable: !group.system,
    })
  }
  return list
})

const activeGroup = computed<ContactGroup | null>(
  () => book.value.groups.find((group) => group.key === activeTab.value) || null
)

const visibleContacts = computed<Contact[]>(() => {
  if (activeTab.value === 'all') {
    return book.value.groups.flatMap((group) => group.contacts)
  }
  return activeGroup.value ? activeGroup.value.contacts : []
})

const removableGroup = computed(() =>
  activeGroup.value && !activeGroup.value.system ? activeGroup.value : null
)

const groupOptions = computed(() =>
  book.value.groups.map((group) => ({ key: group.key, name: group.name }))
)

const selectableGroups = computed(() =>
  groupOptions.value.filter((group) => group.key !== 'unsorted')
)

const addGroupOpen = ref(false)
const addGroupName = ref('')
const addGroupError = ref('')

const addMailOpen = ref(false)
const addMail = ref({ email: '', name: '', groupKey: '' })
const addMailError = ref('')

const removing = ref<{ email: string; name: string } | null>(null)
const removeError = ref('')

const deletingGroup = ref<ContactGroup | null>(null)
const groupError = ref('')

const movingEmail = ref('')

async function reload() {
  loading.value = true
  error.value = ''
  try {
    book.value = await api.contacts()
    if (activeTab.value !== 'all' && !book.value.groups.some((g) => g.key === activeTab.value)) {
      activeTab.value = 'all'
    }
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}

function openAddMail() {
  addMail.value = {
    email: '',
    name: '',
    groupKey: activeGroup.value && !activeGroup.value.system ? activeGroup.value.key : '',
  }
  addMailError.value = ''
  addMailOpen.value = true
}

async function submitAddMail() {
  addMailError.value = ''
  if (!addMail.value.email.trim()) {
    addMailError.value = '请填写邮箱地址'
    return
  }
  try {
    await api.addContact({
      email: addMail.value.email.trim(),
      name: addMail.value.name.trim(),
      groupKey: addMail.value.groupKey || undefined,
    })
    addMailOpen.value = false
    notice.value = '已添加到全站邮箱'
    await reload()
  } catch (e) {
    addMailError.value = errorMessage(e)
  }
}

async function submitAddGroup() {
  addGroupError.value = ''
  if (!addGroupName.value.trim()) {
    addGroupError.value = '请填写分类名称'
    return
  }
  try {
    book.value = await api.addContactGroup(addGroupName.value.trim())
    const created = book.value.groups.find(
      (group) => group.name === addGroupName.value.trim()
    )
    if (created) {
      activeTab.value = created.key
    }
    addGroupOpen.value = false
    addGroupName.value = ''
    notice.value = '分类已创建'
  } catch (e) {
    addGroupError.value = errorMessage(e)
  }
}

async function confirmDeleteGroup() {
  if (!deletingGroup.value) return
  groupError.value = ''
  try {
    const key = deletingGroup.value.key
    book.value = await api.deleteContactGroup(key)
    activeTab.value = 'all'
    notice.value = `已删除分类「${deletingGroup.value.name}」，其中的邮箱移到了未分类`
    deletingGroup.value = null
  } catch (e) {
    groupError.value = errorMessage(e)
  }
}

async function confirmRemove() {
  if (!removing.value) return
  removeError.value = ''
  try {
    book.value = await api.deleteContact(removing.value.email)
    notice.value = `已删除 ${removing.value.email}`
    removing.value = null
  } catch (e) {
    removeError.value = errorMessage(e)
  }
}

async function moveTo(contact: Contact, groupKey: string) {
  if (!groupKey) return
  movingEmail.value = contact.email
  try {
    book.value = await api.moveContact({
      email: contact.email,
      name: contact.displayName,
      groupKey,
    })
    notice.value = `${contact.email} 已移动到 ${groupOptions.value.find((g) => g.key === groupKey)?.name || '新分类'}`
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    movingEmail.value = ''
  }
}

function csvCell(value: string | null | undefined) {
  const text = value == null ? '' : String(value)
  return /[",\n]/.test(text) ? '"' + text.replace(/"/g, '""') + '"' : text
}

function exportAll() {
  const rows: string[] = ['分类,名称,邮箱']
  const push = (category: string, contacts: Contact[]) => {
    for (const contact of contacts) {
      rows.push(
        [csvCell(category), csvCell(contact.displayName), csvCell(contact.email)].join(',')
      )
    }
  }
  const all = book.value.groups.flatMap((group) => group.contacts)
  push('全部邮箱', all)
  for (const group of book.value.groups) {
    push(group.name, group.contacts)
  }
  const blob = new Blob(['\ufeff' + rows.join('\r\n')], {
    type: 'text/csv;charset=utf-8',
  })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  const stamp = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  link.href = url
  link.download = `mail-center-emails-${stamp.getFullYear()}${pad(stamp.getMonth() + 1)}${pad(stamp.getDate())}-${pad(stamp.getHours())}${pad(stamp.getMinutes())}.csv`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000)
  notice.value = `已导出 ${all.length} 个邮箱`
}

function writeMail(contact: Contact) {
  router.push({
    path: '/mail-center/send',
    query: { to: contact.email, name: contact.displayName },
  })
}

onMounted(reload)
</script>

<template>
  <div class="mc-root">
    <div class="mc-head">
      <div>
        <h2 class="mc-head__title">全站邮箱 <span class="mc-tag">v{{ version }}</span></h2>
        <p class="mc-hint">
          站点认识的所有地址都在这里，按来源分类。选一个分类查看，每行右侧可以直接写邮件。
        </p>
      </div>
      <div class="mc-toolbar">
        <button class="mc-btn" type="button" @click="reload">刷新</button>
        <button class="mc-btn" type="button" @click="exportAll">导出全部邮箱</button>
        <button class="mc-btn" type="button" @click="addGroupOpen = true">新建分类</button>
        <button class="mc-btn mc-btn--primary" type="button" @click="openAddMail">
          添加邮箱
        </button>
      </div>
    </div>

    <div v-if="error" class="mc-notice mc-notice--error">{{ error }}</div>
    <div v-if="notice" class="mc-notice mc-notice--ok">{{ notice }}</div>

    <div class="mc-tabs">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        :class="{ 'is-active': activeTab === tab.key }"
        @click="activeTab = tab.key"
      >
        {{ tab.name }}（{{ tab.count }}）
      </button>
    </div>

    <div class="mc-card">
      <div class="mc-card__title">
        <span>
          {{ activeTab === 'all' ? '全部邮箱' : activeGroup?.name }}
          <span class="mc-tag">{{ visibleContacts.length }}</span>
          <span v-if="activeTab !== 'all' && activeGroup?.system" class="mc-tag">系统分类</span>
        </span>
        <div class="mc-toolbar">
          <button
            v-if="removableGroup"
            class="mc-btn mc-btn--sm mc-btn--danger"
            type="button"
            @click="deletingGroup = removableGroup"
          >
            删除这个分类
          </button>
        </div>
      </div>

      <div v-if="loading" class="mc-empty mc-empty--sm">正在读取…</div>
      <div v-else-if="visibleContacts.length === 0" class="mc-empty mc-empty--sm">
        {{ activeTab === 'all' ? '还没有任何邮箱' : '这个分类里还没有邮箱' }}
      </div>
      <div v-else class="mc-list mc-list--tight">
        <div v-for="contact in visibleContacts" :key="contact.email" class="mc-item">
          <div class="mc-item__main">
            <div class="mc-item__title">
              {{ contact.displayName }}
              <span v-if="contact.groupKey !== contact.sourceKey" class="mc-tag">已移动</span>
            </div>
            <div class="mc-item__meta">
              {{ contact.email }}
              <span v-if="activeTab === 'all'"> · {{ contact.sourceLabel }}</span>
            </div>
          </div>
          <div class="mc-item__actions">
            <button class="mc-btn mc-btn--sm mc-btn--primary" type="button" @click="writeMail(contact)">
              写邮件
            </button>
            <select
              class="mc-select mc-select--sm"
              :disabled="movingEmail === contact.email"
              @change="moveTo(contact, ($event.target as HTMLSelectElement).value)"
            >
              <option value="">移动到…</option>
              <option
                v-for="group in groupOptions"
                :key="group.key"
                :value="group.key"
                :disabled="group.key === contact.groupKey"
              >
                {{ group.name }}
              </option>
            </select>
            <button
              class="mc-btn mc-btn--sm mc-btn--danger"
              type="button"
              @click="removing = { email: contact.email, name: contact.displayName }"
            >
              删除
            </button>
          </div>
        </div>
      </div>
    </div>

    <div v-if="addGroupOpen" class="mc-modal" @click.self="addGroupOpen = false">
      <div class="mc-modal__panel" style="width: min(26rem, 100%)">
        <div class="mc-modal__head">
          <h3>新建分类</h3>
          <button class="mc-btn mc-btn--sm mc-btn--ghost" type="button" @click="addGroupOpen = false">
            关闭
          </button>
        </div>
        <div class="mc-modal__body">
          <label class="mc-field">
            <span>分类名称</span>
            <input v-model="addGroupName" class="mc-input" placeholder="例如：合作伙伴" />
          </label>
          <div v-if="addGroupError" class="mc-notice mc-notice--error">{{ addGroupError }}</div>
        </div>
        <div class="mc-modal__foot">
          <button class="mc-btn" type="button" @click="addGroupOpen = false">取消</button>
          <button class="mc-btn mc-btn--primary" type="button" @click="submitAddGroup">创建</button>
        </div>
      </div>
    </div>

    <div v-if="addMailOpen" class="mc-modal" @click.self="addMailOpen = false">
      <div class="mc-modal__panel" style="width: min(29rem, 100%)">
        <div class="mc-modal__head">
          <h3>添加邮箱</h3>
          <button class="mc-btn mc-btn--sm mc-btn--ghost" type="button" @click="addMailOpen = false">
            关闭
          </button>
        </div>
        <div class="mc-modal__body">
          <label class="mc-field">
            <span>邮箱地址</span>
            <input v-model="addMail.email" class="mc-input" placeholder="someone@example.com" />
          </label>
          <label class="mc-field">
            <span>名称（留空就用邮箱）</span>
            <input v-model="addMail.name" class="mc-input" placeholder="例如：小明" />
          </label>
          <label class="mc-field">
            <span>分类</span>
            <select v-model="addMail.groupKey" class="mc-select">
              <option value="">未分类</option>
              <option v-for="group in selectableGroups" :key="group.key" :value="group.key">
                {{ group.name }}
              </option>
            </select>
          </label>
          <div v-if="addMailError" class="mc-notice mc-notice--error">{{ addMailError }}</div>
        </div>
        <div class="mc-modal__foot">
          <button class="mc-btn" type="button" @click="addMailOpen = false">取消</button>
          <button class="mc-btn mc-btn--primary" type="button" @click="submitAddMail">保存</button>
        </div>
      </div>
    </div>

    <div v-if="deletingGroup" class="mc-modal" @click.self="deletingGroup = null">
      <div class="mc-modal__panel" style="width: min(28rem, 100%)">
        <div class="mc-modal__head">
          <h3>删除分类</h3>
          <button class="mc-btn mc-btn--sm mc-btn--ghost" type="button" @click="deletingGroup = null">
            关闭
          </button>
        </div>
        <div class="mc-modal__body">
          <p style="margin: 0 0 10px">
            确定删除分类 <strong>{{ deletingGroup.name }}</strong> 吗？其中
            {{ deletingGroup.contacts.length }} 个邮箱会移动到「未分类」，不会被删除。
          </p>
          <div v-if="groupError" class="mc-notice mc-notice--error">{{ groupError }}</div>
        </div>
        <div class="mc-modal__foot">
          <button class="mc-btn" type="button" @click="deletingGroup = null">取消</button>
          <button class="mc-btn mc-btn--danger" type="button" @click="confirmDeleteGroup">
            删除分类
          </button>
        </div>
      </div>
    </div>

    <div v-if="removing" class="mc-modal" @click.self="removing = null">
      <div class="mc-modal__panel" style="width: min(26rem, 100%)">
        <div class="mc-modal__head">
          <h3>删除邮箱</h3>
          <button class="mc-btn mc-btn--sm mc-btn--ghost" type="button" @click="removing = null">
            关闭
          </button>
        </div>
        <div class="mc-modal__body">
          <p style="margin: 0 0 10px">
            确定要把 <strong>{{ removing.email }}</strong> 从全站邮箱里删掉吗？
          </p>
          <p class="mc-hint" style="margin: 0">
            由站点或插件收集来的地址只是从列表里隐藏，不会动原有数据；自己添加的会真正删除。
          </p>
          <div v-if="removeError" class="mc-notice mc-notice--error">{{ removeError }}</div>
        </div>
        <div class="mc-modal__foot">
          <button class="mc-btn" type="button" @click="removing = null">取消</button>
          <button class="mc-btn mc-btn--danger" type="button" @click="confirmRemove">删除</button>
        </div>
      </div>
    </div>
  </div>
</template>
<style scoped>
.mc-select--sm {
  width: auto;
  height: 1.75rem;
  padding: 0 0.5rem;
  font-size: 0.75rem;
}
</style>
