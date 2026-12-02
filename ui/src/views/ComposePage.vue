<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api, errorMessage, type SendSummary, type TemplateVariable } from '../api'
import PreviewModal from '../components/PreviewModal.vue'

interface TemplateOption {
  key: string
  label: string
  type: 'CUSTOM' | 'BUILTIN'
  name: string
  variables: TemplateVariable[]
}

const route = useRoute()

const to = ref(typeof route.query.to === 'string' ? route.query.to : '')
const toName = ref(typeof route.query.name === 'string' ? route.query.name : '')

const options = ref<TemplateOption[]>([])
const selectedKey = ref('')
const subject = ref('')
const values = reactive<Record<string, string>>({})
const loading = ref(false)
const error = ref('')
const summary = ref<SendSummary | null>(null)
const sending = ref(false)

const previewOpen = ref(false)

const selected = computed(() => options.value.find((item) => item.key === selectedKey.value) || null)

const variables = computed(() => selected.value?.variables || [])

function seedValues() {
  for (const name of Object.keys(values)) {
    delete values[name]
  }
  for (const variable of variables.value) {
    values[variable.name] = variable.sampleValue || ''
  }
}

function onTemplateChange() {
  seedValues()
  subject.value = ''
  summary.value = null
}

async function loadTemplates() {
  loading.value = true
  error.value = ''
  try {
    const data = await api.templates()
    const list: TemplateOption[] = []
    for (const group of data.groups) {
      for (const template of group.templates) {
        list.push({
          key: `BUILTIN:${template.name}`,
          label: `${group.displayName} · ${template.title || template.name}`,
          type: 'BUILTIN',
          name: template.name,
          variables: group.variables || [],
        })
      }
    }
    for (const template of data.custom) {
      list.push({
        key: `CUSTOM:${template.name}`,
        label: `自定义 · ${template.displayName}`,
        type: 'CUSTOM',
        name: template.name,
        variables: template.variables || [],
      })
    }
    options.value = list
    if (!selectedKey.value && list.length > 0) {
      selectedKey.value = list[0].key
    }
    seedValues()
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}

function openPreview() {
  if (!selected.value) return
  previewOpen.value = true
}

async function send() {
  if (!selected.value || !to.value) return
  sending.value = true
  error.value = ''
  summary.value = null
  try {
    summary.value = await api.send({
      templateType: selected.value.type,
      templateName: selected.value.name,
      targets: [{ email: to.value, name: toName.value || to.value }],
      variables: { ...values },
      subjectOverride: subject.value.trim() || null,
    })
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    sending.value = false
  }
}

onMounted(loadTemplates)
</script>

<template>
  <div class="mc-root">
    <div class="mc-head">
      <div>
        <h2 class="mc-head__title">写邮件</h2>
        <p class="mc-hint">
          收件人来自全站邮箱。选一个模板，标题留空就用模板自己的标题，底部可以填模板变量。
        </p>
      </div>
      <div class="mc-toolbar">
        <router-link class="mc-btn" to="/mail-center/mailbox">返回全站邮箱</router-link>
      </div>
    </div>

    <div v-if="error" class="mc-notice mc-notice--error">{{ error }}</div>
    <div v-if="summary" class="mc-notice mc-notice--ok">
      发送完成：成功 {{ summary.success }} 封，失败 {{ summary.failed }} 封。
    </div>

    <div class="mc-card">
      <div class="mc-grid mc-grid--two">
        <label class="mc-field">
          <span>收件人</span>
          <input class="mc-input" :value="to" readonly placeholder="从全站邮箱里选一个地址" />
        </label>
        <label class="mc-field">
          <span>收件人名称（可选）</span>
          <input v-model="toName" class="mc-input" placeholder="留空就用邮箱" />
        </label>
      </div>

      <label class="mc-field">
        <span>邮件模板</span>
        <select v-model="selectedKey" class="mc-select" :disabled="loading" @change="onTemplateChange">
          <option value="" disabled>{{ loading ? '正在读取模板…' : '选择一个模板' }}</option>
          <option v-for="item in options" :key="item.key" :value="item.key">
            {{ item.label }}
          </option>
        </select>
      </label>

      <label class="mc-field">
        <span>邮件标题（留空用模板自带的）</span>
        <input v-model="subject" class="mc-input" placeholder="不填就使用模板自己的标题" />
      </label>

      <div class="mc-toolbar" style="justify-content: flex-end">
        <button class="mc-btn" type="button" :disabled="!selected" @click="openPreview">预览</button>
        <button
          class="mc-btn mc-btn--primary"
          type="button"
          :disabled="!selected || !to || sending"
          @click="send"
        >
          {{ sending ? '发送中…' : '发送' }}
        </button>
      </div>
    </div>

    <div class="mc-card mc-card--stack">
      <div class="mc-card__title">
        <span>模板变量</span>
        <button class="mc-btn mc-btn--sm" type="button" @click="seedValues">填入示例值</button>
      </div>
      <p class="mc-hint" style="margin: 0 0 12px">
        这些值只用于这一封邮件。留空的变量在正文里会显示为空。
      </p>
      <div v-if="variables.length === 0" class="mc-empty mc-empty--sm">
        这个模板没有需要填的变量。
      </div>
      <div v-else class="mc-grid mc-grid--two">
        <label v-for="variable in variables" :key="variable.name" class="mc-field">
          <span>
            {{ variable.name }}
            <span v-if="variable.label" class="mc-hint">{{ variable.label }}</span>
          </span>
          <input
            v-model="values[variable.name]"
            class="mc-input"
            :placeholder="variable.sampleValue || ''"
          />
        </label>
      </div>
    </div>

    <PreviewModal
      v-if="previewOpen && selected"
      title="邮件预览"
      :template-type="selected.type"
      :template-name="selected.name"
      :variables="variables"
      :initial-values="values"
      @close="previewOpen = false"
    />
  </div>
</template>

<style scoped>
.mc-card--stack {
  margin-top: 16px;
}
</style>