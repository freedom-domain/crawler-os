<template>
  <div class="music-models-page" :class="{ 'music-models-page--embedded': embedded }">
    <component
      :is="embedded ? 'div' : 'el-card'"
      v-loading="loading"
      class="models-card"
      :class="{ 'models-card--embedded': embedded }"
    >
      <div class="model-management-panel">
        <div class="card-header">
          <div>
            <h2 v-if="!embedded">音乐生成模型管理</h2>
            <p>管理音乐生成模型：服务地址与 API Key 关联供应商，生成表单按此选择。</p>
          </div>
          <div class="header-actions">
            <router-link v-if="!embedded" to="/ai-models">返回模型管理</router-link>
            <el-button type="primary" @click="openCreate">新增音乐生成模型</el-button>
          </div>
        </div>

        <el-form class="model-filters" @submit.prevent>
          <el-input
            v-model="searchKeyword"
            clearable
            placeholder="搜索档案名称、模型名称或供应商"
          />
        </el-form>

        <div class="model-table-panel">
          <div class="table-scroll-wrapper model-table-scroll">
            <el-table :data="filteredProtocols" empty-text="暂无音乐生成模型" stripe resizable border>
              <el-table-column prop="name" label="档案名称" min-width="160" show-overflow-tooltip />
              <el-table-column label="接口风格" min-width="150" show-overflow-tooltip>
                <template #default="{ row }">{{ apiStyleLabel(row.apiStyle) }}</template>
              </el-table-column>
              <el-table-column label="供应商 / 服务地址" min-width="240">
                <template #default="{ row }">
                  <!-- 地址行始终显示当前生效地址：关联供应商时为供应商地址快照，未关联（种子/历史档案）时为档案内地址 -->
                  <div class="provider-cell">
                    <el-tooltip
                      v-if="!row.providerName"
                      content="未关联供应商，当前直接使用档案内服务地址"
                      placement="top"
                    >
                      <span class="unlinked-provider">未关联</span>
                    </el-tooltip>
                    <span v-else class="provider-cell-name">{{ row.providerName }}</span>
                    <span class="provider-cell-url" :title="row.baseUrl || ''">{{ row.baseUrl || '—' }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="model" label="模型名称" min-width="160" show-overflow-tooltip />
              <el-table-column label="默认模型" width="100" align="center">
                <template #default="{ row }">
                  <el-tag v-if="row.defaultModel" type="success" effect="light">默认</el-tag>
                  <span v-else class="text-muted">-</span>
                </template>
              </el-table-column>
              <el-table-column label="API Key" min-width="100" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.apiKeyConfigured ? 'success' : 'info'" effect="light">
                    {{ row.apiKeyConfigured ? '已配置' : '未配置' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="启用" width="90" align="center">
                <template #default="{ row }">
                  <el-switch v-model="row.enabled" @change="toggleEnabled(row)" />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" fixed="right" align="center">
                <template #default="{ row }">
                  <TableRowActions
                    :items="rowActions(row)"
                    @command="command => handleRowAction(command, row)"
                  />
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </div>
    </component>

    <el-drawer
      v-model="drawerVisible"
      direction="rtl"
      size="min(600px, 94vw)"
      :show-close="false"
      :close-on-click-modal="false"
      append-to-body
      class="music-model-drawer"
      @closed="resetForm"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">{{ editingId === null ? '新增音乐生成模型' : '编辑音乐生成模型' }}</strong>
          <el-button link aria-label="关闭" title="关闭" @click="drawerVisible = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </template>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="form-grid">
          <el-form-item label="档案名称" prop="name">
            <el-input v-model="form.name" maxlength="64" placeholder="例如 ACE-Step 1.5" />
          </el-form-item>
          <el-form-item label="接口风格" prop="apiStyle">
            <el-select v-model="form.apiStyle">
              <el-option label="ACE-Step 1.5" value="acestep15" />
              <el-option label="ACE music" value="ace" />
            </el-select>
            <small class="field-hint">{{ form.apiStyle === 'ace' ? '旧版协议额外支持采样器模式与循环深度。' : '此协议不支持采样器模式与循环深度（旧版协议专有）。' }}</small>
          </el-form-item>
          <el-form-item label="供应商" prop="providerId">
            <el-select
              v-model="form.providerId"
              filterable
              placeholder="请选择供应商"
            >
              <el-option
                v-for="provider in providers"
                :key="provider.id"
                :label="providerOptionLabel(provider)"
                :value="provider.id"
              />
            </el-select>
            <small v-if="selectedProvider" class="field-hint">
              {{ providerTypeLabel(selectedProvider.providerType) }} · {{ selectedProvider.baseUrl }}
            </small>
            <small v-else class="field-hint">服务地址与 API Key 来自所选供应商，可先切换到“供应商管理”新增。</small>
            <small v-if="editingDirectUrl && !form.providerId" class="field-hint field-hint--warn">
              该模型尚未关联供应商，当前直接使用档案内服务地址：{{ editingDirectUrl }}；保存时需选择供应商，之后改用供应商地址与密钥。
            </small>
          </el-form-item>
          <el-form-item label="模型名称" prop="model">
            <el-input v-model="form.model" maxlength="128" placeholder="例如 acestep-v15-turbo" />
          </el-form-item>
          <el-form-item label="默认模型" class="full-width">
            <el-checkbox v-model="form.defaultModel" :disabled="editingId !== null && form.defaultModel">
              设为默认音乐生成模型
            </el-checkbox>
            <small class="field-hint">设为默认后会替换当前默认模型；音乐生成表单默认选中默认模型。</small>
          </el-form-item>
          <el-form-item label="时长下限（秒）">
            <el-input-number v-model="form.minDurationSec" :min="1" :max="3600" :step="10" controls-position="right" />
          </el-form-item>
          <el-form-item label="时长默认（秒）">
            <el-input-number v-model="form.defaultDurationSec" :min="1" :max="3600" :step="10" controls-position="right" />
          </el-form-item>
          <el-form-item label="时长上限（秒）">
            <el-input-number v-model="form.maxDurationSec" :min="1" :max="3600" :step="10" controls-position="right" />
            <small class="field-hint">音乐模型单次生成上限；生成请求超过上限会明确提示</small>
          </el-form-item>
          <el-form-item label="推理步数默认">
            <el-input-number v-model="form.defaultSteps" :min="1" :max="50" controls-position="right" />
          </el-form-item>
          <el-form-item v-if="form.apiStyle === 'ace'" label="循环深度默认">
            <el-input-number v-model="form.defaultLoopDepth" :min="1" :max="8" controls-position="right" />
          </el-form-item>
          <el-form-item v-if="form.apiStyle === 'ace'" label="采样器模式默认">
            <el-select v-model="form.defaultSamplerMode">
              <el-option label="ab3" value="ab3" />
              <el-option label="euler" value="euler" />
            </el-select>
            <small class="field-hint">扩散积分方法（ACE Music 旧版协议专有）</small>
          </el-form-item>
          <el-form-item label="语言默认">
            <el-select
              v-model="form.defaultLanguage"
              filterable
              allow-create
              default-first-option
              placeholder="例如 auto / zh / en"
            >
              <el-option label="自动 (auto)" value="auto" />
              <el-option label="中文 (zh)" value="zh" />
              <el-option label="英语 (en)" value="en" />
              <el-option label="日语 (ja)" value="ja" />
              <el-option label="韩语 (ko)" value="ko" />
              <el-option label="粤语 (yue)" value="yue" />
            </el-select>
            <small class="field-hint">歌词语言代码；两种协议均接受语言代码，可从常用语言选择或输入其它代码</small>
          </el-form-item>
          <el-form-item v-if="form.apiStyle === 'acestep15'" label="音频格式">
            <el-select v-model="form.audioFormat">
              <el-option label="MP3" value="mp3" />
              <el-option label="WAV" value="wav" />
            </el-select>
            <small class="field-hint">仅 ACE-Step 1.5 生效；可选格式以服务端实际支持为准</small>
          </el-form-item>
          <el-form-item label="API Key" class="full-width">
            <el-input
              v-model="form.apiKey"
              type="password"
              show-password
              autocomplete="new-password"
              :placeholder="editingId !== null && apiKeyConfigured ? '已保存密钥；留空保持不变' : '可选；留空使用供应商密钥'"
              :disabled="form.clearApiKey"
            />
            <el-checkbox v-model="form.clearApiKey" :disabled="!apiKeyConfigured">
              清除已保存的 API Key
            </el-checkbox>
          </el-form-item>
          <el-form-item label="启用" class="full-width">
            <el-switch v-model="form.enabled" inline-prompt active-text="启用" inactive-text="停用" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="drawerVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveModel">保存</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Close, CopyDocument, Delete, Edit, Star } from '@element-plus/icons-vue'
import TableRowActions, { type TableRowAction } from '@/components/TableRowActions.vue'
import {
  createMusicProtocol,
  deleteMusicProtocol,
  getModelProviders,
  musicProtocols,
  updateMusicProtocol
} from '@/api'
import { providerOptionLabel, providerTypeLabel, uniqueCopyName, type ModelProvider } from '@/utils/modelProviders'

defineProps<{ embedded?: boolean }>()

/** 音乐生成模型（协议档案）：Key 不回显，仅记录已配置状态；服务地址来自所选供应商 */
interface MusicProtocol {
  id: number
  name: string
  apiStyle: string
  /** 供应商 ID：统一为字符串（与供应商列表 id 同型，保证编辑回显时下拉能匹配） */
  providerId?: string
  providerName?: string
  /** 未关联供应商的档案（启动种子/历史档案）直接使用自身地址 */
  baseUrl?: string
  model: string
  apiKeyConfigured: boolean
  enabled: boolean
  /** 默认模型（全局唯一，生成表单默认选中） */
  defaultModel: boolean
  /** 生成参数（可空=按全局默认 200/600/15/ab3/2/auto 生效） */
  defaultDurationSec?: number | null
  maxDurationSec?: number | null
  minDurationSec?: number | null
  defaultSteps?: number | null
  defaultSamplerMode?: string | null
  defaultLoopDepth?: number | null
  defaultLanguage?: string | null
  audioFormat?: string | null
}

const API_STYLE_LABELS: Record<string, string> = {
  acestep15: 'ACE-Step 1.5',
  ace: 'ACE music'
}

const apiStyleLabel = (apiStyle: string) => API_STYLE_LABELS[apiStyle] || apiStyle

/** 生成参数内置默认（与后端 MusicProperties 全局默认一致；模型未配置时按此回显） */
const BUILTIN_DEFAULTS = {
  defaultDurationSec: 200,
  maxDurationSec: 600,
  minDurationSec: 1,
  defaultSteps: 15,
  defaultSamplerMode: 'ab3',
  defaultLoopDepth: 2,
  defaultLanguage: 'auto'
}

const emptyModel = () => ({
  name: '',
  apiStyle: 'acestep15',
  providerId: '',
  model: '',
  apiKey: '',
  clearApiKey: false,
  enabled: true,
  defaultModel: false,
  defaultDurationSec: BUILTIN_DEFAULTS.defaultDurationSec,
  maxDurationSec: BUILTIN_DEFAULTS.maxDurationSec,
  minDurationSec: BUILTIN_DEFAULTS.minDurationSec,
  defaultSteps: BUILTIN_DEFAULTS.defaultSteps,
  defaultSamplerMode: BUILTIN_DEFAULTS.defaultSamplerMode,
  defaultLoopDepth: BUILTIN_DEFAULTS.defaultLoopDepth,
  defaultLanguage: BUILTIN_DEFAULTS.defaultLanguage,
  audioFormat: 'mp3'
})

const protocols = ref<MusicProtocol[]>([])
const providers = ref<ModelProvider[]>([])
const searchKeyword = ref('')
const loading = ref(false)
const saving = ref(false)
const drawerVisible = ref(false)
const editingId = ref<number | null>(null)
/** 编辑未关联供应商的档案时记录其直连地址，弹窗内提示当前生效配置 */
const editingDirectUrl = ref('')
const apiKeyConfigured = ref(false)
const form = reactive(emptyModel())
const formRef = ref<FormInstance>()

const selectedProvider = computed(() =>
  providers.value.find(provider => provider.id === form.providerId) || null)

/** 模型数量有限且接口一次返回全部，关键词过滤在前端完成 */
const filteredProtocols = computed(() => {
  const keyword = searchKeyword.value.trim().toLowerCase()
  if (!keyword) return protocols.value
  return protocols.value.filter(protocol =>
    [protocol.name, protocol.model, protocol.providerName]
      .some(value => (value || '').toLowerCase().includes(keyword)))
})

const settingDefaultId = ref<number | null>(null)
const rowActions = (protocol: MusicProtocol): TableRowAction[] => [
  {
    command: 'set-default',
    label: '设为默认',
    icon: Star,
    disabled: protocol.defaultModel || settingDefaultId.value !== null
  },
  { command: 'edit', label: '编辑', icon: Edit },
  { command: 'copy', label: '复制', icon: CopyDocument },
  { command: 'delete', label: '删除', icon: Delete, danger: true }
]

const rules: FormRules = {
  name: [{ required: true, message: '请输入档案名称', trigger: 'blur' }],
  apiStyle: [{ required: true, message: '请选择接口风格', trigger: 'change' }],
  providerId: [{ required: true, message: '请选择供应商', trigger: 'change' }],
  model: [{ required: true, message: '请输入模型名称', trigger: 'blur' }]
}

const loadProtocols = async () => {
  loading.value = true
  try {
    const response: any = await musicProtocols()
    if (response) {
      protocols.value = (response.data || []).map((item: any) => ({
        id: Number(item.id),
        name: item.name || '',
        apiStyle: item.apiStyle || 'acestep15',
        providerId: item.providerId != null ? String(item.providerId) : undefined,
        providerName: item.providerName || '',
        baseUrl: item.baseUrl || '',
        model: item.model || '',
        apiKeyConfigured: !!item.apiKeyConfigured,
        enabled: !!item.enabled,
        defaultModel: !!item.defaultModel,
        defaultDurationSec: item.defaultDurationSec ?? null,
        maxDurationSec: item.maxDurationSec ?? null,
        minDurationSec: item.minDurationSec ?? null,
        defaultSteps: item.defaultSteps ?? null,
        defaultSamplerMode: item.defaultSamplerMode ?? null,
        defaultLoopDepth: item.defaultLoopDepth ?? null,
        defaultLanguage: item.defaultLanguage ?? null,
        audioFormat: item.audioFormat ?? null
      }))
    }
  } catch {
    // 请求拦截器已提示错误
  } finally {
    loading.value = false
  }
}

const loadProviders = async () => {
  try {
    const response: any = await getModelProviders()
    // 供应商 id 统一为字符串：后端主键按字符串下发（新版），旧构建可能下发数字，
    // 归一化后与 form.providerId（字符串）同型，保证编辑回显与 selectedProvider 匹配
    if (response) providers.value = (response.data || []).map((p: any) => ({ ...p, id: String(p.id) }))
  } catch {
    // 请求拦截器已提示错误
  }
}

const openCreate = () => {
  editingId.value = null
  editingDirectUrl.value = ''
  apiKeyConfigured.value = false
  Object.assign(form, emptyModel())
  drawerVisible.value = true
}

const openEdit = (protocol: MusicProtocol) => {
  editingId.value = protocol.id
  editingDirectUrl.value = protocol.providerId == null ? (protocol.baseUrl || '') : ''
  apiKeyConfigured.value = protocol.apiKeyConfigured
  Object.assign(form, {
    name: protocol.name,
    apiStyle: protocol.apiStyle,
    providerId: protocol.providerId ?? '',
    model: protocol.model,
    apiKey: '',
    clearApiKey: false,
    enabled: protocol.enabled,
    defaultModel: protocol.defaultModel,
    defaultDurationSec: protocol.defaultDurationSec ?? BUILTIN_DEFAULTS.defaultDurationSec,
    maxDurationSec: protocol.maxDurationSec ?? BUILTIN_DEFAULTS.maxDurationSec,
    minDurationSec: protocol.minDurationSec ?? BUILTIN_DEFAULTS.minDurationSec,
    defaultSteps: protocol.defaultSteps ?? BUILTIN_DEFAULTS.defaultSteps,
    defaultSamplerMode: protocol.defaultSamplerMode || BUILTIN_DEFAULTS.defaultSamplerMode,
    defaultLoopDepth: protocol.defaultLoopDepth ?? BUILTIN_DEFAULTS.defaultLoopDepth,
    defaultLanguage: protocol.defaultLanguage || BUILTIN_DEFAULTS.defaultLanguage,
    audioFormat: protocol.audioFormat || 'mp3'
  })
  drawerVisible.value = true
}

/** 复制档案：以源档案参数预填新增表单（名称取「副本」唯一名）；API Key 不复制（留空用供应商密钥），
 *  默认标记不继承（默认模型全局唯一，避免抢占），如需默认由用户勾选。 */
const openCopy = (protocol: MusicProtocol) => {
  editingId.value = null
  editingDirectUrl.value = ''
  apiKeyConfigured.value = false
  Object.assign(form, {
    name: uniqueCopyName(protocol.name, protocols.value.map(item => item.name), 64),
    apiStyle: protocol.apiStyle,
    providerId: protocol.providerId ?? '',
    model: protocol.model,
    apiKey: '',
    clearApiKey: false,
    enabled: protocol.enabled,
    defaultModel: false,
    defaultDurationSec: protocol.defaultDurationSec ?? BUILTIN_DEFAULTS.defaultDurationSec,
    maxDurationSec: protocol.maxDurationSec ?? BUILTIN_DEFAULTS.maxDurationSec,
    minDurationSec: protocol.minDurationSec ?? BUILTIN_DEFAULTS.minDurationSec,
    defaultSteps: protocol.defaultSteps ?? BUILTIN_DEFAULTS.defaultSteps,
    defaultSamplerMode: protocol.defaultSamplerMode || BUILTIN_DEFAULTS.defaultSamplerMode,
    defaultLoopDepth: protocol.defaultLoopDepth ?? BUILTIN_DEFAULTS.defaultLoopDepth,
    defaultLanguage: protocol.defaultLanguage || BUILTIN_DEFAULTS.defaultLanguage,
    audioFormat: protocol.audioFormat || 'mp3'
  })
  drawerVisible.value = true
}

const resetForm = () => {
  formRef.value?.clearValidate()
  Object.assign(form, emptyModel())
  apiKeyConfigured.value = false
}

/** 更新接口要求全量字段；服务地址取自供应商，API Key 留空表示保持不变 */
const buildPayload = () => {
  const payload: {
    name: string
    apiStyle: string
    providerId: string
    model: string
    enabled: boolean
    defaultModel: boolean
    defaultDurationSec: number
    maxDurationSec: number
    minDurationSec: number
    defaultSteps: number
    defaultSamplerMode: string
    defaultLoopDepth: number
    defaultLanguage: string
    audioFormat: string
    apiKey?: string
    clearApiKey?: boolean
  } = {
    name: form.name.trim(),
    apiStyle: form.apiStyle,
    providerId: form.providerId,
    model: form.model.trim(),
    enabled: form.enabled,
    defaultModel: form.defaultModel,
    defaultDurationSec: form.defaultDurationSec,
    maxDurationSec: form.maxDurationSec,
    minDurationSec: form.minDurationSec,
    defaultSteps: form.defaultSteps,
    defaultSamplerMode: form.defaultSamplerMode.trim(),
    defaultLoopDepth: form.defaultLoopDepth,
    defaultLanguage: form.defaultLanguage.trim(),
    audioFormat: form.audioFormat
  }
  if (form.clearApiKey) payload.clearApiKey = true
  else if (form.apiKey.trim()) payload.apiKey = form.apiKey.trim()
  return payload
}

const saveModel = async () => {
  if (form.defaultDurationSec > form.maxDurationSec) {
    ElMessage.warning('时长默认值不能超过时长上限')
    return
  }
  if (!await formRef.value?.validate().catch(() => false)) return
  saving.value = true
  try {
    const response: any = editingId.value === null
      ? await createMusicProtocol(buildPayload())
      : await updateMusicProtocol(editingId.value, buildPayload())
    if (!response) return
    ElMessage.success('音乐生成模型已保存')
    drawerVisible.value = false
    await loadProtocols()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    saving.value = false
  }
}

/** 行内启用/停用开关：更新不携带 apiKey，后端保留已保存密钥；失败回滚开关状态 */
const toggleEnabled = async (protocol: MusicProtocol) => {
  if (protocol.providerId == null) {
    // 未关联供应商的种子档案：启用状态切换无需供应商信息，直接按当前行提交
    ElMessage.warning('该模型未关联供应商，请编辑并选择供应商后再保存')
    protocol.enabled = !protocol.enabled
    return
  }
  try {
    const response: any = await updateMusicProtocol(protocol.id, {
      name: protocol.name,
      apiStyle: protocol.apiStyle,
      providerId: protocol.providerId,
      model: protocol.model,
      enabled: protocol.enabled
    })
    if (!response) {
      protocol.enabled = !protocol.enabled
      return
    }
    ElMessage.success(protocol.enabled ? '已启用' : '已停用')
  } catch {
    protocol.enabled = !protocol.enabled
  }
}

const removeModel = async (protocol: MusicProtocol) => {
  try {
    await ElMessageBox.confirm(`确定删除音乐生成模型“${protocol.name}”吗？`, '删除确认', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await deleteMusicProtocol(protocol.id)
    ElMessage.success('音乐生成模型已删除')
    await loadProtocols()
  } catch {
    // 请求拦截器已提示错误
  }
}

const handleRowAction = (command: string, protocol: MusicProtocol) => {
  if (command === 'set-default') void setDefaultModel(protocol)
  else if (command === 'edit') openEdit(protocol)
  else if (command === 'copy') openCopy(protocol)
  else if (command === 'delete') void removeModel(protocol)
}

/** 设为默认：复用更新接口（后端保证全局唯一并替换当前默认）；未关联供应商的档案需先编辑绑定 */
const setDefaultModel = async (protocol: MusicProtocol) => {
  if (protocol.defaultModel || settingDefaultId.value !== null) return
  settingDefaultId.value = protocol.id
  try {
    const response: any = await updateMusicProtocol(protocol.id, {
      name: protocol.name,
      apiStyle: protocol.apiStyle,
      providerId: protocol.providerId ?? '',
      model: protocol.model,
      enabled: protocol.enabled,
      defaultModel: true
    })
    if (!response) return
    ElMessage.success(`已将“${protocol.name}”设为默认音乐生成模型`)
    await loadProtocols()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    settingDefaultId.value = null
  }
}

onMounted(() => {
  void loadProtocols()
  void loadProviders()
})
</script>

<style scoped>
.music-models-page { max-width: 1180px; margin: 0 auto; }
.music-models-page--embedded { width: 100%; max-width: none; margin: 0; box-sizing: border-box; }
.models-card { border-radius: 12px; }
.models-card--embedded { border: 0; border-radius: 0; }
.card-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.card-header h2 { margin: 0; color: var(--ink-900); font-size: 20px; }
.card-header p { margin: 6px 0 0; color: var(--ink-500); font-size: 13px; }
.header-actions { display: flex; align-items: center; gap: 16px; }
.model-filters { display: grid; grid-template-columns: minmax(220px, 420px); gap: 12px; margin: 16px 0; }
.model-table-scroll :deep(.el-table) { width: 100%; }
.model-management-panel { padding: 12px; border: 1px solid var(--line); border-radius: 8px; background: var(--surface); }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 24px; }
.form-grid :deep(.el-input), .form-grid :deep(.el-select) { width: 100%; }
.full-width { grid-column: 1 / -1; }
.full-width :deep(.el-checkbox) { display: flex; margin-top: 8px; }
.field-hint { display: block; margin-top: 6px; color: var(--ink-500); line-height: 1.5; }
.field-hint--warn { color: var(--el-color-warning); }
.drawer-header-row { display: flex; justify-content: space-between; align-items: center; width: 100%; }
.drawer-title { font-size: 16px; font-weight: 600; color: var(--ink-900); }
.drawer-footer { display: flex; justify-content: flex-end; align-items: center; gap: 12px; }
.unlinked-provider { color: var(--ink-500); cursor: default; }
.provider-cell { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.provider-cell-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.provider-cell-url { color: var(--ink-500); font-size: 12px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media (max-width: 680px) {
  .card-header { flex-direction: column; }
  .form-grid, .model-filters { grid-template-columns: 1fr; }
}

:global(.music-model-drawer .el-drawer__header) {
  margin-bottom: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}
</style>
