<template>
  <div class="providers-page" :class="{ 'providers-page--embedded': embedded }">
    <component
      :is="embedded ? 'div' : 'el-card'"
      v-loading="loading"
      class="models-card"
      :class="{ 'models-card--embedded': embedded }"
    >
      <div class="model-management-panel">
        <div class="card-header">
          <div>
            <h2 v-if="!embedded">供应商管理</h2>
            <p>统一维护服务提供方、服务地址和 API Key，模型配置通过下拉选择供应商复用这些信息。</p>
          </div>
          <div class="header-actions">
            <el-button type="primary" @click="openCreate">新增供应商</el-button>
          </div>
        </div>

        <el-form class="model-filters" @submit.prevent>
          <el-input
            v-model="searchKeyword"
            clearable
            placeholder="搜索供应商名称、服务地址或备注"
            @keyup.enter="searchProviders"
          />
          <el-select v-model="providerTypeFilter" clearable placeholder="全部提供方类型">
            <el-option
              v-for="option in providerTypeOptions()"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <el-select v-model="apiKeyFilter" clearable placeholder="全部 API Key 状态">
            <el-option label="已配置" value="configured" />
            <el-option label="未配置" value="unconfigured" />
          </el-select>
          <el-button type="primary" @click="searchProviders">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </el-form>

        <div class="model-table-panel">
          <div class="table-scroll-wrapper model-table-scroll">
            <el-table :data="providers" empty-text="暂无供应商" stripe resizable border>
              <el-table-column prop="name" label="供应商名称" min-width="180" show-overflow-tooltip resizable />
              <el-table-column label="提供方类型" min-width="150" resizable>
                <template #default="{ row }">{{ providerTypeLabel(row.providerType) }}</template>
              </el-table-column>
              <el-table-column prop="baseUrl" label="服务地址" min-width="220" show-overflow-tooltip resizable />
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
              <el-table-column label="已绑定模型" min-width="330" resizable>
                <template #default="{ row }">
                  <span>聊天 {{ row.chatModelCount }} · 向量 {{ row.vectorModelCount }} · 重排 {{ row.rerankModelCount }} · 语音合成 {{ row.ttsModelCount }} · 语音识别 {{ row.asrModelCount }} · 音乐生成 {{ row.musicModelCount }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip resizable />
              <el-table-column label="操作" width="80" fixed="right" align="center" resizable>
                <template #default="{ row }">
                  <TableRowActions
                    :items="rowActions"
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
            @change="loadProviders"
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
          <strong class="drawer-title">{{ editingId === null ? '新增供应商' : '编辑供应商' }}</strong>
          <el-button link aria-label="关闭" title="关闭" @click="drawerVisible = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </template>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <div class="form-grid">
          <el-form-item label="供应商名称" prop="name">
            <el-input v-model="form.name" maxlength="128" placeholder="例如：生产 OpenAI 网关" />
          </el-form-item>
          <el-form-item label="提供方类型" prop="providerType">
            <el-select v-model="form.providerType">
              <el-option
                v-for="option in providerTypeOptions()"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
            <small class="field-hint">决定该供应商可被哪些模型引用，以及调用时使用的协议。</small>
          </el-form-item>
          <el-form-item label="服务地址" prop="baseUrl" class="full-width">
            <el-input v-model="form.baseUrl" maxlength="512" placeholder="http://host:port/v1" />
            <small class="field-hint">已绑定该供应商的模型会自动同步此地址，无需逐个修改。</small>
          </el-form-item>
          <el-form-item label="API Key" prop="apiKey" class="full-width">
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
            <small class="field-hint">修改密钥后，未单独配置密钥的已绑定模型会跟随更新。</small>
          </el-form-item>
          <el-form-item label="备注" prop="remark" class="full-width">
            <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="512" show-word-limit />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="drawerVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveProvider">保存</el-button>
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
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Close, CopyDocument, Delete, Edit } from '@element-plus/icons-vue'
import {
  createModelProvider,
  deleteModelProvider,
  getModelProviderApiKey,
  getModelProviderPage,
  updateModelProvider,
  updateModelProviderApiKey
} from '@/api'
import TableRowActions, { type TableRowAction } from '@/components/TableRowActions.vue'
import { exactProviderId, providerTypeLabel, providerTypeOptions, uniqueCopyName, type ModelProvider } from '@/utils/modelProviders'

defineProps<{ embedded?: boolean }>()

const emptyProvider = () => ({
  name: '',
  providerType: 'openai',
  baseUrl: '',
  apiKey: '',
  clearApiKey: false,
  remark: ''
})

const providers = ref<ModelProvider[]>([])
const page = ref(1)
const pageSize = ref(15)
const total = ref(0)
const searchKeyword = ref('')
const providerTypeFilter = ref('')
const apiKeyFilter = ref('')
const form = reactive(emptyProvider())
const formRef = ref<FormInstance>()
const loading = ref(false)
const saving = ref(false)
const drawerVisible = ref(false)
const editingId = ref<string | null>(null)
const apiKeyConfigured = ref(false)
const apiKeyDrawerVisible = ref(false)
const apiKeyValue = ref('')
const apiKeySaving = ref(false)
const editingApiKeyProvider = ref<ModelProvider | null>(null)

