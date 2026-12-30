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
              <el-table-column label="供应商" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">
                  <span v-if="row.providerName">{{ row.providerName }}</span>
                  <el-tooltip
                    v-else
                    :content="`未关联供应商，当前直接使用档案内服务地址：${row.baseUrl || '（无）'}`"
                    placement="top"
                  >
                    <span class="unlinked-provider">未关联</span>
                  </el-tooltip>
                </template>
              </el-table-column>
              <el-table-column prop="model" label="模型名称" min-width="160" show-overflow-tooltip />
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
                    :items="rowActions"
                    @command="command => handleRowAction(command, row)"
                  />
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </div>
    </component>

    <el-dialog
      v-model="dialogVisible"
      :title="editingId === null ? '新增音乐生成模型' : '编辑音乐生成模型'"
      width="640px"
      @closed="resetForm"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="form-grid">
          <el-form-item label="档案名称" prop="name">
            <el-input v-model="form.name" maxlength="64" placeholder="例如 ACE-Step 1.5" />
          </el-form-item>
          <el-form-item label="接口风格" prop="apiStyle">
            <el-select v-model="form.apiStyle">
              <el-option label="ACE-Step 1.5（异步任务，mp3）" value="acestep15" />
              <el-option label="ACE music（旧版同步，wav）" value="ace" />
            </el-select>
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
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveModel">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Delete, Edit } from '@element-plus/icons-vue'
import TableRowActions, { type TableRowAction } from '@/components/TableRowActions.vue'
import {
  createMusicProtocol,
  deleteMusicProtocol,
  getModelProviders,
  musicProtocols,
  updateMusicProtocol
} from '@/api'
import { providerOptionLabel, providerTypeLabel, type ModelProvider } from '@/utils/modelProviders'

defineProps<{ embedded?: boolean }>()

/** 音乐生成模型（协议档案）：Key 不回显，仅记录已配置状态；服务地址来自所选供应商 */
interface MusicProtocol {
  id: number
  name: string
  apiStyle: string
  providerId?: number
  providerName?: string
  /** 未关联供应商的档案（启动种子/历史档案）直接使用自身地址 */
  baseUrl?: string
  model: string
  apiKeyConfigured: boolean
  enabled: boolean
}

const API_STYLE_LABELS: Record<string, string> = {
  acestep15: 'ACE-Step 1.5',
  ace: 'ACE music（旧版）'
}

const apiStyleLabel = (apiStyle: string) => API_STYLE_LABELS[apiStyle] || apiStyle

const emptyModel = () => ({
  name: '',
  apiStyle: 'acestep15',
  providerId: '',
  model: '',
  apiKey: '',
  clearApiKey: false,
  enabled: true
})

const protocols = ref<MusicProtocol[]>([])
const providers = ref<ModelProvider[]>([])
const searchKeyword = ref('')
const loading = ref(false)
const saving = ref(false)
const dialogVisible = ref(false)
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

const rowActions: TableRowAction[] = [
  { command: 'edit', label: '编辑', icon: Edit },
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
        providerId: item.providerId != null ? Number(item.providerId) : undefined,
        providerName: item.providerName || '',
        baseUrl: item.baseUrl || '',
        model: item.model || '',
        apiKeyConfigured: !!item.apiKeyConfigured,
        enabled: !!item.enabled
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
    if (response) providers.value = response.data || []
  } catch {
    // 请求拦截器已提示错误
  }
}

const openCreate = () => {
  editingId.value = null
  editingDirectUrl.value = ''
  apiKeyConfigured.value = false
  Object.assign(form, emptyModel())
  dialogVisible.value = true
}

const openEdit = (protocol: MusicProtocol) => {
  editingId.value = protocol.id
  editingDirectUrl.value = protocol.providerId == null ? (protocol.baseUrl || '') : ''
  apiKeyConfigured.value = protocol.apiKeyConfigured
  Object.assign(form, {
    name: protocol.name,
    apiStyle: protocol.apiStyle,
    providerId: protocol.providerId != null ? String(protocol.providerId) : '',
    model: protocol.model,
    apiKey: '',
    clearApiKey: false,
    enabled: protocol.enabled
  })
  dialogVisible.value = true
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
    apiKey?: string
    clearApiKey?: boolean
  } = {
    name: form.name.trim(),
    apiStyle: form.apiStyle,
    providerId: form.providerId,
    model: form.model.trim(),
    enabled: form.enabled
  }
  if (form.clearApiKey) payload.clearApiKey = true
  else if (form.apiKey.trim()) payload.apiKey = form.apiKey.trim()
  return payload
}

const saveModel = async () => {
  if (!await formRef.value?.validate().catch(() => false)) return
  saving.value = true
  try {
    const response: any = editingId.value === null
      ? await createMusicProtocol(buildPayload())
      : await updateMusicProtocol(editingId.value, buildPayload())
    if (!response) return
    ElMessage.success('音乐生成模型已保存')
    dialogVisible.value = false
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
      providerId: String(protocol.providerId),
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
  if (command === 'edit') openEdit(protocol)
  else if (command === 'delete') void removeModel(protocol)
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
.unlinked-provider { color: var(--ink-500); cursor: default; }
@media (max-width: 680px) {
  .card-header { flex-direction: column; }
  .form-grid, .model-filters { grid-template-columns: 1fr; }
}
</style>
