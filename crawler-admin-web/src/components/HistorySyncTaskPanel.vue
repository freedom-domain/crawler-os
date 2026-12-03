<template>
  <div class="history-sync-panel">
    <el-dialog
      v-model="concurrencyDialogVisible"
      title="历史行情同步设置"
      width="min(620px, 94vw)"
      :close-on-click-modal="!concurrencySaving"
      :close-on-press-escape="!concurrencySaving"
    >
      <div v-loading="concurrencyLoading" class="concurrency-settings">
        <section class="concurrency-section">
          <div class="section-heading">
            <h3>同步速度</h3>
            <p>设置同步任务的处理规模、行情请求节奏和单次拉取的时间跨度。</p>
          </div>
          <div class="concurrency-fields">
            <div class="concurrency-field">
              <label for="history-sync-concurrency">任务并发数</label>
              <div class="field-control">
                <el-input-number
                  id="history-sync-concurrency"
                  v-model="concurrency"
                  :min="1"
                  :max="20"
                  :step="1"
                  controls-position="right"
                  :disabled="concurrencyLoading || concurrencySaving"
                  aria-label="历史行情任务并发数"
                />
                <span class="field-unit">个任务</span>
              </div>
              <p class="field-hint">同时处理的标的数量，范围为 1–20；并发越高，请求压力也越大。</p>
            </div>
            <div class="concurrency-field">
              <label for="history-sync-interval">请求间隔</label>
              <div class="field-control">
                <el-input-number
                  id="history-sync-interval"
                  v-model="requestIntervalMillis"
                  :min="0"
                  :max="60000"
                  :step="100"
                  controls-position="right"
                  :disabled="concurrencyLoading || concurrencySaving"
                  aria-label="历史行情请求间隔毫秒"
                />
                <span class="field-unit">毫秒</span>
              </div>
              <p class="field-hint">相邻请求至少间隔此时长；设为 0 表示不限制，默认 1,000 毫秒。</p>
            </div>
            <div class="concurrency-field">
              <label for="history-sync-chunk-days">单次拉取跨度</label>
              <div class="field-control">
                <el-input-number
                  id="history-sync-chunk-days"
                  v-model="chunkDays"
                  :min="30"
                  :max="366"
                  :step="1"
                  controls-position="right"
                  :disabled="concurrencyLoading || concurrencySaving"
                  aria-label="历史行情单次拉取跨度天数"
                />
                <span class="field-unit">天</span>
              </div>
              <p class="field-hint">
                每段历史行情请求覆盖的时间跨度，范围为 30–366 天，默认 365（约一年一段）。
                跨度越小，被限流或出错时需要重做的数据越少，但请求总数更多；跨度越大请求更少，受接口单次返回条数上限约束。
                区间过长导致分段过多时，会自动放大实际跨度（单个标的单次查询最多 250 段）。
              </p>
            </div>
          </div>
        </section>

        <section class="concurrency-section provider-section">
          <div class="section-heading">
            <h3>行情数据源</h3>
            <p>选择历史行情同步时可使用的数据源，至少启用一个。</p>
          </div>
          <el-checkbox-group
            v-model="providers"
            class="provider-options"
            :disabled="concurrencyLoading || concurrencySaving"
            aria-label="启用的历史行情 API"
          >
            <el-checkbox v-for="option in providerOptions" :key="option.value" :value="option.value">
              {{ option.label }}
            </el-checkbox>
          </el-checkbox-group>
        </section>
      </div>
      <template #footer>
        <el-button :disabled="concurrencySaving" @click="concurrencyDialogVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="concurrencySaving"
          :disabled="concurrencyLoading || (
            concurrency === savedConcurrency
            && sameProviders(providers, savedProviders)
            && requestIntervalMillis === savedRequestIntervalMillis
            && chunkDays === savedChunkDays
          )"
          @click="saveConcurrency"
        >保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="dialogVisible"
      :title="instrumentType === 'FUND' ? '基金历史行情同步记录' : '股票历史行情同步记录'"
      width="min(1000px, 96vw)"
      destroy-on-close
      @closed="stopPolling"
    >
      <template v-if="task">
        <div class="task-summary">
          <div class="task-status">
            <el-tag :type="taskStatusType(task.status)">{{ taskStatusLabel(task.status) }}</el-tag>
            <span>任务 #{{ task.id }} · 创建于 {{ dateTime(task.createdAt) }}</span>
          </div>
          <el-progress :percentage="progress" :status="task.status === 'FAILED' ? 'exception' : undefined" />
          <div class="task-counts">
            <span>总计 {{ task.totalCount }} 项</span>
            <span>已完成 {{ task.finishedCount }} 项</span>
            <span class="success-count">成功 {{ task.successCount }} 项</span>
            <span class="failed-count">失败 {{ task.failedCount }} 项</span>
            <span>已取消 {{ task.cancelledCount }} 项</span>
          </div>
          <p v-if="task.message" class="task-message">{{ task.message }}</p>
        </div>

        <div class="item-filters">
          <el-select
            v-model="itemStatus"
            class="item-filter-status"
            placeholder="全部状态"
            aria-label="按标的同步状态筛选"
            @change="onItemFilterChange"
          >
            <el-option
              v-for="option in itemStatusOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <el-input
            v-model="itemKeyword"
            class="item-filter-keyword"
            placeholder="按代码或名称筛选"
            clearable
            aria-label="按代码或名称筛选标的"
            @keyup.enter="onItemFilterChange"
            @clear="onItemFilterChange"
          >
            <template #append>
              <el-button :icon="Search" @click="onItemFilterChange">筛选</el-button>
            </template>
          </el-input>
        </div>
        <div class="table-scroll-wrapper">
          <el-table :data="task.items" stripe resizable border max-height="48vh" v-loading="loadingTask">
            <el-table-column label="类型" width="100" resizable>
              <template #default="{ row }">{{ row.fundType === 'ONSHORE' ? '场内基金' : row.fundType === 'OFFSHORE' ? '场外基金' : '股票' }}</template>
            </el-table-column>
            <el-table-column prop="code" label="代码" width="110" resizable />
            <el-table-column prop="name" label="名称" min-width="150" show-overflow-tooltip resizable />
            <el-table-column label="同步状态" width="110" resizable>
              <template #default="{ row }">
                <el-tag :type="taskStatusType(row.status)" size="small">{{ taskStatusLabel(row.status) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="数据点数" width="110" align="right" resizable>
              <template #default="{ row }">{{ row.pointCount ?? '—' }}</template>
            </el-table-column>
            <el-table-column prop="message" label="同步结果 / 错误" min-width="230" show-overflow-tooltip resizable>
              <template #default="{ row }">{{ row.message || '等待处理' }}</template>
            </el-table-column>
            <el-table-column label="开始时间" min-width="170" resizable>
              <template #default="{ row }">{{ dateTime(row.startedAt) }}</template>
            </el-table-column>
            <el-table-column label="完成时间" min-width="170" resizable>
              <template #default="{ row }">{{ dateTime(row.finishedAt) }}</template>
            </el-table-column>
            <template #empty>
              <el-empty :description="filtersActive ? '没有符合筛选条件的标的' : '该目录当前没有可同步的标的'" />
            </template>
          </el-table>
        </div>
        <el-pagination
          v-if="task.itemTotal > 0"
          class="task-pagination"
          v-model:current-page="itemPage"
          v-model:page-size="itemPageSize"
          :total="task.itemTotal"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          @current-change="loadCurrentTask"
          @size-change="onPageSizeChange"
        />
      </template>
      <el-empty v-else description="尚无同步任务" />
      <template #footer>
        <el-button
          v-if="task && isActive(task.status)"
          type="danger"
          plain
          :loading="cancelling"
          :disabled="task.status === 'CANCELLING'"
          @click="cancelTask"
        >{{ task.status === 'CANCELLING' ? '正在取消' : '取消任务' }}</el-button>
        <el-button
          v-if="task && isActive(task.status)"
          type="warning"
          plain
          :loading="forceResuming"
          @click="forceResumeTask"
        >强制继续</el-button>
        <el-button
          v-if="canContinue"
          type="primary"
          plain
          :loading="resuming"
          @click="resumeTask"
        >继续同步</el-button>
        <el-button
          v-if="canRetry"
          type="warning"
          plain
          :loading="retrying"
          @click="retryTask"
        >重试</el-button>
        <el-button @click="dialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { confirm } from '@/utils/confirm'
import {
  historySyncConcurrencyGet,
  historySyncConcurrencyUpdate,
  historySyncTaskCancel,
  historySyncTaskGet,
  historySyncTaskLatest,
  historySyncTaskResume,
  historySyncTaskRetry,
  historySyncTaskForceResume,
  historySyncTaskStart
} from '@/api'

type InstrumentType = 'FUND' | 'STOCK'
interface SyncTask {
  id: number
  instrumentType: InstrumentType
  status: string
  totalCount: number
  finishedCount: number
  successCount: number
  failedCount: number
  cancelledCount: number
  message?: string | null
  createdAt: string
  itemTotal: number
  items: Array<{
    id: number
    fundType: string | null
    code: string
    name: string
    status: string
    message: string | null
    pointCount: number | null
    startedAt: string | null
    finishedAt: string | null
  }>
}

const props = defineProps<{ instrumentType: InstrumentType }>()
const concurrencyDialogVisible = ref(false)
const dialogVisible = ref(false)
const starting = ref(false)
const loadingLatest = ref(false)
const loadingTask = ref(false)
const concurrency = ref(1)
const savedConcurrency = ref(1)
const requestIntervalMillis = ref(1000)
const savedRequestIntervalMillis = ref(1000)
const chunkDays = ref(365)
const savedChunkDays = ref(365)
const providers = ref<string[]>(['TENCENT'])
const savedProviders = ref<string[]>(['TENCENT'])
const providerOptions = [
  { label: '腾讯财经', value: 'TENCENT' },
  { label: '东方财富', value: 'EASTMONEY' }
]
const concurrencyLoading = ref(false)
const concurrencySaving = ref(false)
const task = ref<SyncTask | null>(null)
const itemPage = ref(1)
const itemPageSize = ref(10)
// 标的列表筛选条件：切换后随分页与轮询一起保持
const itemStatus = ref('')
const itemKeyword = ref('')
let pollingTimer: ReturnType<typeof setInterval> | undefined
let polling = false

const progress = computed(() => task.value?.totalCount
  ? Math.round(task.value.finishedCount / task.value.totalCount * 100)
  : 100)

const responseData = (response: any): SyncTask | null => response.data || null
const concurrencyResponseData = (response: any): {
  concurrency: number
  providers: string[]
  requestIntervalMillis: number
  chunkDays: number
} => response.data
const sameProviders = (left: string[], right: string[]) =>
  left.length === right.length && left.every(provider => right.includes(provider))
const dateTime = (value: string | null | undefined) => value ? value.replace('T', ' ').slice(0, 19) : '—'
const taskStatusLabel = (status: string) => ({
  PENDING: '等待中',
  RUNNING: '同步中',
  CANCELLING: '正在取消',
  SUCCESS: '成功',
  COMPLETED: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消'
}[status] || status)
const taskStatusType = (status: string) => ({
  PENDING: 'info',
  RUNNING: 'warning',
  CANCELLING: 'warning',
  SUCCESS: 'success',
  COMPLETED: 'success',
  FAILED: 'danger',
  CANCELLED: 'info'
}[status] || 'info')
const isActive = (status?: string) => status === 'PENDING' || status === 'RUNNING' || status === 'CANCELLING'
// 标的（条目）级状态筛选，与表格里的状态标签共用文案
const itemStatusOptions = [
  { value: '', label: '全部状态' },
  ...['PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'CANCELLED']
    .map(value => ({ value, label: taskStatusLabel(value) }))
]
const filtersActive = computed(() => !!itemStatus.value || !!itemKeyword.value.trim())
// 已结束任务里未成功的标的：失败、已取消，以及上一轮没跑到的等待中标的（含中断残留）
const unfinished = computed(() => {
  if (!task.value) return null
  const failed = task.value.failedCount
  const cancelled = task.value.cancelledCount
  const pending = Math.max(
    task.value.totalCount - task.value.successCount - failed - cancelled,
    0
  )
  return { failed, cancelled, pending, total: failed + cancelled + pending }
})
// 继续只补尚未同步的标的（等待中、已取消）；重试把除已成功外的全部重新开始
const canContinue = computed(() => !!unfinished.value
  && !!task.value
  && !isActive(task.value.status)
  && unfinished.value.cancelled + unfinished.value.pending > 0)
const canRetry = computed(() => !!unfinished.value
  && !!task.value
  && !isActive(task.value.status)
  && unfinished.value.total > 0)
const scopeText = computed(() => {
  const counts = unfinished.value
  if (!counts) return ''
  const parts: string[] = []
  if (counts.failed > 0) parts.push(`失败 ${counts.failed}`)
  if (counts.cancelled > 0) parts.push(`已取消 ${counts.cancelled}`)
  if (counts.pending > 0) parts.push(`等待中 ${counts.pending}`)
  return parts.join('、')
})
const continueScopeText = computed(() => {
  const counts = unfinished.value
  if (!counts) return ''
  const parts: string[] = []
  if (counts.cancelled > 0) parts.push(`已取消 ${counts.cancelled}`)
  if (counts.pending > 0) parts.push(`等待中 ${counts.pending}`)
  return parts.join('、')
})

const loadConcurrency = async () => {
  concurrencyLoading.value = true
  try {
    const response: any = await historySyncConcurrencyGet()
    const settings = concurrencyResponseData(response)
    concurrency.value = settings.concurrency
    savedConcurrency.value = concurrency.value
    requestIntervalMillis.value = settings.requestIntervalMillis
    savedRequestIntervalMillis.value = requestIntervalMillis.value
    chunkDays.value = settings.chunkDays
    savedChunkDays.value = settings.chunkDays
    providers.value = [...settings.providers]
    savedProviders.value = [...settings.providers]
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '读取历史行情并发配置失败')
  } finally {
    concurrencyLoading.value = false
  }
}

const openConcurrencySettings = () => {
  concurrencyDialogVisible.value = true
  void loadConcurrency()
}

const saveConcurrency = async () => {
  if (!Number.isInteger(concurrency.value) || concurrency.value < 1 || concurrency.value > 20) {
    ElMessage.warning('历史行情并发数量需为 1 到 20 的整数')
    return
  }
  if (providers.value.length === 0) {
    ElMessage.warning('至少启用一个历史行情 API')
    return
  }
  if (!Number.isInteger(requestIntervalMillis.value)
      || requestIntervalMillis.value < 0 || requestIntervalMillis.value > 60000) {
    ElMessage.warning('历史行情请求间隔需为 0 到 60000 毫秒的整数')
    return
  }
  if (!Number.isInteger(chunkDays.value) || chunkDays.value < 30 || chunkDays.value > 366) {
    ElMessage.warning('历史行情单次拉取跨度需为 30 到 366 天的整数')
    return
  }
  concurrencySaving.value = true
  try {
    const response: any = await historySyncConcurrencyUpdate(
      concurrency.value, providers.value, requestIntervalMillis.value, chunkDays.value
    )
    const settings = concurrencyResponseData(response)
    concurrency.value = settings.concurrency
    savedConcurrency.value = concurrency.value
    requestIntervalMillis.value = settings.requestIntervalMillis
    savedRequestIntervalMillis.value = requestIntervalMillis.value
    chunkDays.value = settings.chunkDays
    savedChunkDays.value = settings.chunkDays
    providers.value = [...settings.providers]
    savedProviders.value = [...settings.providers]
    ElMessage.success('历史行情 API 与并发配置已保存')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '保存历史行情并发配置失败')
  } finally {
    concurrencySaving.value = false
  }
}

const stopPolling = () => {
  if (pollingTimer) clearInterval(pollingTimer)
  pollingTimer = undefined
  polling = false
}

const loadTask = async (id: number, showError = true) => {
  if (loadingTask.value) return
  loadingTask.value = true
  try {
    const response: any = await historySyncTaskGet(
      id, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    if (!isActive(task.value?.status)) stopPolling()
  } catch (error) {
    if (showError) ElMessage.error(error instanceof Error ? error.message : '读取同步任务失败')
  } finally {
    loadingTask.value = false
  }
}

const beginPolling = (id: number) => {
  stopPolling()
  pollingTimer = setInterval(async () => {
    if (polling || !dialogVisible.value) return
    polling = true
    await loadTask(id, false)
    polling = false
  }, 3000)
}

const startTask = async () => {
  const name = props.instrumentType === 'FUND' ? '基金' : '股票'
  if (!await confirm(`将从数据源同步目录中全部${name}可提供的完整历史行情，任务可能持续较长时间。确认开始？`, {
    title: '同步全部历史行情',
    confirmText: '开始同步'
  })) return

  starting.value = true
  itemPage.value = 1
  itemStatus.value = ''
  itemKeyword.value = ''
  try {
    const response: any = await historySyncTaskStart(props.instrumentType)
    task.value = responseData(response)
    dialogVisible.value = true
    ElMessage.success('全量历史行情同步任务已创建')
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '创建历史行情同步任务失败')
  } finally {
    starting.value = false
  }
}

const openLatest = async () => {
  loadingLatest.value = true
  itemPage.value = 1
  try {
    const response: any = await historySyncTaskLatest(
      props.instrumentType, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    dialogVisible.value = true
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '读取同步记录失败')
  } finally {
    loadingLatest.value = false
  }
}

const loadCurrentTask = () => {
  if (task.value) void loadTask(task.value.id)
}
const onItemFilterChange = () => {
  itemPage.value = 1
  loadCurrentTask()
}
const onPageSizeChange = () => {
  itemPage.value = 1
  loadCurrentTask()
}

const cancelling = ref(false)
const cancelTask = async () => {
  if (!task.value || !isActive(task.value.status) || task.value.status === 'CANCELLING') return
  if (!await confirm('取消后将在当前标的同步完成后停止，尚未开始的标的将标记为已取消；已写入的数据不会回滚。确认取消？', {
    title: '取消历史行情同步',
    confirmText: '确认取消',
    cancelText: '继续同步',
    danger: true
  })) return

  cancelling.value = true
  try {
    // 操作后按当前筛选条件回读，列表不会因为状态变化而跳页
    const response: any = await historySyncTaskCancel(
      task.value.id, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    ElMessage.success(task.value?.status === 'CANCELLED' ? '同步任务已取消' : '已请求取消，将在当前标的完成后停止')
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
    else stopPolling()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '取消历史行情同步任务失败')
  } finally {
    cancelling.value = false
  }
}

const resuming = ref(false)
const resumeTask = async () => {
  if (!task.value || !canContinue.value) return
  const counts = unfinished.value
  if (!counts) return
  if (!await confirm(
    `将继续同步该任务中 ${counts.cancelled + counts.pending} 个尚未同步的标的（${continueScopeText.value}）；`
    + (counts.failed > 0 ? `已失败的 ${counts.failed} 个保持失败不重跑，需要重跑请用「重试」；` : '')
    + '已同步完成的不会重复请求。确认继续？',
    { title: '继续历史行情同步', confirmText: '继续同步' }
  )) return

  resuming.value = true
  try {
    const response: any = await historySyncTaskResume(
      task.value.id, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    ElMessage.success('同步任务已继续')
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
    else stopPolling()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '继续历史行情同步任务失败')
  } finally {
    resuming.value = false
  }
}

// 重试：除已成功外的标的全部重新开始（含已失败的），已成功的保持不变
const retrying = ref(false)
const retryTask = async () => {
  if (!task.value || !canRetry.value) return
  const counts = unfinished.value
  if (!counts) return
  if (!await confirm(
    `将重新开始该任务中除已成功外的全部标的，共 ${counts.total} 个（${scopeText.value}）；`
    + '已成功的标的不会重复请求，数据已完整的会直接跳过。确认重试？',
    { title: '重试历史行情同步', confirmText: '重试' }
  )) return

  retrying.value = true
  try {
    const response: any = await historySyncTaskRetry(
      task.value.id, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    ElMessage.success('同步任务已重试')
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
    else stopPolling()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '重试历史行情同步任务失败')
  } finally {
    retrying.value = false
  }
}

// 活动任务但工作线程已消失（线程异常退出、提交后从未执行）时的兜底：
// 后端仍在工作时会拒绝并提示无需强制继续
const forceResuming = ref(false)
const forceResumeTask = async () => {
  if (!task.value || !isActive(task.value.status)) return
  if (!await confirm(
    '仅当该任务的工作线程已消失（线程异常退出或从未开始）时才需要：会重新接管任务，并把尚未同步的标的（已取消、等待中）重新排队继续，已失败的保持失败不重跑（需要重跑请用重试）；任务仍在正常执行时会直接拒绝。确认强制继续？',
    { title: '强制继续历史行情同步', confirmText: '强制继续', danger: true }
  )) return

  forceResuming.value = true
  try {
    const response: any = await historySyncTaskForceResume(
      task.value.id, itemPage.value, itemPageSize.value, itemStatus.value, itemKeyword.value.trim()
    )
    task.value = responseData(response)
    ElMessage.success('同步任务已强制继续')
    if (task.value && isActive(task.value.status)) beginPolling(task.value.id)
    else stopPolling()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '强制继续历史行情同步任务失败')
  } finally {
    forceResuming.value = false
  }
}

