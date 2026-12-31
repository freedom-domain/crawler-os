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
              <el-table-column label="已绑定模型" min-width="100" align="center" resizable>
                <template #default="{ row }">{{ boundModelCount(row) }}</template>
              </el-table-column>
              <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip resizable />
              <el-table-column label="操作" width="80" fixed="right" align="center" resizable>
                <template #default="{ row }">
                  <TableRowActions
                    :items="rowActionsFor(row)"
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

    <!-- audio.cpp 模型管理抽屉：列出服务端已注册模型的加载状态，支持单个加载/卸载与全部卸载 -->
    <el-drawer
      v-model="audioCppDrawerVisible"
      direction="rtl"
      size="min(720px, 94vw)"
      :show-close="false"
      :close-on-click-modal="false"
      append-to-body
      class="model-edit-drawer"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">audio.cpp 模型管理</strong>
          <el-button link aria-label="关闭" title="关闭" @click="audioCppDrawerVisible = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
      </template>

      <div class="audio-cpp-toolbar">
        <span class="field-hint audio-cpp-hint">
          {{ audioCppProvider ? `${audioCppProvider.name} · ${audioCppProvider.baseUrl}` : '' }}
          加载需 audio.cpp 服务端以 --ui-management 启动；卸载后模型在下次请求时自动重载。
        </span>
        <div class="audio-cpp-toolbar-actions">
          <el-button type="primary" :icon="Plus" @click="openAudioCppAdd">新增模型</el-button>
          <el-button :icon="Refresh" :loading="audioCppLoading" @click="loadAudioCppModels">刷新</el-button>
          <el-button :icon="RefreshRight" :loading="audioCppSyncing" @click="handleSyncAudioCpp">同步/恢复</el-button>
          <el-button
            type="warning"
            plain
            :loading="audioCppUnloadingAll"
            :disabled="!audioCppModels.some(model => model.loaded)"
            @click="handleUnloadAllAudioCpp"
          >
            全部卸载
          </el-button>
        </div>
      </div>

      <el-table
        :data="audioCppModels"
        v-loading="audioCppLoading"
        empty-text="服务端暂无已注册模型"
        stripe
        border
        size="small"
      >
        <el-table-column prop="id" label="模型 ID" min-width="150" show-overflow-tooltip />
        <el-table-column label="任务" width="110" align="center">
          <template #default="{ row }">{{ audioCppTaskLabel(row.task) }}</template>
        </el-table-column>
        <el-table-column prop="mode" label="模式" width="90" align="center">
          <template #default="{ row }">{{ row.mode || '—' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.loaded ? 'success' : 'info'" size="small" effect="light">
              {{ row.loaded ? '已加载' : '未加载' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="130" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              :loading="audioCppActionId === row.id"
              :disabled="row.loaded || !!audioCppActionId"
              @click="handleLoadAudioCppModel(row)"
            >
              加载
            </el-button>
            <el-button
              link
              type="danger"
              size="small"
              :loading="audioCppActionId === row.id"
              :disabled="!row.loaded || !!audioCppActionId"
              @click="handleUnloadAudioCppModel(row)"
            >
              卸载
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <!-- 新增 audio.cpp 模型弹窗：填写服务端本地路径与家族/任务/模式，注册并加载 -->
    <el-dialog
      v-model="audioCppAddVisible"
      title="新增 audio.cpp 模型"
      width="min(560px, 94vw)"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-form
        ref="audioCppAddFormRef"
        :model="audioCppAddForm"
        :rules="audioCppAddRules"
        label-position="top"
      >
        <el-form-item label="模型 ID" prop="id">
          <el-input v-model="audioCppAddForm.id" maxlength="128" placeholder="服务端唯一标识，如 my-tts" />
          <small class="field-hint">推理请求时作为 model 传入；若与已有 ID 相同，将按下方新参数重配置该模型。</small>
        </el-form-item>
        <el-form-item label="模型路径" prop="path">
          <el-input
            v-model="audioCppAddForm.path"
            maxlength="1024"
            placeholder="audio.cpp 服务端本地路径，如 /models/pocket-tts 或 /models/x.gguf"
          />
          <small class="field-hint">GGUF 文件或完整模型包目录，须是 audio.cpp 服务端可访问的路径（非本机浏览器路径）。</small>
        </el-form-item>
        <el-form-item label="模型家族" prop="family">
          <el-input v-model="audioCppAddForm.family" maxlength="128" placeholder="如 pocket_tts、qwen3_asr" />
          <small class="field-hint">模型家族实现名（family），决定加载器；须与模型文档一致。</small>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="任务" prop="task">
              <el-select v-model="audioCppAddForm.task" style="width: 100%">
                <el-option
                  v-for="(label, task) in AUDIOCPP_TASK_LABELS"
                  :key="task"
                  :label="`${label}（${task}）`"
                  :value="task"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="模式" prop="mode">
              <el-select v-model="audioCppAddForm.mode" style="width: 100%">
                <el-option label="离线（offline）" value="offline" />
                <el-option label="流式（streaming）" value="streaming" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="设备索引（可选）" prop="device">
          <el-input-number
            v-model="audioCppAddForm.device"
            :min="0"
            :controls="false"
            placeholder="留空用服务端默认"
            style="width: 100%"
          />
          <small class="field-hint">后端设备索引（如 GPU 0）；留空使用服务端默认设备。</small>
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="drawer-footer">
          <el-button @click="audioCppAddVisible = false">取消</el-button>
          <el-button type="primary" :loading="audioCppAddSaving" @click="saveAudioCppAdd">新增并加载</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Close, CopyDocument, Cpu, Delete, Edit, Plus, Refresh, RefreshRight } from '@element-plus/icons-vue'
import {
  addAudioCppModel,
  createModelProvider,
  deleteModelProvider,
  getAudioCppModels,
  getModelProviderApiKey,
  getModelProviderPage,
  loadAudioCppModel,
  syncAudioCppModels,
  unloadAllAudioCppModels,
  unloadAudioCppModel,
  updateModelProvider,
  updateModelProviderApiKey
} from '@/api'
import TableRowActions, { type TableRowAction } from '@/components/TableRowActions.vue'
import {
  exactProviderId,
  isAudioCppProvider,
  providerTypeLabel,
  providerTypeOptions,
  uniqueCopyName,
  type ModelProvider
} from '@/utils/modelProviders'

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

/** 已绑定模型总数：各类型（聊天/向量/重排/语音合成/语音识别/音乐生成）数量之和，列表仅展示总数 */
const boundModelCount = (provider: ModelProvider): number =>
  (provider.chatModelCount || 0) + (provider.vectorModelCount || 0) + (provider.rerankModelCount || 0)
  + (provider.ttsModelCount || 0) + (provider.asrModelCount || 0) + (provider.musicModelCount || 0)

const rowActionsFor = (provider: ModelProvider): TableRowAction[] => {
  const actions: TableRowAction[] = [
    { command: 'edit', label: '编辑', icon: Edit },
    { command: 'copy', label: '复制', icon: CopyDocument }
  ]
  // audio.cpp 供应商支持查看服务端模型加载状态并加载/卸载模型
  if (isAudioCppProvider(provider.providerType)) {
    actions.push({ command: 'models', label: '模型管理', icon: Cpu })
  }
  actions.push({ command: 'delete', label: '删除', icon: Delete, danger: true })
  return actions
}

/* ------------------------------ audio.cpp 模型加载/卸载 ------------------------------ */
interface AudioCppModel {
  id: string
  family: string
  task: string
  mode: string
  loaded: boolean
  configured: boolean
  path: string
  device?: number | null
}

/** audio.cpp 任务代码 → 可读名称（列表展示用）；未知代码原样显示 */
const AUDIOCPP_TASK_LABELS: Record<string, string> = {
  tts: '语音合成',
  clon: '语音克隆',
  vc: '声音转换',
  s2s: '语音对话',
  asr: '语音识别',
  align: '强制对齐',
  vad: '语音活动检测',
  diar: '说话人分离',
  sep: '音频分离',
  music: '音乐生成',
  gen: '音频生成',
  cls: '音频分类',
  wake: '唤醒词检测',
  spk: '说话人嵌入',
  turn: '轮次检测',
  midi: '音频转 MIDI',
  vdes: '语音设计'
}
const audioCppTaskLabel = (task: string) => AUDIOCPP_TASK_LABELS[task] || task || '—'

const audioCppDrawerVisible = ref(false)
const audioCppProvider = ref<ModelProvider | null>(null)
const audioCppModels = ref<AudioCppModel[]>([])
const audioCppLoading = ref(false)
/** 当前正在加载/卸载的模型 ID：操作期间禁用全部加载/卸载按钮，避免并发操作 */
const audioCppActionId = ref('')
const audioCppUnloadingAll = ref(false)

const openAudioCppDrawer = (provider: ModelProvider) => {
  audioCppProvider.value = provider
  audioCppModels.value = []
  audioCppDrawerVisible.value = true
  void loadAudioCppModels()
}

const loadAudioCppModels = async () => {
  const provider = audioCppProvider.value
  if (!provider) return
  audioCppLoading.value = true
  try {
    const response: any = await getAudioCppModels(provider.id)
    audioCppModels.value = response?.data || []
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppLoading.value = false
  }
}

const handleLoadAudioCppModel = async (model: AudioCppModel) => {
  const provider = audioCppProvider.value
  if (!provider) return
  audioCppActionId.value = model.id
  try {
    const response: any = await loadAudioCppModel(provider.id, model.id)
    const data = response?.data
    ElMessage.success(data?.reconfigured
      ? `模型「${model.id}」已按新配置重新加载`
      : `模型「${model.id}」已加载`)
    await loadAudioCppModels()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppActionId.value = ''
  }
}

const handleUnloadAudioCppModel = async (model: AudioCppModel) => {
  const provider = audioCppProvider.value
  if (!provider) return
  audioCppActionId.value = model.id
  try {
    await unloadAudioCppModel(provider.id, model.id)
    ElMessage.success(`模型「${model.id}」已卸载`)
    await loadAudioCppModels()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppActionId.value = ''
  }
}

const handleUnloadAllAudioCpp = async () => {
  const provider = audioCppProvider.value
  if (!provider) return
  try {
    await ElMessageBox.confirm(
      '确定卸载 audio.cpp 服务当前已加载的全部模型吗？正在推理的模型将在当前请求完成后卸载，下次请求会自动重载。',
      '全部卸载',
      { type: 'warning' }
    )
  } catch {
    return
  }
  audioCppUnloadingAll.value = true
  try {
    const response: any = await unloadAllAudioCppModels(provider.id)
    const count = response?.data?.unloaded?.length || 0
    ElMessage.success(count ? `已卸载 ${count} 个模型` : '当前没有已加载的模型')
    await loadAudioCppModels()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppUnloadingAll.value = false
  }
}

/* 同步/恢复：双向对账——备份中缺失的模型重新注册到服务端；服务端有而备份没有的模型（全部，含 server.json 配置的）补录进数据库 */
const audioCppSyncing = ref(false)

const handleSyncAudioCpp = async () => {
  const provider = audioCppProvider.value
  if (!provider) return
  audioCppSyncing.value = true
  try {
    const response: any = await syncAudioCppModels(provider.id)
    const restored: string[] = response?.data?.restored || []
    const mirrored: string[] = response?.data?.mirrored || []
    const failed: string[] = response?.data?.failed || []
    const done: string[] = []
    if (restored.length) done.push(`恢复 ${restored.length} 个（${restored.join('、')}）`)
    if (mirrored.length) done.push(`补录 ${mirrored.length} 个（${mirrored.join('、')}）`)
    if (failed.length) {
      ElMessage.warning(
        `${failed.length} 个失败：${failed.join('；')}` + (done.length ? `；已完成：${done.join('，')}` : '')
      )
    } else if (done.length) {
      ElMessage.success(`已对齐：${done.join('，')}`)
    } else {
      ElMessage.info('模型服务与数据库已一致，无需同步')
    }
    await loadAudioCppModels()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppSyncing.value = false
  }
}

/* 新增模型弹窗：注册并加载一个服务端尚未配置的模型 */
const audioCppAddVisible = ref(false)
const audioCppAddSaving = ref(false)
const audioCppAddFormRef = ref<FormInstance>()
const audioCppAddForm = reactive({
  id: '',
  path: '',
  family: '',
  task: 'tts',
  mode: 'offline',
  device: undefined as number | undefined
})
const audioCppAddRules: FormRules = {
  id: [{ required: true, message: '请输入模型 ID', trigger: 'blur' }],
  path: [{ required: true, message: '请输入模型路径', trigger: 'blur' }],
  family: [{ required: true, message: '请输入模型家族', trigger: 'blur' }],
  task: [{ required: true, message: '请选择任务', trigger: 'change' }],
  mode: [{ required: true, message: '请选择模式', trigger: 'change' }]
}

const openAudioCppAdd = () => {
  audioCppAddFormRef.value?.clearValidate()
  Object.assign(audioCppAddForm, {
    id: '',
    path: '',
    family: '',
    task: 'tts',
    mode: 'offline',
    device: undefined
  })
  audioCppAddVisible.value = true
}

const saveAudioCppAdd = async () => {
  const provider = audioCppProvider.value
  if (!provider) return
  if (!await audioCppAddFormRef.value?.validate().catch(() => false)) return
  audioCppAddSaving.value = true
  try {
    const payload: {
      providerId: string
      id: string
      path: string
      family: string
      task: string
      mode: string
      device?: number
    } = {
      providerId: provider.id,
      id: audioCppAddForm.id.trim(),
      path: audioCppAddForm.path.trim(),
      family: audioCppAddForm.family.trim(),
      task: audioCppAddForm.task,
      mode: audioCppAddForm.mode
    }
    if (Number.isFinite(audioCppAddForm.device)) payload.device = audioCppAddForm.device
    const response: any = await addAudioCppModel(payload)
    ElMessage.success(response?.data?.reconfigured
      ? `模型「${payload.id}」已按新配置重新加载`
      : `模型「${payload.id}」已新增并加载`)
    audioCppAddVisible.value = false
    await loadAudioCppModels()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    audioCppAddSaving.value = false
  }
}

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
  else if (command === 'models') openAudioCppDrawer(provider)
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

/* audio.cpp 模型管理抽屉：顶部提示 + 操作按钮，下方模型表格 */
.audio-cpp-toolbar { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; margin-bottom: 12px; }
.audio-cpp-hint { margin-top: 0; flex: 1; }
.audio-cpp-toolbar-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }

:global(.model-edit-drawer .el-drawer__header),
:global(.api-key-drawer .el-drawer__header) {
  margin-bottom: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--line);
}
</style>