const rowActions: TableRowAction[] = [
  { command: 'edit', label: '编辑', icon: Edit },
  { command: 'copy', label: '复制', icon: CopyDocument },
  { command: 'delete', label: '删除', icon: Delete, danger: true }
]

const validUrl = (_rule: unknown, value: string, callback: (error?: Error) => void) => {
  try {
    const url = new URL(value)
    if (url.protocol === 'http:' || url.protocol === 'https:') return callback()
  } catch {
    // Validation below reports malformed URLs.
  }
  callback(new Error('请输入有效的 HTTP 或 HTTPS 地址'))
}

const rules: FormRules = {
  name: [{ required: true, message: '请输入供应商名称', trigger: 'blur' }],
  providerType: [{ required: true, message: '请选择提供方类型', trigger: 'change' }],
  baseUrl: [{ required: true, validator: validUrl, trigger: 'blur' }]
}

const loadProviders = async () => {
  loading.value = true
  try {
    const response: any = await getModelProviderPage({
      page: page.value,
      pageSize: pageSize.value,
      keyword: searchKeyword.value.trim() || undefined,
      providerType: providerTypeFilter.value || undefined,
      apiKeyStatus: apiKeyFilter.value || undefined
    })
    if (response) {
      providers.value = (response.data.records || []).map((provider: ModelProvider) => ({
        ...provider,
        id: exactProviderId(provider.id)
      }))
      total.value = response.data.total
      const lastPage = Math.max(1, Math.ceil(total.value / pageSize.value))
      if (page.value > lastPage) {
        page.value = lastPage
        await loadProviders()
      }
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载供应商失败')
  } finally {
    loading.value = false
  }
}

const searchProviders = () => {
  page.value = 1
  void loadProviders()
}

const resetFilters = () => {
  searchKeyword.value = ''
  providerTypeFilter.value = ''
  apiKeyFilter.value = ''
  page.value = 1
  void loadProviders()
}

const openCreate = () => {
  editingId.value = null
  apiKeyConfigured.value = false
  Object.assign(form, emptyProvider())
  drawerVisible.value = true
}

const openEdit = (provider: ModelProvider) => {
  editingId.value = provider.id
  apiKeyConfigured.value = provider.apiKeyConfigured
  Object.assign(form, {
    name: provider.name,
    providerType: provider.providerType,
    baseUrl: provider.baseUrl,
    apiKey: '',
    clearApiKey: false,
    remark: provider.remark || ''
  })
  drawerVisible.value = true
}

const openCopy = (provider: ModelProvider) => {
  editingId.value = null
  apiKeyConfigured.value = false
  Object.assign(form, {
    name: uniqueCopyName(provider.name, providers.value.map(item => item.name)),
    providerType: provider.providerType,
    baseUrl: provider.baseUrl,
    apiKey: '',
    clearApiKey: false,
    remark: provider.remark || ''
  })
  drawerVisible.value = true
}

const resetForm = () => {
  formRef.value?.clearValidate()
  Object.assign(form, emptyProvider())
  apiKeyConfigured.value = false
}

const saveProvider = async () => {
  if (!await formRef.value?.validate().catch(() => false)) return
  saving.value = true
  try {
    const response: any = editingId.value === null
      ? await createModelProvider(form)
      : await updateModelProvider(editingId.value, form)
    if (!response) return
    ElMessage.success('供应商已保存')
    drawerVisible.value = false
    await loadProviders()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '保存供应商失败')
  } finally {
    saving.value = false
  }
}

const removeProvider = async (provider: ModelProvider) => {
  try {
    await ElMessageBox.confirm(
      `确定删除供应商“${provider.name}”吗？已绑定该供应商的模型不能保留。`,
      '删除确认',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteModelProvider(provider.id)
    ElMessage.success('供应商已删除')
    await loadProviders()
  } catch {
    ElMessage.error('删除失败；已被模型引用的供应商不能删除')
  }
}

const handleRowAction = (command: string, provider: ModelProvider) => {
  if (command === 'edit') openEdit(provider)
  else if (command === 'copy') openCopy(provider)
  else if (command === 'delete') void removeProvider(provider)
}

const editApiKey = async (provider: ModelProvider) => {
  editingApiKeyProvider.value = provider
  apiKeyValue.value = ''
  apiKeyDrawerVisible.value = true
  try {
    const response: any = await getModelProviderApiKey(provider.id)
    if (response) apiKeyValue.value = response.data || ''
  } catch {
    apiKeyDrawerVisible.value = false
    ElMessage.error('读取 API Key 失败')
  }
}

const saveApiKey = async () => {
  const provider = editingApiKeyProvider.value
  if (!provider) return
  apiKeySaving.value = true
  try {
    await updateModelProviderApiKey(provider.id, apiKeyValue.value)
    provider.apiKeyConfigured = Boolean(apiKeyValue.value.trim())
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

onMounted(loadProviders)
</script>

<style scoped>
.providers-page { max-width: 1180px; margin: 0 auto; }
.providers-page--embedded { width: 100%; max-width: none; margin: 0; box-sizing: border-box; }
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
.form-grid .full-width { grid-column: 1 / -1; }
.form-grid :deep(.el-select) { width: 100%; }
.form-grid :deep(.el-checkbox) { display: flex; margin-top: 8px; }
.field-hint { display: block; margin-top: 5px; color: var(--ink-500); font-size: 12px; line-height: 1.5; }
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
</style>