onBeforeUnmount(stopPolling)

defineExpose({
  startTask,
  openLatest,
  openConcurrencySettings
})
</script>

<style scoped>
.concurrency-settings {
  display: flex;
  flex-direction: column;
  gap: 22px;
}
.concurrency-section + .concurrency-section {
  padding-top: 20px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.section-heading {
  margin-bottom: 16px;
}
.section-heading h3 {
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 15px;
  font-weight: 600;
}
.section-heading p,
.field-hint {
  margin: 5px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  line-height: 1.6;
}
.concurrency-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
}
.concurrency-field > label {
  display: block;
  margin-bottom: 8px;
  color: var(--el-text-color-regular);
  font-size: 14px;
  font-weight: 600;
}
/* 单次拉取跨度的说明较长，独占一行避免被压成窄列 */
.concurrency-fields .concurrency-field:nth-child(3) {
  grid-column: 1 / -1;
}
.field-control {
  display: flex;
  align-items: center;
  gap: 10px;
}
.field-control .el-input-number {
  width: 160px;
  max-width: 100%;
}
.field-unit {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  white-space: nowrap;
}
.provider-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  min-height: 32px;
}
.provider-options :deep(.el-checkbox) {
  margin-right: 0;
}
.task-summary {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 16px;
}
.task-status,
.task-counts {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 16px;
  color: var(--ink-700);
  font-size: 13px;
}
.success-count {
  color: var(--success-ink-deep);
}
.failed-count {
  color: var(--sync-error-ink);
}
.task-message {
  margin: 0;
  color: var(--sync-error-ink);
  font-size: 13px;
}
.task-pagination {
  justify-content: flex-end;
  margin-top: 14px;
}
.item-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.item-filters .item-filter-status {
  width: 140px;
}
.item-filters .item-filter-keyword {
  width: min(300px, 100%);
}
@media (max-width: 650px) {
  .history-sync-panel {
    flex-wrap: wrap;
  }
  .concurrency-fields {
    grid-template-columns: 1fr;
    gap: 16px;
  }
  .item-filters .item-filter-status,
  .item-filters .item-filter-keyword {
    width: 100%;
  }
}
</style>
