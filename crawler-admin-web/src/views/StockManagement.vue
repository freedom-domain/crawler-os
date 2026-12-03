<template>
  <section class="stock-management-page">
    <header class="page-heading">
      <div>
        <h1>股票管理</h1>
        <p>同步 A 股目录，查看公司资料、历史行情与回测，并从股票列表直接进行模拟投资。</p>
      </div>
      <div class="heading-actions">
        <el-dropdown trigger="click" @command="handleManagementAction">
          <el-button type="primary">
            管理操作<el-icon class="el-icon--right"><ArrowDown /></el-icon>
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="watchlist" :icon="Star">关注清单</el-dropdown-item>
              <el-dropdown-item command="overview" :icon="Coin">投资总览</el-dropdown-item>
              <el-dropdown-item command="sync-management" :icon="Refresh">同步管理</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </header>
    <SyncManagementDialog
      ref="syncManagementDialog"
      instrument-type="STOCK"
      @catalog-synced="onStockCatalogSynced"
    />

    <el-card shadow="never" class="stock-catalog-card">
      <el-form class="filter-form" inline @submit.prevent="searchCatalog">
        <el-form-item>
          <el-input
            v-model="keyword"
            clearable
            placeholder="搜索代码、名称或行业"
            style="width: 260px"
            @keyup.enter="searchCatalog"
            @clear="searchCatalog"
          />
        </el-form-item>
        <el-form-item label="市场">
          <el-select v-model="market" clearable placeholder="全部市场" style="width: 140px" @change="searchCatalog">
            <el-option label="上海" value="上海" />
            <el-option label="深圳" value="深圳" />
            <el-option label="北京" value="北京" />
          </el-select>
        </el-form-item>
        <el-form-item label="关注状态">
          <el-select v-model="watched" clearable placeholder="全部状态" style="width: 140px" @change="searchCatalog">
            <el-option label="已关注" :value="true" />
            <el-option label="未关注" :value="false" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" :loading="loading" @click="searchCatalog">查询</el-button>
          <el-button :icon="Refresh" :disabled="loading" @click="resetFilters">重置</el-button>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            plain
            :icon="DataLine"
            :loading="batchSyncing"
            :disabled="loading || selectedStocks.length === 0"
            @click="batchSyncSelectedHistory"
          >批量同步全部历史行情{{ selectedStocks.length ? `（${selectedStocks.length}）` : '' }}</el-button>
        </el-form-item>
      </el-form>

      <div class="catalog-summary">
        <span>股票目录 · 共 {{ total.toLocaleString() }} 只</span>
        <span v-if="selectedStocks.length">
          已勾选 {{ selectedStocks.length }} 只（跨页保留，换查询条件会清空）
        </span>
        <span v-if="lastSyncedAt">最近同步：{{ formatDateTime(lastSyncedAt) }}</span>
        <span v-else>尚未同步，请先同步股票信息</span>
      </div>
      <div class="table-scroll-wrapper">
      <el-table
        ref="stockTable"
        :data="stocks"
        v-loading="loading"
        stripe
        resizable
        border
        row-key="code"
        @selection-change="selectedStocks = $event"
      >
        <el-table-column type="selection" width="46" reserve-selection resizable />
        <el-table-column prop="code" label="股票代码" width="115" resizable />
        <el-table-column prop="name" label="股票名称" min-width="190" show-overflow-tooltip resizable />
        <el-table-column prop="market" label="市场" width="95" resizable />
        <el-table-column prop="industry" label="所属行业" min-width="150" show-overflow-tooltip resizable>
          <template #default="{ row }">{{ row.industry || '暂无' }}</template>
        </el-table-column>
        <el-table-column label="关注状态" width="125" resizable>
          <template #default="{ row }">
            <el-switch
              :model-value="row.watched"
              active-text="已关注"
              inactive-text="未关注"
              inline-prompt
              :loading="watchBusyCode === row.code"
              :disabled="watchBusyCode === row.code"
              @change="(value: string | number | boolean) => setStockWatchStatus(row, Boolean(value))"
            />
          </template>
        </el-table-column>
        <el-table-column label="目录同步时间" min-width="155" resizable>
          <template #default="{ row }">{{ formatDateTime(row.syncedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="60" fixed="right" align="center" resizable>
          <template #default="{ row }">
            <el-dropdown trigger="click" @command="(command: string) => handleCommand(command, row)">
              <el-button link size="small" class="action-more-btn"><el-icon><MoreFilled /></el-icon></el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="market-data" :icon="TrendCharts">历史行情</el-dropdown-item>
                  <el-dropdown-item command="simulate" :icon="Coin">模拟投资</el-dropdown-item>
                  <el-dropdown-item command="detail" :icon="View">详情</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty :description="total ? '没有符合条件的股票' : '股票目录为空，请先同步股票信息'" />
        </template>
      </el-table>
      </div>
      <el-pagination
        v-if="total > 0"
        class="pagination"
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        @change="loadCatalog"
      />
    </el-card>

    <el-dialog v-model="watchlistVisible" title="股票关注清单" width="min(1100px, 96vw)" destroy-on-close>
      <div class="refresh-schedule-toolbar">
        <span>自动同步频率</span>
        <el-select v-model="refreshFrequency" class="refresh-schedule-select">
          <el-option label="每小时" value="HOURLY" />
          <el-option label="每个工作日" value="DAILY" />
          <el-option label="每周一" value="WEEKLY" />
        </el-select>
        <template v-if="refreshFrequency !== 'HOURLY'">
          <span>执行时间</span>
          <el-time-picker
            v-model="refreshTriggerTime"
            class="refresh-schedule-time"
            format="HH:mm"
            value-format="HH:mm"
            placeholder="选择时间"
            :clearable="false"
          />
        </template>
        <span v-else class="refresh-schedule-hint">整点执行（上海时间）</span>
        <el-button type="primary" :loading="refreshScheduleSaving" @click="saveRefreshSchedule">保存</el-button>
      </div>
      <div class="watchlist-toolbar">
        <el-input
          v-model="watchlistKeyword"
          clearable
          placeholder="搜索股票代码或名称"
          :prefix-icon="Search"
          class="watchlist-search"
          @input="watchlistPage = 1"
          @clear="watchlistPage = 1"
        />
        <span class="watchlist-count">共 {{ filteredWatchlist.length.toLocaleString() }} 只</span>
      </div>
      <div v-loading="watchlistLoading" class="watchlist-cards">
        <article v-for="stock in pagedWatchlist" :key="stock.code" class="watchlist-card">
          <div class="watchlist-card-heading">
            <div class="watchlist-card-name" :title="stock.name">{{ stock.name || stock.code }}</div>
            <el-tag size="small" effect="plain">{{ stock.market || '股票' }}</el-tag>
          </div>
          <div class="watchlist-quote">
            <div class="watchlist-quote-meta">
              <span>{{ stock.code }} · 最新收盘价</span>
              <span>行情日期 {{ stock.latestDate || '暂无' }}</span>
            </div>
            <strong v-if="stock.latestValue != null">{{ formatPrice(stock.latestValue) }}</strong>
            <strong v-else class="watchlist-no-value">暂无行情</strong>
            <span
              v-if="stock.latestChangePercent != null"
              class="watchlist-change"
              :class="stock.latestChangePercent > 0 ? 'is-positive' : stock.latestChangePercent < 0 ? 'is-negative' : ''"
            >{{ formatPercent(stock.latestChangePercent) }}</span>
          </div>
          <div v-if="stock.historyLoading" class="watchlist-chart chart-message">读取数据库历史行情...</div>
          <div v-else-if="stock.historyError" class="watchlist-chart chart-message chart-error" role="alert">{{ stock.historyError }}</div>
          <svg
            v-else-if="stock.historyPoints.length"
            class="watchlist-chart"
            viewBox="0 0 1000 110"
            preserveAspectRatio="none"
            role="img"
            :aria-label="`${stock.name}从${stock.historyPoints[0].date}至${stock.historyPoints[stock.historyPoints.length - 1].date}的历史走势`"
          >
            <line x1="0" y1="12" x2="1000" y2="12" class="watchlist-chart-grid" />
            <line x1="0" y1="55" x2="1000" y2="55" class="watchlist-chart-grid" />
            <line x1="0" y1="98" x2="1000" y2="98" class="watchlist-chart-grid" />
            <polyline :points="stockTrendPoints(stock)" class="watchlist-chart-line" />
          </svg>
          <div v-else class="watchlist-chart chart-message chart-error">数据库暂无可绘制的历史行情</div>
          <div class="watchlist-card-footer">
            <div v-if="stock.historyPoints.length" class="watchlist-dates">
              <span>{{ stock.historyPoints[0].date }}</span>
              <span>{{ stock.historyPoints[stock.historyPoints.length - 1].date }}</span>
            </div>
            <span v-else class="watchlist-dates">历史数据 {{ stock.cachedPoints }} 点</span>
            <div class="watchlist-card-actions">
              <el-button link type="primary" size="small" :loading="watchBusyCode === stock.code" @click="refreshWatchedStock(stock)">立即更新</el-button>
              <el-button link size="small" :disabled="watchBusyCode === stock.code" @click="removeWatchedStock(stock)">取消关注</el-button>
            </div>
          </div>
        </article>
        <el-empty v-if="!watchlistLoading && !pagedWatchlist.length" :description="watchlist.length ? '没有符合条件的股票' : '关注清单为空，可在股票目录中开启关注'" />
      </div>
      <el-pagination
        v-if="filteredWatchlist.length > 0"
        class="watchlist-pagination"
        v-model:current-page="watchlistPage"
        v-model:page-size="watchlistPageSize"
        :total="filteredWatchlist.length"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        @size-change="watchlistPage = 1"
      />
      <template #footer>
        <el-button @click="watchlistVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="detailVisible"
      :title="detail?.name ? `${detail.name}（${detail.code}）` : '股票详情'"
      width="min(1200px, 96vw)"
      top="4vh"
      class="stock-detail-dialog"
      destroy-on-close
    >
      <div v-loading="detailLoading" class="stock-detail-content">
        <template v-if="detail">
          <el-tabs v-model="detailTab" class="stock-detail-tabs">
            <el-tab-pane label="证券信息" name="security">
              <el-descriptions class="stock-detail-descriptions" :column="3" border>
            <el-descriptions-item label="股票名称">{{ detail.name }}</el-descriptions-item>
            <el-descriptions-item label="股票代码">{{ detail.code }}</el-descriptions-item>
            <el-descriptions-item label="上市市场">{{ detail.market }}</el-descriptions-item>
            <el-descriptions-item label="所属行业">{{ detail.industry || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="最新价格">{{ formatPrice(detail.currentPrice) }}</el-descriptions-item>
            <el-descriptions-item label="涨跌幅">{{ formatPercent(detail.changePercent) }}</el-descriptions-item>
            <el-descriptions-item label="昨收价格">{{ formatPrice(detail.previousClose) }}</el-descriptions-item>
            <el-descriptions-item label="行情时间">{{ detail.quoteTime || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="档案更新时间">{{ formatDateTime(detail.profileUpdatedAt) }}</el-descriptions-item>
              </el-descriptions>
            </el-tab-pane>

            <el-tab-pane label="公司基本资料" name="company">
              <el-descriptions class="stock-detail-descriptions" :column="3" border>
            <el-descriptions-item label="公司全称" :span="2">{{ detail.companyName || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="曾用名">{{ detail.formerNames || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="法定代表人">{{ detail.legalRepresentative || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="注册资本">{{ detail.registeredCapital || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="成立日期">{{ detail.establishedDate || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="所在省份">{{ detail.province || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="员工人数">{{ detail.employeeCount || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="公司地址" :span="3">{{ detail.registeredAddress || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="公司网站">{{ detail.website || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="电子邮箱">{{ detail.email || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="联系电话">{{ detail.phone || '暂无' }}</el-descriptions-item>
              </el-descriptions>
            </el-tab-pane>

            <el-tab-pane label="经营与公司背景" name="business">
              <el-descriptions class="stock-detail-descriptions stock-detail-narrative" :column="1" border>
            <el-descriptions-item label="公司简介">{{ detail.companyProfile || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="主营业务">{{ detail.mainBusiness || '暂无' }}</el-descriptions-item>
            <el-descriptions-item label="经营范围">{{ detail.businessScope || '暂无' }}</el-descriptions-item>
              </el-descriptions>
            </el-tab-pane>
          </el-tabs>
        </template>
        <p class="detail-note">公司资料来自东方财富公开档案，行情来自公开报价接口，可能存在延迟；内容仅供参考。</p>
      </div>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button
          type="primary"
          :icon="Refresh"
          :loading="profileUpdating"
          :disabled="detailLoading || !detail"
          @click="refreshProfile"
        >更新公司档案</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="marketDataVisible"
      :title="`${marketDataStock?.name || '股票'}（${marketDataStock?.code || ''}）· 历史行情与回测`"
      width="min(1200px, 96vw)"
      top="4vh"
      class="stock-market-dialog"
      destroy-on-close
    >
      <el-tabs v-model="marketDataTab" class="stock-market-tabs">
        <el-tab-pane label="历史行情" name="history">
          <StockMarketPanel v-if="marketDataStock" :code="marketDataStock.code" mode="history" />
        </el-tab-pane>
        <el-tab-pane label="回测" name="backtest">
          <StockMarketPanel v-if="marketDataStock" :code="marketDataStock.code" mode="backtest" />
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <el-dialog
      v-model="investmentOverviewVisible"
      title="投资总览"
      width="min(1400px, 96vw)"
      top="3vh"
      class="investment-overview-dialog"
      destroy-on-close
    >
      <InvestmentView v-if="investmentOverviewVisible" page-type="overview" />
    </el-dialog>

    <el-dialog
      v-model="investmentVisible"
      :title="investmentStock ? `模拟投资 · ${investmentStock.name}（${investmentStock.code}）` : '模拟投资'"
      width="min(900px, 96vw)"
      top="4vh"
      class="stock-investment-dialog"
      destroy-on-close
    >
      <InvestmentView
        v-if="investmentVisible && investmentStock"
        page-type="overview"
        :initial-code="investmentStock.code"
        :trade-only="true"
      />
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowDown, Coin, DataLine, MoreFilled, Refresh, Search, Star, TrendCharts, View } from '@element-plus/icons-vue'
import { confirm } from '@/utils/confirm'
import SyncManagementDialog from '@/components/SyncManagementDialog.vue'
import StockMarketPanel from '@/components/StockMarketPanel.vue'
import InvestmentView from '@/views/Investment.vue'
import {
  stockCatalogDetail,
  stockCatalogPage,
  stockCatalogProfileRefresh,
  stockWatchlistAdd,
  stockWatchlistList,
  stockWatchlistRefresh,
  stockWatchlistRemove,
  stockHistory,
  stockRefreshScheduleGet,
  stockRefreshScheduleUpdate,
  historySyncTaskStartBatch
} from '@/api'

interface StockItem {
  code: string
  name: string
  market: string
  industry: string | null
  syncedAt: string
  watched: boolean
  companyName?: string | null
  formerNames?: string | null
  legalRepresentative?: string | null
  registeredCapital?: string | null
  establishedDate?: string | null
  province?: string | null
  employeeCount?: string | null
  mainBusiness?: string | null
  businessScope?: string | null
  companyProfile?: string | null
  registeredAddress?: string | null
  website?: string | null
  email?: string | null
  phone?: string | null
  profileUpdatedAt?: string | null
  currentPrice?: number | null
  previousClose?: number | null
  changePercent?: number | null
  quoteTime?: string | null
}

interface StockWatchlistRow {
  code: string
  name: string
  market: string | null
  industry: string | null
  cachedPoints: number
  latestDate: string | null
  latestValue: number | null
  latestChangePercent: number | null
  historyPoints: Array<{ date: string; close: number; changePercent: number | null }>
  historyLoading: boolean
  historyLoaded: boolean
  historyError: string
}

const stocks = ref<StockItem[]>([])
const syncManagementDialog = ref<InstanceType<typeof SyncManagementDialog> | null>(null)
const keyword = ref('')
const market = ref<'' | '上海' | '深圳' | '北京'>('')
const watched = ref<boolean | undefined>(undefined)
const page = ref(1)
const pageSize = ref(10)
const total = ref(0)
const loading = ref(false)
const stockTable = ref()
const selectedStocks = ref<StockItem[]>([])
const batchSyncing = ref(false)
const lastSyncedAt = ref('')
const investmentOverviewVisible = ref(false)
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailTab = ref('security')
const profileUpdating = ref(false)
const detail = ref<StockItem | null>(null)
const marketDataVisible = ref(false)
const marketDataTab = ref('history')
const marketDataStock = ref<StockItem | null>(null)
const investmentVisible = ref(false)
const investmentStock = ref<StockItem | null>(null)
const watchlistVisible = ref(false)
const watchlistLoading = ref(false)
const watchlist = ref<StockWatchlistRow[]>([])
const refreshFrequency = ref<'HOURLY' | 'DAILY' | 'WEEKLY'>('DAILY')
const refreshTriggerTime = ref('18:35')
const refreshScheduleSaving = ref(false)
const watchlistKeyword = ref('')
const watchlistPage = ref(1)
const watchlistPageSize = ref(10)
const watchBusyCode = ref('')
const filteredWatchlist = computed(() => {
  const query = watchlistKeyword.value.trim().toLocaleLowerCase()
  if (!query) return watchlist.value
  return watchlist.value.filter(stock =>
    stock.code.toLocaleLowerCase().includes(query) || stock.name.toLocaleLowerCase().includes(query)
  )
})
const pagedWatchlist = computed(() => {
  const start = (watchlistPage.value - 1) * watchlistPageSize.value
  return filteredWatchlist.value.slice(start, start + watchlistPageSize.value)
})

const errorMessage = (error: unknown) => error instanceof Error ? error.message : '操作失败，请稍后重试'
const formatDateTime = (value: string | null | undefined) => value ? value.replace('T', ' ').slice(0, 16) : '暂无'
const formatPrice = (value: number | null | undefined) => value == null ? '暂无' : `¥${Number(value).toFixed(2)}`
const formatPercent = (value: number | null | undefined) => {
  if (value == null) return '暂无'
  const percent = Number(value)
  return `${percent > 0 ? '+' : ''}${percent.toFixed(2)}%`
}
const dateOneYearBefore = (date: string) => {
  const [year, month, day] = date.split('-').map(Number)
  const start = new Date(Date.UTC(year, month - 1, day))
  start.setUTCDate(start.getUTCDate() - 365)
  return start.toISOString().slice(0, 10)
}
const stockTrendPoints = (stock: StockWatchlistRow) => {
  const values = stock.historyPoints.map(point => point.close)
  if (!values.length) return ''
  const min = Math.min(...values)
  const max = Math.max(...values)
  const padding = max === min ? Math.max(Math.abs(max) * 0.03, 0.01) : (max - min) * 0.12
  const rangeMin = min - padding
  const range = max - min + padding * 2
  return values.map((value, index) => {
    const x = values.length === 1 ? 500 : index / (values.length - 1) * 1000
    const y = 98 - (value - rangeMin) / range * 86
    return `${x.toFixed(1)},${y.toFixed(1)}`
  }).join(' ')
}

const loadStockWatchlistHistory = async (stock: StockWatchlistRow, force = false) => {
  if (stock.historyLoading || (stock.historyLoaded && !force)) return
  if (!stock.cachedPoints || !stock.latestDate) {
    stock.historyError = '数据库暂无已缓存的历史行情'
    stock.historyLoaded = true
    return
  }
  stock.historyLoading = true
  stock.historyError = ''
  try {
    const response: any = await stockHistory({
      code: stock.code,
      startDate: dateOneYearBefore(stock.latestDate),
      endDate: stock.latestDate,
      source: 'database'
    })
    if (!Array.isArray(response?.data?.points)) throw new Error('历史行情数据格式无效')
    stock.historyPoints = response.data.points
      .map((point: any) => ({ date: String(point.date || ''), close: Number(point.close), changePercent: point.changePercent == null ? null : Number(point.changePercent) }))
      .filter((point: any) => point.date && Number.isFinite(point.close))
    if (!stock.historyPoints.length) throw new Error('数据库暂无可绘制的历史行情')
    const latest = stock.historyPoints[stock.historyPoints.length - 1]
    stock.latestDate = latest.date
    stock.latestValue = latest.close
    stock.latestChangePercent = latest.changePercent
  } catch (error) {
    stock.historyError = errorMessage(error)
  } finally {
    stock.historyLoading = false
    stock.historyLoaded = true
  }
}

const loadCatalog = async () => {
  loading.value = true
  try {
    const response: any = await stockCatalogPage({
      keyword: keyword.value.trim() || undefined,
      market: market.value || undefined,
      watched: watched.value,
      page: page.value,
      pageSize: pageSize.value
    })
    stocks.value = response.data?.items || []
    total.value = response.data?.total || 0
    lastSyncedAt.value = stocks.value.reduce((latest, stock) =>
      stock.syncedAt > latest ? stock.syncedAt : latest, '')
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    loading.value = false
  }
}

const loadWatchlist = async () => {
  watchlistLoading.value = true
  try {
    const response: any = await stockWatchlistList()
    watchlist.value = (response.data || []).map((stock: StockWatchlistRow) => ({
      ...stock,
      cachedPoints: Number(stock.cachedPoints) || 0,
      latestValue: null,
      latestChangePercent: null,
      historyPoints: [],
      historyLoading: false,
      historyLoaded: false,
      historyError: ''
    }))
    if (watchlistVisible.value) void Promise.all(pagedWatchlist.value.map(stock => loadStockWatchlistHistory(stock)))
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    watchlistLoading.value = false
  }
}

const loadRefreshSchedule = async () => {
  try {
    const response: any = await stockRefreshScheduleGet()
    refreshFrequency.value = response.data.frequency
    refreshTriggerTime.value = response.data.triggerTime || '18:35'
  } catch (error) {
    ElMessage.error(errorMessage(error))
  }
}

const saveRefreshSchedule = async () => {
  refreshScheduleSaving.value = true
  try {
    const response: any = await stockRefreshScheduleUpdate(refreshFrequency.value, refreshTriggerTime.value)
    refreshFrequency.value = response.data.frequency
    refreshTriggerTime.value = response.data.triggerTime || '18:35'
    ElMessage.success('股票自动同步频率已保存')
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    refreshScheduleSaving.value = false
  }
}

watch(() => filteredWatchlist.value.length, count => {
  const lastPage = Math.max(1, Math.ceil(count / watchlistPageSize.value))
  if (watchlistPage.value > lastPage) watchlistPage.value = lastPage
})

watch(pagedWatchlist, stocks => {
  if (watchlistVisible.value) void Promise.all(stocks.map(stock => loadStockWatchlistHistory(stock)))
})

const openWatchlist = () => {
  watchlistPage.value = 1
  watchlistVisible.value = true
  void Promise.all([loadWatchlist(), loadRefreshSchedule()])
}

const handleManagementAction = (command: string) => {
  if (command === 'watchlist') openWatchlist()
  else if (command === 'overview') openInvestmentOverview()
  else if (command === 'sync-management') {
    syncManagementDialog.value?.open()
  }
}

const setStockWatchStatus = async (stock: StockItem, watched: boolean) => {
  if (watched === stock.watched) return
  if (!watched && !await confirm(`取消关注 ${stock.name}（${stock.code}）？已缓存的历史行情会保留。`, {
    title: '取消股票关注',
    confirmText: '取消关注'
  })) return

  watchBusyCode.value = stock.code
  try {
    if (watched) {
      await stockWatchlistAdd(stock.code)
      ElMessage.success(`${stock.name} 已加入关注清单`)
    } else {
      await stockWatchlistRemove(stock.code)
      ElMessage.success(`${stock.name} 已取消关注`)
    }
    await Promise.all([loadCatalog(), watchlistVisible.value ? loadWatchlist() : Promise.resolve()])
  } catch (error) {
    ElMessage.error(errorMessage(error))
    await loadCatalog()
  } finally {
    watchBusyCode.value = ''
  }
}

const removeWatchedStock = async (stock: StockWatchlistRow) => {
  if (!await confirm(`取消关注 ${stock.name}（${stock.code}）？已缓存的历史行情会保留。`, {
    title: '取消股票关注',
    confirmText: '取消关注'
  })) return
  watchBusyCode.value = stock.code
  try {
    await stockWatchlistRemove(stock.code)
    ElMessage.success(`${stock.name} 已取消关注`)
    await Promise.all([loadWatchlist(), loadCatalog()])
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    watchBusyCode.value = ''
  }
}

const handleWatchlistCommand = (command: string, stock: StockWatchlistRow) => {
  if (command === 'refresh') {
    void refreshWatchedStock(stock)
  } else if (command === 'remove') {
    void removeWatchedStock(stock)
  }
}

const refreshWatchedStock = async (stock: StockWatchlistRow) => {
  watchBusyCode.value = stock.code
  try {
    await stockWatchlistRefresh(stock.code)
    await loadWatchlist()
    ElMessage.success(`${stock.name} 历史行情已更新`)
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    watchBusyCode.value = ''
  }
}

const searchCatalog = () => {
  page.value = 1
  clearStockSelection()
  void loadCatalog()
}

const resetFilters = () => {
  keyword.value = ''
  market.value = ''
  watched.value = undefined
  searchCatalog()
}

// 勾选跨页保留，但换查询条件相当于换一批结果，所以由这里统一清空
const clearStockSelection = () => {
  selectedStocks.value = []
  stockTable.value?.clearSelection()
}

// 批量同步当前查询结果里勾选的股票：与全量目录共用同一套任务与执行逻辑
const batchSyncSelectedHistory = async () => {
  const rows = selectedStocks.value
  if (!rows.length) return
  if (!await confirm(
    `将为当前查询结果中勾选的 ${rows.length} 只股票创建完整历史行情同步任务：从档案中的成立日期起（取不到时回退到最早起点）`
    + '按配置跨度分段同步日线，数据已完整的会直接跳过，任务可取消、继续或重试，且同一时间只允许一个股票历史行情任务。确认开始？',
    { title: '批量同步全部历史行情', confirmText: '开始同步' }
  )) return

  batchSyncing.value = true
  try {
    await historySyncTaskStartBatch({
      instrumentType: 'STOCK',
      items: rows.map(stock => ({ code: stock.code }))
    })
    ElMessage.success(`股票批量历史行情同步任务已创建（${rows.length} 只）`)
    clearStockSelection()
    syncManagementDialog.value?.openRecords()
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    batchSyncing.value = false
  }
}

const openDetail = async (stock: StockItem) => {
  detailVisible.value = true
  detailLoading.value = true
  detailTab.value = 'security'
  detail.value = null
  try {
    const response: any = await stockCatalogDetail(stock.code)
    detail.value = response.data
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    detailLoading.value = false
  }
}

const refreshProfile = async () => {
  if (!detail.value) return
  profileUpdating.value = true
  try {
    const response: any = await stockCatalogProfileRefresh(detail.value.code)
    detail.value = response.data
    ElMessage.success('公司档案已更新并保存')
  } catch (error) {
    ElMessage.error(errorMessage(error))
  } finally {
    profileUpdating.value = false
  }
}

const openInvestment = (stock: StockItem) => {
  investmentStock.value = stock
  investmentVisible.value = true
}

const openInvestmentOverview = () => {
  investmentOverviewVisible.value = true
}

const openMarketData = (stock: StockItem) => {
  marketDataStock.value = stock
  marketDataTab.value = 'history'
  marketDataVisible.value = true
}

const handleCommand = (command: string, stock: StockItem) => {
  if (command === 'detail') {
    void openDetail(stock)
  } else if (command === 'simulate') {
    openInvestment(stock)
  } else if (command === 'market-data') {
    openMarketData(stock)
  }
}

const onStockCatalogSynced = () => {
  page.value = 1
  void loadCatalog()
}

onMounted(() => {
  window.addEventListener('stock-catalog-synced', onStockCatalogSynced)
  void loadCatalog()
})
onBeforeUnmount(() => window.removeEventListener('stock-catalog-synced', onStockCatalogSynced))
</script>

<style scoped>
.stock-management-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.page-heading,
.heading-actions,
.catalog-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.heading-actions {
  justify-content: flex-end;
  flex-wrap: wrap;
}
.page-heading h1 {
  margin: 0;
  color: var(--ink-950);
  font-size: 22px;
}
.page-heading p,
.catalog-summary {
  color: var(--ink-500);
  font-size: 13px;
}
.page-heading p {
  margin: 6px 0 0;
}
.stock-catalog-card {
  border-radius: 10px;
}
.filter-form {
  margin-bottom: 2px;
}
.catalog-summary {
  margin: 4px 0 12px;
}
.pagination {
  justify-content: flex-end;
  margin-top: 16px;
}
.action-more-btn {
  font-weight: 700;
  color: var(--teal);
}
.watchlist-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.watchlist-search {
  width: 280px;
}
.watchlist-cards {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(270px, 1fr));
  gap: 12px;
  max-height: 58vh;
  overflow: auto;
  padding: 2px;
}
.watchlist-card {
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
}
.watchlist-card-heading,
.watchlist-card-footer,
.watchlist-card-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.watchlist-card-name {
  overflow: hidden;
  color: var(--ink-950);
  font-size: 14px;
  font-weight: 700;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.watchlist-quote {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 3px 8px;
  margin-top: 14px;
}
.watchlist-quote-meta {
  grid-column: 1;
  grid-row: 1 / span 2;
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 4px;
  color: var(--ink-500);
  font-size: 11px;
}
.watchlist-quote-meta span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.watchlist-quote strong {
  grid-column: 2;
  grid-row: 1;
  color: var(--ink-950);
  font-size: 20px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.watchlist-quote .watchlist-no-value {
  color: var(--ink-500);
  font-size: 14px;
}
.watchlist-change {
  grid-column: 2;
  grid-row: 2;
  color: var(--ink-500);
  font-size: 11px;
  text-align: right;
}
.watchlist-change.is-positive { color: var(--el-color-danger); }
.watchlist-change.is-negative { color: var(--el-color-success); }
.watchlist-chart {
  display: block;
  width: 100%;
  height: 85px;
  margin: 8px 0;
}
.chart-message {
  display: grid;
  place-items: center;
  padding: 10px;
  color: var(--ink-500);
  font-size: 12px;
  text-align: center;
}
.chart-error { color: var(--sync-error-ink); }
.watchlist-chart-grid {
  stroke: var(--line);
  stroke-dasharray: 4 7;
  stroke-width: 1;
}
.watchlist-chart-line {
  fill: none;
  stroke: var(--teal);
  stroke-linecap: round;
  stroke-linejoin: round;
  stroke-width: 2.5;
}
.watchlist-dates {
  display: flex;
  flex: 1;
  justify-content: space-between;
  gap: 6px;
  color: var(--ink-500);
  font-size: 10px;
}
.watchlist-card-actions {
  flex: none;
  justify-content: flex-end;
}
.watchlist-count {
  margin-left: auto;
  color: var(--ink-500);
  font-size: 13px;
  white-space: nowrap;
}
.watchlist-pagination {
  justify-content: flex-end;
  margin-top: 14px;
}
.refresh-schedule-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
  color: var(--ink-700);
  font-size: 13px;
}
.refresh-schedule-select {
  width: 210px;
}
.refresh-schedule-time {
  width: 130px;
}
.refresh-schedule-hint {
  color: var(--ink-500);
}
.detail-note {
  margin: 18px 0 0;
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--surface-soft);
  color: var(--ink-500);
  font-size: 12px;
  line-height: 1.7;
}
@media (max-width: 650px) {
  .page-heading {
    align-items: flex-start;
    flex-direction: column;
  }
  .heading-actions {
    width: 100%;
    justify-content: flex-start;
  }
  .watchlist-toolbar {
    align-items: stretch;
    flex-wrap: wrap;
  }
  .refresh-schedule-toolbar {
    align-items: stretch;
    flex-wrap: wrap;
  }
  .refresh-schedule-select {
    width: 100%;
  }
  .refresh-schedule-time {
    width: 100%;
  }
  .watchlist-search {
    width: 100%;
  }
  .watchlist-cards {
    grid-template-columns: 1fr;
    max-height: 58vh;
  }
  .watchlist-count {
    margin-left: 0;
  }
}
</style>

<style>
.stock-detail-dialog .el-dialog__body,
.stock-investment-dialog .el-dialog__body,
.investment-overview-dialog .el-dialog__body {
  max-height: 76vh;
  overflow: auto;
  padding: 18px 24px 22px;
}
.stock-detail-dialog .el-dialog__header,
.stock-investment-dialog .el-dialog__header,
.investment-overview-dialog .el-dialog__header {
  padding-bottom: 14px;
  border-bottom: 1px solid var(--line);
}
.stock-detail-dialog .el-dialog__title,
.stock-investment-dialog .el-dialog__title,
.investment-overview-dialog .el-dialog__title {
  color: var(--ink-950);
  font-size: 19px;
  font-weight: 700;
}
.stock-detail-dialog .stock-detail-descriptions {
  margin-bottom: 4px;
}
.stock-detail-dialog .stock-detail-tabs .el-tabs__header {
  margin-bottom: 18px;
}
.stock-detail-dialog .stock-detail-descriptions .el-descriptions__label {
  min-width: 105px;
  background: var(--surface-soft) !important;
  color: var(--ink-700) !important;
  font-size: 12px;
  font-weight: 700;
}
.stock-detail-dialog .stock-detail-descriptions .el-descriptions__content {
  background: var(--surface) !important;
  color: var(--ink-900) !important;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.7;
  overflow-wrap: anywhere;
}
.stock-detail-dialog .stock-detail-narrative .el-descriptions__label {
  width: 120px;
  white-space: nowrap;
}
.stock-detail-dialog .stock-detail-narrative .el-descriptions__content {
  line-height: 1.85;
}
@media (max-width: 650px) {
  .stock-detail-dialog .el-dialog__body,
  .stock-investment-dialog .el-dialog__body,
  .investment-overview-dialog .el-dialog__body {
    padding: 14px 12px 18px;
  }
  .stock-detail-dialog .stock-detail-descriptions .el-descriptions__label {
    min-width: 82px;
  }
}
</style>
