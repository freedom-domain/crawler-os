<template>
  <div class="chat-models-page" :class="{ 'chat-models-page--embedded': embedded }">
    <component
      :is="embedded ? 'div' : 'el-card'"
      v-loading="loading"
      class="models-card"
      :class="{ 'models-card--embedded': embedded }"
    >
      <div class="model-management-panel">
        <div class="card-header">
          <div>
            <h2 v-if="!embedded">聊天模型管理</h2>
            <p>管理聊天模型服务配置和 API Key，AI 配置可直接引用。</p>
          </div>
          <div class="header-actions">
            <router-link v-if="!embedded" to="/ai-config">返回 AI 配置</router-link>
            <el-button type="primary" @click="openCreate">新增聊天模型</el-button>
          </div>
        </div>

        <el-form class="model-filters" @submit.prevent>
          <el-input
            v-model="searchKeyword"
            clearable
            placeholder="搜索配置名称、模型名称或服务地址"
            @keyup.enter="searchModels"
          />
          <el-select v-model="providerFilter" clearable filterable placeholder="全部供应商">
            <el-option
              v-for="provider in providerOptions"
              :key="provider.id"
              :label="providerOptionLabel(provider)"
              :value="provider.id"
            />
          </el-select>
          <el-select v-model="apiKeyFilter" clearable placeholder="全部 API Key 状态">
            <el-option label="已配置" value="configured" />
            <el-option label="未配置" value="unconfigured" />
          </el-select>
          <el-button type="primary" @click="searchModels">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </el-form>

        <div class="model-table-panel">
          <div class="table-scroll-wrapper model-table-scroll">
            <el-table :data="models" empty-text="暂无聊天模型" stripe resizable border>
              <el-table-column prop="name" label="配置名称" min-width="240" show-overflow-tooltip resizable />
              <el-table-column prop="chatModel" label="模型名称" min-width="180" show-overflow-tooltip resizable />
              <el-table-column label="供应商 / 服务地址" min-width="240">
                <template #default="{ row }">
                  <!-- 地址行始终显示当前生效地址：关联供应商时为供应商地址（随供应商同步），未关联时为模型配置内地址 -->
                  <div class="provider-cell">
                    <el-tooltip
                      v-if="!row.providerName"
                      content="未关联供应商，当前直接使用模型配置内的服务地址"
                      placement="top"
                    >
                      <span class="unlinked-provider">未关联</span>
                    </el-tooltip>
                    <span v-else class="provider-cell-name">{{ row.providerName }}</span>
                    <span class="provider-cell-url" :title="row.chatBaseUrl || ''">{{ row.chatBaseUrl || '—' }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="默认模型" width="100" align="center" resizable>
                <template #default="{ row }">
                  <el-tag v-if="row.defaultModel" type="success" effect="light">默认</el-tag>
                  <span v-else class="text-muted">-</span>
                </template>
              </el-table-column>
              <el-table-column label="上下文长度" min-width="115" resizable>
                <template #default="{ row }">{{ row.contextLength.toLocaleString() }}</template>
              </el-table-column>
              <el-table-column label="API Key" min-width="110" resizable>
                <template #default="{ row }">
                  <el-tag
                    :type="row.apiKeyConfigured ? 'success' : 'info'"
                    class="is-clickable"
                    effect="light"
                    @click="editApiKey(row)"
                  >
                    {{ row.apiKeyConfigured ? '已配置' : '未配置' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80" fixed="right" align="center" resizable>
                <template #default="{ row }">
                  <TableRowActions
                    :items="rowActions(row)"
                    @command="command => handleRowAction(command, row)"
                  />
                </template>
              </el-table-column>
            </el-table>
          </div>
          <el-pagination
            v-model:current-page="page"
            v-model:page-size="pageSize"
            :total="total"
            :page-sizes="[10, 15, 20, 50, 100]"
            layout="total, sizes, prev, pager, next, jumper"
            @change="loadModels"
          />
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
      class="model-edit-drawer"
      @closed="resetForm"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">{{ editingId === null ? '新增聊天模型' : '编辑聊天模型' }}</strong>
          <el-button link aria-label="关闭" title="关闭" @click="drawerVisible = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </template>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="form-grid">
          <el-form-item label="配置名称" prop="name">
            <el-input v-model="form.name" maxlength="128" />
          </el-form-item>
          <el-form-item label="供应商" prop="providerId">
            <el-select
              v-model="form.providerId"
              filterable
              placeholder="请选择供应商"
              @change="clearDiscoveredModels"
            >
              <el-option
                v-for="provider in providerOptions"
                :key="provider.id"
                :label="providerOptionLabel(provider)"
                :value="provider.id"
              />
            </el-select>
            <small v-if="selectedProvider" class="field-hint">
              {{ providerTypeLabel(selectedProvider.providerType) }} · {{ selectedProvider.baseUrl }}
            </small>
            <small v-else class="field-hint">服务地址与 API Key 来自所选供应商，可先切换到“供应商管理”新增。</small>
          </el-form-item>
          <el-form-item label="模型名称" prop="chatModel">
            <div class="model-picker">
              <el-select v-model="form.chatModel" filterable placeholder="请先拉取模型列表">
                <el-option v-for="name in modelOptions" :key="name" :label="name" :value="name" />
              </el-select>
              <el-button :loading="discovering" @click="discoverModels">拉取模型</el-button>
            </div>
          </el-form-item>
          <el-form-item label="上下文长度（Token）" prop="contextLength">
            <el-input-number
              v-model="form.contextLength"
              :min="1024"
              :max="2000000"
              :step="1024"
              controls-position="right"
            />
            <small class="field-hint">Ollama 会用此值设置 num_ctx；其他提供方按此值估算历史消息预算。</small>
          </el-form-item>
          <el-form-item label="默认模型">
            <el-checkbox v-model="form.defaultModel" :disabled="editingId !== null && form.defaultModel">
              设为默认聊天模型
            </el-checkbox>
            <small class="field-hint">设为默认后会替换当前默认模型。</small>
          </el-form-item>
          <el-form-item label="API Key">
            <el-input
              v-model="form.apiKey"
              type="password"
              show-password
              autocomplete="new-password"
              :placeholder="editingId !== null && apiKeyConfigured ? '已保存密钥；留空保持不变' : '可选；无密钥时留空'"
              :disabled="form.clearApiKey"
            />
            <el-checkbox v-model="form.clearApiKey" :disabled="!apiKeyConfigured">
              清除已保存的 API Key
            </el-checkbox>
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

    <el-drawer
      v-model="apiKeyDrawerVisible"
      direction="rtl"
      size="min(420px, 94vw)"
      :show-close="false"
      :close-on-click-modal="false"
      append-to-body
      class="api-key-drawer"
      @closed="apiKeyValue = ''"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">编辑 API Key</strong>
          <el-button link aria-label="关闭" title="关闭" @click="apiKeyDrawerVisible = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </template>

      <el-input
        v-model="apiKeyValue"
        type="password"
        show-password
        autocomplete="off"
        placeholder="请输入新的 API Key；留空并保存可清除"
      />
      <template #footer>
        <div class="drawer-footer">
          <el-button :disabled="!apiKeyValue" @click="copyApiKey">复制 API Key</el-button>
          <el-button @click="apiKeyDrawerVisible = false">关闭</el-button>
          <el-button type="primary" :loading="apiKeySaving" @click="saveApiKey">保存</el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Close, CopyDocument, Delete, Edit, Star } from '@element-plus/icons-vue'
import {
  createChatModel, deleteChatModel, discoverChatModels, getChatModelApiKey, getChatModelPage, updateChatModel,
  updateChatModelApiKey, getModelProviders
} from '@/api'
import TableRowActions, { type TableRowAction } from '@/components/TableRowActions.vue'
import {
  CHAT_PROVIDER_TYPES, providerOptionLabel, providerTypeLabel, uniqueCopyName, type ModelProvider
} from '@/utils/modelProviders'

defineProps<{ embedded?: boolean }>()

interface ChatModel {
  id: string
  name: string
  providerId?: string
  providerName?: string
  chatProvider: string
  chatBaseUrl: string
  chatModel: string
  contextLength: number
  apiKeyConfigured: boolean
  defaultModel: boolean
}

const emptyModel = () => ({
  name: '',
  providerId: '',
  chatModel: '',
  contextLength: 8192,
  defaultModel: false,
  apiKey: '',
  clearApiKey: false
})

const models = ref<ChatModel[]>([])
const page = ref(1)
const pageSize = ref(15)
const total = ref(0)
const searchKeyword = ref('')
const providerFilter = ref('')
const apiKeyFilter = ref('')
const providers = ref<ModelProvider[]>([])
const providerOptions = computed(() =>
  providers.value.filter(provider => CHAT_PROVIDER_TYPES.includes(provider.providerType)))
const selectedProvider = computed(() =>
  providerOptions.value.find(provider => provider.id === form.providerId) || null)
const form = reactive(emptyModel())
const formRef = ref<FormInstance>()
const loading = ref(false)
const saving = ref(false)
const drawerVisible = ref(false)
const editingId = ref<string | null>(null)
const apiKeyConfigured = ref(false)
const apiKeyDrawerVisible = ref(false)
const apiKeyValue = ref('')
const apiKeySaving = ref(false)
const editingApiKeyModel = ref<ChatModel | null>(null)
const discovering = ref(false)
const availableModels = ref<string[]>([])
const modelOptions = computed(() => {
  const options = [...availableModels.value]
  if (form.chatModel && !options.includes(form.chatModel)) options.unshift(form.chatModel)
  return options
})
const settingDefaultId = ref<string | null>(null)
const rowActions = (model: ChatModel): TableRowAction[] => [
  {
    command: 'set-default',
    label: '设为默认',
    icon: Star,
    disabled: model.defaultModel || settingDefaultId.value !== null
  },
  { command: 'edit', label: '编辑', icon: Edit },
  { command: 'copy', label: '复制', icon: CopyDocument },
  { command: 'delete', label: '删除', icon: Delete, danger: true }
]
const rules: FormRules = {
  name: [{ required: true, message: '请输入配置名称', trigger: 'blur' }],
  providerId: [{ required: true, message: '请选择供应商', trigger: 'change' }],
  chatModel: [{ required: true, message: '请输入模型名称', trigger: 'blur' }]
}

const searchModels = () => {
  page.value = 1
  void loadModels()
}

const resetFilters = () => {
  searchKeyword.value = ''
  providerFilter.value = ''
  apiKeyFilter.value = ''
  page.value = 1
  void loadModels()
}

const exactModelId = (id: unknown) => {
  if (typeof id === 'string' && /^\d+$/.test(id)) return id
  if (typeof id === 'number' && Number.isSafeInteger(id) && id > 0) return String(id)
  throw new Error('聊天模型 ID 精度无效，请更新 AI 服务后刷新页面')
}

const loadModels = async () => {
  loading.value = true
  try {
    const response: any = await getChatModelPage({
      page: page.value,
      pageSize: pageSize.value,
      keyword: searchKeyword.value.trim() || undefined,
      providerId: providerFilter.value || undefined,
      apiKeyStatus: apiKeyFilter.value || undefined
    })
    if (response) {
      models.value = (response.data.records || []).map((model: ChatModel) => ({
        ...model,
        id: exactModelId(model.id)
      }))
      total.value = response.data.total
      const lastPage = Math.max(1, Math.ceil(total.value / pageSize.value))
      if (page.value > lastPage) {
        page.value = lastPage
        await loadModels()
      }
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载聊天模型失败')
  } finally {
    loading.value = false
  }
}

const openCreate = () => {
  editingId.value = null
  apiKeyConfigured.value = false
  availableModels.value = []
  Object.assign(form, emptyModel())
  drawerVisible.value = true
}

const openEdit = (model: ChatModel) => {
  editingId.value = model.id
  apiKeyConfigured.value = model.apiKeyConfigured
  availableModels.value = []
  Object.assign(form, { ...model, providerId: model.providerId || '', apiKey: '', clearApiKey: false })
  drawerVisible.value = true
}

const openCopy = (model: ChatModel) => {
  editingId.value = null
  apiKeyConfigured.value = false
  availableModels.value = []
  Object.assign(form, {
    name: uniqueCopyName(model.name, models.value.map(item => item.name)),
    providerId: model.providerId || '',
    chatModel: model.chatModel,
    contextLength: model.contextLength,
    defaultModel: false,
    apiKey: '',
    clearApiKey: false
  })
  drawerVisible.value = true
}

const clearDiscoveredModels = () => {
  availableModels.value = []
}

const discoverModels = async () => {
  if (!await formRef.value?.validateField(['providerId']).then(() => true).catch(() => false)) return
  discovering.value = true
  try {
    const response: any = await discoverChatModels({
      modelId: editingId.value,
      providerId: form.providerId || undefined,
      apiKey: form.apiKey
    })
    if (!response) return
    availableModels.value = response.data || []
    if (!availableModels.value.includes(form.chatModel)) form.chatModel = ''
    if (availableModels.value.length) {
      ElMessage.success(`已拉取 ${availableModels.value.length} 个聊天模型`)
    } else {
      ElMessage.info('服务未返回可用的聊天模型')
    }
  } catch {
    ElMessage.error('拉取聊天模型失败，请检查服务地址和 API Key')
  } finally {
    discovering.value = false
  }
}

const resetForm = () => {
  formRef.value?.clearValidate()
  Object.assign(form, emptyModel())
  apiKeyConfigured.value = false
  availableModels.value = []
}

const saveModel = async () => {
  if (!await formRef.value?.validate().catch(() => false)) return
  saving.value = true
  try {
    const response: any = editingId.value === null
      ? await createChatModel(form)
      : await updateChatModel(editingId.value, form)
    if (!response) return
    ElMessage.success('聊天模型已保存')
    drawerVisible.value = false
    await loadModels()
  } catch {
    ElMessage.error('保存聊天模型失败')
  } finally {
    saving.value = false
  }
}

const removeModel = async (model: ChatModel) => {
  try {
    await ElMessageBox.confirm(`确定删除聊天模型“${model.name}”吗？`, '删除确认', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await deleteChatModel(model.id)
    ElMessage.success('聊天模型已删除')
    await loadModels()
  } catch {
    ElMessage.error('删除失败；被 AI 配置引用的模型不能删除')
  }
}

const setDefaultModel = async (model: ChatModel) => {
  if (model.defaultModel || settingDefaultId.value !== null) return
  settingDefaultId.value = model.id
  try {
    const response = await updateChatModel(model.id, {
      name: model.name,
      providerId: model.providerId,
      chatModel: model.chatModel,
      contextLength: model.contextLength,
      defaultModel: true
    })
    if (!response) return
    ElMessage.success(`已将“${model.name}”设为默认聊天模型`)
    await loadModels()
  } catch {
    ElMessage.error('设置默认聊天模型失败')
  } finally {
    settingDefaultId.value = null
  }
}

const handleRowAction = (command: string, model: ChatModel) => {
  if (command === 'edit') openEdit(model)
  else if (command === 'copy') openCopy(model)
  else if (command === 'delete') void removeModel(model)
  else if (command === 'set-default') void setDefaultModel(model)
}

const editApiKey = async (model: ChatModel) => {
  editingApiKeyModel.value = model
  apiKeyValue.value = ''
  apiKeyDrawerVisible.value = true
  try {
    const response: any = await getChatModelApiKey(model.id)
    if (response) apiKeyValue.value = response.data || ''
  } catch {
    apiKeyDrawerVisible.value = false
    ElMessage.error('读取 API Key 失败')
  }
}

const saveApiKey = async () => {
  const model = editingApiKeyModel.value
  if (!model) return
  apiKeySaving.value = true
  try {
    await updateChatModelApiKey(model.id, apiKeyValue.value)
    model.apiKeyConfigured = Boolean(apiKeyValue.value.trim())
    ElMessage.success('API Key 已更新')
    apiKeyDrawerVisible.value = false
  } catch {
    ElMessage.error('更新 API Key 失败')
  } finally {
    apiKeySaving.value = false
  }
}

const copyApiKey = async () => {
  if (!apiKeyValue.value) return
  try {
    await navigator.clipboard.writeText(apiKeyValue.value)
    ElMessage.success('API Key 已复制')
  } catch {
    ElMessage.error('复制 API Key 失败，请检查浏览器剪贴板权限')
  }
}

const loadProviders = async () => {
  try {
    const response: any = await getModelProviders()
    if (response) providers.value = response.data || []
  } catch {
    ElMessage.error('加载供应商列表失败')
  }
}

onMounted(() => {
  void loadProviders()
  void loadModels()
})
</script>

<style scoped>
.chat-models-page { max-width: 1180px; margin: 0 auto; }
.chat-models-page--embedded { width: 100%; max-width: none; margin: 0; box-sizing: border-box; }
.models-card { border-radius: 12px; }
.models-card--embedded { border: 0; border-radius: 0; }
.card-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.card-header h2 { margin: 0; color: var(--ink-900); font-size: 20px; }
.card-header p { margin: 6px 0 0; color: var(--ink-500); font-size: 13px; }
.header-actions { display: flex; align-items: center; gap: 16px; }
.model-filters { display: grid; grid-template-columns: minmax(220px, 1fr) repeat(2, minmax(150px, 200px)) auto auto; gap: 12px; margin: 16px 0; }
.is-clickable { cursor: pointer; }
.model-table-scroll :deep(.el-table) { width: 100%; }
.model-management-panel { padding: 12px; border: 1px solid var(--line); border-radius: 8px; background: var(--surface); }
.model-table-panel { padding: 0; }
.model-table-panel :deep(.el-pagination) { margin-top: 12px; }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 24px; }
.model-picker { display: flex; width: 100%; gap: 8px; }
.model-picker :deep(.el-select) { width: auto; min-width: 0; flex: 1; }
.form-grid :deep(.el-select) { width: 100%; }
.form-grid :deep(.el-input-number) { width: 100%; }
.field-hint { display: block; margin-top: 5px; color: var(--ink-500); font-size: 12px; line-height: 1.5; }
.form-grid :deep(.el-checkbox) { display: flex; margin-top: 8px; }
@media (max-width: 680px) {
  .card-header { display: block; }
  .header-actions { margin-top: 12px; }
  .form-grid { grid-template-columns: 1fr; }
  .model-filters { grid-template-columns: 1fr; }
}

.drawer-header-row { display: flex; justify-content: space-between; align-items: center; width: 100%; }
.drawer-title { font-size: 16px; font-weight: 600; color: var(--ink-900); }
.drawer-footer { display: flex; justify-content: flex-end; align-items: center; gap: 12px; }

:global(.model-edit-drawer .el-drawer__header),
:global(.api-key-drawer .el-drawer__header) {
  margin-bottom: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}
.provider-cell { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.provider-cell-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.provider-cell-url { color: var(--ink-500); font-size: 12px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.unlinked-provider { color: var(--ink-500); cursor: default; }
</style>
