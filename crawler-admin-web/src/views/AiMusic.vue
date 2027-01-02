<template>
  <div class="ai-music-page">
    <el-card>
      <template #header>
        <div class="card-header-row">
          <span>音乐列表</span>
          <div class="card-header-actions">
            <!-- 播放器显示开关：控制底部全局播放器条（含迷你球/全屏入口）的界面显隐，偏好持久化；隐藏不影响正在播放的音频 -->
            <el-tooltip content="显示/隐藏底部全局播放器条（不影响正在播放的音频）" placement="top">
              <div class="player-bar-switch">
                <span class="player-bar-switch-label">播放器</span>
                <el-switch
                  :model-value="!musicPlayerStore.hidden"
                  size="small"
                  @change="(value: any) => musicPlayerStore.setHidden(!value)"
                />
              </div>
            </el-tooltip>
            <!-- 低频操作收纳到「更多」下拉（自动生成/剪切板导入/接口配置），减少顶栏按钮数量；新建生成为高频主操作保留按钮，置于「更多」之前 -->
            <el-button type="primary" :icon="Headset" @click="openConfigDrawer">新建生成</el-button>
            <el-dropdown trigger="click" @command="handleHeaderCommand">
              <el-button :icon="MoreFilled">更多</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="auto-gen" :icon="Timer">自动生成</el-dropdown-item>
                  <!-- 剪切板导入：解析「复制歌曲信息」复制的 JSON 回填生成表单；纯文本导入到风格描述 -->
                  <el-dropdown-item command="import" :icon="DocumentCopy">从剪切板导入</el-dropdown-item>
                  <!-- 接口配置仅管理员可见：后端 GET/PUT /ai/music/config 为管理员接口 -->
                  <el-dropdown-item v-if="isAdmin" command="config" :icon="Setting" divided>接口配置</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>
      </template>
      <div class="history-toolbar">
        <div class="history-toolbar-filters">
          <el-input
            v-model="keyword"
            clearable
            placeholder="搜索名称/风格/描述"
            style="width: 260px"
            @keyup.enter="search"
            @clear="search"
          />
          <el-select
            v-model="styleFilter"
            clearable
            filterable
            placeholder="按风格筛选"
            style="width: 200px"
            @change="search"
          >
            <el-option-group v-for="group in MUSIC_STYLE_GROUPS" :key="group.label" :label="group.label">
              <el-option v-for="s in group.styles" :key="s" :label="s" :value="s" />
            </el-option-group>
          </el-select>
          <!-- 收藏筛选：仅看已收藏曲目（收藏的曲目禁止删除） -->
          <el-checkbox v-model="favoriteOnly" @change="search">仅看收藏</el-checkbox>
        </div>
        <div>
          <el-button type="danger" plain :disabled="!selectedRows.length" @click="handleBatchDelete">
            批量删除<span v-if="selectedRows.length">（{{ selectedRows.length }}）</span>
          </el-button>
          <el-button type="primary" :icon="Search" :loading="loading" @click="search">搜索</el-button>
          <el-button :icon="Refresh" :loading="loading" @click="resetFilters">重置</el-button>
        </div>
      </div>

      <div class="table-scroll-wrapper">
        <el-table :data="list" v-loading="loading" stripe resizable border @selection-change="handleSelectionChange">
          <el-table-column type="selection" width="42" />
          <template #empty>
            <el-empty v-if="!loading" description="暂无生成记录" />
          </template>
          <el-table-column prop="name" label="名称" min-width="150" show-overflow-tooltip resizable>
            <template #default="{ row }">
              <span class="song-name-cell" :class="statusNameClass(row.status)">{{ row.name }}</span>
              <el-tooltip v-if="row.isFavorite" content="已收藏（不能删除）" placement="top">
                <el-icon class="row-favorite-star"><StarFilled /></el-icon>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column label="主题/情绪/风格" min-width="160" show-overflow-tooltip resizable>
            <template #default="{ row }">{{ formatCreativeTrio(row.theme, row.mood, row.style) }}</template>
          </el-table-column>
          <el-table-column label="生成方式" width="100" align="center" resizable>
            <template #default="{ row }">
              <el-tag :type="row.genSource === 'TASK' ? 'success' : 'info'" size="small" effect="light">
                {{ row.genSource === 'TASK' ? '自动生成' : '手动' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="时间" width="170" resizable>
            <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
          </el-table-column>
          <el-table-column prop="modelName" label="模型" width="140" show-overflow-tooltip resizable />
          <el-table-column prop="durationSec" label="时长" width="150" align="center" resizable>
            <template #default="{ row }">{{ formatDurationDetail(row.durationSec) }}</template>
          </el-table-column>
          <el-table-column prop="audioFormat" label="格式" width="80" align="center" resizable>
            <template #default="{ row }">{{ isPendingStatus(row.status) ? '—' : String(row.audioFormat || 'wav').toUpperCase() }}</template>
          </el-table-column>
          <el-table-column prop="language" label="语言" width="90" align="center" resizable>
            <template #default="{ row }">{{ formatLanguage(row.language) }}</template>
          </el-table-column>
          <el-table-column prop="elapsedMs" label="耗时" width="110" align="center">
            <template #default="{ row }">{{ row.elapsedMs ? formatElapsed(row.elapsedMs) : '—' }}</template>
          </el-table-column>
          <el-table-column prop="audioSize" label="大小" width="110" align="center" resizable>
            <template #default="{ row }">{{ isPendingStatus(row.status) ? '—' : formatSize(row.audioSize) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="180" fixed="right" align="center" resizable>
            <template #default="{ row }">
              <el-button link type="primary" size="small" :icon="VideoPlay" title="播放" :disabled="isPendingStatus(row.status)" @click="playRecord(row)" />
              <el-button link size="small" :icon="row.isFavorite ? StarFilled : Star" class="row-favorite-btn"
                :class="{ 'is-active': !!row.isFavorite }" :title="row.isFavorite ? '取消收藏' : '收藏'" @click="toggleFavorite(row)" />
              <el-button link type="primary" size="small" :icon="Document" title="详情" @click="openDetail(row)" />
              <el-button link type="primary" size="small" :icon="Refresh" title="再次生成" @click="regenerate(row)" />
              <el-dropdown trigger="click" popper-class="music-row-operation-menu"
                @command="(command: string) => handleRowCommand(command, row)">
                <el-button link class="action-more-btn" title="更多操作"><el-icon><MoreFilled /></el-icon></el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="download" :icon="Download" :disabled="isPendingStatus(row.status)">下载音频</el-dropdown-item>
                    <el-dropdown-item v-if="row.lyrics && !isPendingStatus(row.status)" command="align" :icon="MagicStick"
                      :disabled="row.alignStatus === 'ALIGNING'">
                      {{ row.alignStatus === 'ALIGNING' ? '歌词对齐中…' : row.lyricsAligned ? '重新对齐歌词' : '歌词对齐' }}
                    </el-dropdown-item>
                    <el-dropdown-item command="add-playlist" :icon="FolderAdd" :disabled="isPendingStatus(row.status)">加入播放列表</el-dropdown-item>
                    <el-dropdown-item command="copy" :icon="CopyDocument">复制歌曲信息</el-dropdown-item>
                    <el-dropdown-item command="edit" :icon="Edit" :disabled="isPendingStatus(row.status)">编辑</el-dropdown-item>
                    <el-dropdown-item command="rename" :icon="EditPen">重命名</el-dropdown-item>
                    <el-dropdown-item command="delete" :icon="Delete" divided class="is-danger">删除</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <el-pagination
        v-if="total"
        class="pagination"
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[10, 15, 20, 50]"
        layout="total, sizes, prev, pager, next, jumper"
        @change="loadData"
      />
    </el-card>

    <!-- 曲目详情抽屉：完整参数与风格描述/歌词（列表中不再展示风格描述列，此处查看）；
         分区布局与运行详情抽屉一致，播放按钮置于顶部名称栏 -->
    <el-drawer v-model="detailDialogVisible" title="曲目详情" direction="rtl" size="min(640px, 94vw)" append-to-body>
      <template v-if="detailRecord">
        <!-- 顶部：名称 + 状态 + 播放 -->
        <div class="track-detail-top">
          <div class="track-detail-title">
            <span class="track-detail-name">{{ detailRecord.name || `曲目 #${detailRecord.id}` }}</span>
            <el-tag size="small" :type="statusTagType(detailRecord.status)">{{ statusLabel(detailRecord.status) }}</el-tag>
          </div>
          <div class="track-detail-actions">
            <el-button
              :icon="detailRecord.isFavorite ? StarFilled : Star"
              :type="detailRecord.isFavorite ? 'warning' : 'default'"
              @click="toggleFavorite(detailRecord)"
            >
              {{ detailRecord.isFavorite ? '取消收藏' : '收藏' }}
            </el-button>
            <el-button
              :icon="Edit"
              :disabled="isPendingStatus(detailRecord.status)"
              @click="openEditRecord(detailRecord)"
            >
              编辑
            </el-button>
            <el-button
              v-if="!isPendingStatus(detailRecord.status)"
              type="primary"
              :icon="VideoPlay"
              @click="playRecord(detailRecord)"
            >
              播放
            </el-button>
          </div>
        </div>

        <!-- 分区内容分 tab 展示：风格描述 / 歌词 / 信息（含音频与生成参数），避免长内容堆叠撑高抽屉 -->
        <el-tabs v-model="detailTab" class="track-detail-tabs">
          <el-tab-pane label="风格描述" name="prompt">
            <div class="run-detail-text-body">{{ detailRecord.prompt || '—' }}</div>
          </el-tab-pane>
          <el-tab-pane label="歌词" name="lyrics">
            <!-- 歌词操作行：对齐视图切换（仅已对齐曲目）+ 复制/下载歌词（歌词预览抽屉入口移除后功能并入此处） -->
            <div class="lyrics-toolbar">
              <div class="lyrics-toolbar-actions">
                <el-button v-if="detailRecord.lyricsAligned" link type="primary" size="small"
                  @click="detailViewMode = detailViewMode === 'aligned' ? 'raw' : 'aligned'">
                  {{ detailViewMode === 'aligned' ? '查看原始歌词' : '查看对齐时间轴' }}
                </el-button>
                <el-button link type="primary" size="small" :icon="CopyDocument" @click="copyLyrics(detailRecord)">复制歌词</el-button>
                <el-button link type="primary" size="small" :icon="Download" @click="downloadLyrics(detailRecord)">下载歌词</el-button>
              </div>
            </div>
            <div v-if="detailRecord.lyricsAligned && detailViewMode === 'aligned'" v-loading="detailTimelineLoading" class="lyrics-align-body">
              <template v-if="detailTimeline">
                <div class="lyrics-dialog-meta lyrics-align-meta">
                  <span>识别语言：{{ detailTimeline.language || '—' }}</span>
                  <span>音频时长：{{ detailTimeline.duration }} 秒</span>
                  <span>歌词行：{{ detailTimeline.lines.length }}</span>
                  <span>实配：{{ detailMatchedCount }} 行</span>
                  <span>插值：{{ detailTimeline.lines.length - detailMatchedCount }} 行</span>
                </div>
                <div class="lyrics-align-list">
                  <div v-for="(line, index) in detailTimeline.lines" :key="index"
                    class="lyrics-align-line" :class="{ 'is-interpolated': !line.matched }">
                    <span class="lyrics-align-time">{{ formatLyricTime(line.start) }}</span>
                    <span class="lyrics-align-text">{{ line.text }}</span>
                    <el-tag v-if="line.words?.length" size="small" type="warning" effect="plain">词 {{ line.words.length }}</el-tag>
                    <el-tag v-if="line.matched" size="small" type="success" effect="plain">实配</el-tag>
                    <el-tag v-else size="small" type="info" effect="plain">插值</el-tag>
                  </div>
                </div>
              </template>
              <div v-else-if="!detailTimelineLoading" class="lyrics-align-empty">
                暂无对齐时间轴数据：该时间轴可能由旧版本生成（无 matched 标记），重新对齐即可
              </div>
            </div>
            <pre v-else class="run-detail-lyrics">{{ detailRecord.lyrics || '（纯音乐）' }}</pre>
          </el-tab-pane>
          <el-tab-pane label="信息" name="info">
            <div class="run-detail-grid">
              <div class="run-detail-field">
                <span class="run-detail-label">时间</span>
                <span class="run-detail-value">{{ formatDateTime(detailRecord.createTime) }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">模型</span>
                <span class="run-detail-value">{{ detailRecord.modelName || '—' }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">风格</span>
                <span class="run-detail-value">{{ detailRecord.style || '—' }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">主题</span>
                <span class="run-detail-value">{{ detailRecord.theme || '—' }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">情绪</span>
                <span class="run-detail-value">{{ detailRecord.mood || '—' }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">生成方式</span>
                <span class="run-detail-value">{{ detailRecord.genSource === 'TASK' ? '自动生成' : '手动' }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">时长</span>
                <span class="run-detail-value">{{ formatDurationDetail(detailRecord.durationSec) }}</span>
              </div>
              <div class="run-detail-field">
                <span class="run-detail-label">语言</span>
                <span class="run-detail-value">{{ formatLanguage(detailRecord.language) }}</span>
              </div>
            </div>
            <!-- 音频与生成参数并入信息 tab（小节标题分隔，复用运行详情分区样式） -->
            <div class="run-detail-section">
              <div class="run-detail-section-title">音频与生成参数</div>
              <div class="run-detail-grid">
                <div class="run-detail-field">
                  <span class="run-detail-label">耗时</span>
                  <span class="run-detail-value">{{ detailRecord.elapsedMs ? formatElapsed(detailRecord.elapsedMs) : '—' }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">大小</span>
                  <span class="run-detail-value">{{ isPendingStatus(detailRecord.status) ? '—' : formatSize(detailRecord.audioSize) }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">音频格式</span>
                  <span class="run-detail-value">{{ isPendingStatus(detailRecord.status) ? '—' : String(detailRecord.audioFormat || 'wav').toUpperCase() }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">采样率</span>
                  <span class="run-detail-value">{{ detailRecord.sampleRate ? `${detailRecord.sampleRate} Hz` : '—' }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">声道</span>
                  <span class="run-detail-value">{{ detailRecord.channels ?? '—' }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">Seed</span>
                  <span class="run-detail-value">{{ detailRecord.seed }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">推理步数</span>
                  <span class="run-detail-value">{{ detailRecord.steps }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">采样器模式</span>
                  <span class="run-detail-value">{{ detailRecord.samplerMode || '—' }}</span>
                </div>
                <div class="run-detail-field">
                  <span class="run-detail-label">循环深度</span>
                  <span class="run-detail-value">{{ detailRecord.loopDepth }}</span>
                </div>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </template>
    </el-drawer>

    <!-- 编辑音乐记录信息：只更新名称/主题/情绪/风格/风格描述/歌词，不重新生成音频 -->
    <el-drawer
      v-model="editDrawerVisible"
      title="编辑音乐信息"
      direction="rtl"
      size="min(680px, 94vw)"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-form label-position="top">
        <el-form-item label="名称" required>
          <el-input v-model="editForm.name" maxlength="128" show-word-limit placeholder="请输入名称" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="8">
            <el-form-item label="歌曲主题">
              <el-select
                v-model="editForm.theme"
                filterable
                clearable
                allow-create
                default-first-option
                placeholder="选择歌曲主题"
                style="width: 100%"
              >
                <el-option-group v-for="group in MUSIC_THEME_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="t in group.styles" :key="t" :label="t" :value="t" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="歌曲情绪">
              <el-select
                v-model="editForm.mood"
                filterable
                clearable
                allow-create
                default-first-option
                placeholder="选择歌曲情绪"
                style="width: 100%"
              >
                <el-option-group v-for="group in MUSIC_MOOD_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="m in group.styles" :key="m" :label="m" :value="m" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="音乐风格">
              <el-select
                v-model="editForm.style"
                filterable
                clearable
                allow-create
                default-first-option
                placeholder="选择音乐风格"
                style="width: 100%"
              >
                <el-option-group v-for="group in MUSIC_STYLE_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="s in group.styles" :key="s" :label="s" :value="s" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="音乐风格描述" required>
          <el-input
            v-model="editForm.prompt"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="请输入音乐风格描述"
          />
        </el-form-item>
        <el-form-item label="歌词">
          <el-input
            v-model="editForm.lyrics"
            type="textarea"
            :rows="8"
            maxlength="20000"
            show-word-limit
            placeholder="留空表示纯音乐；支持 [前奏]/[主歌]/[副歌] 等段落标记"
          />
        </el-form-item>
        <div class="form-hint">仅更新歌曲信息，不会重新生成音频；生成中的记录不支持编辑</div>
      </el-form>
      <template #footer>
        <el-button @click="editDrawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="saveEditRecord">保存</el-button>
      </template>
    </el-drawer>

    <!-- draggable：Element Plus 原生弹窗拖拽——按住标题栏移动，拖动范围限制在视口内，窗口尺寸变化时自动校正位置 -->
    <el-dialog
      v-model="assistAllDialogVisible"
      title="AI 一键生成"
      width="min(980px, 94vw)"
      top="2vh"
      draggable
      :close-on-click-modal="false"
      append-to-body
    >
      <!-- 左右并列：左侧输入（模型/主题/情绪/风格/乐器/描述），右侧生成结果 -->
      <div class="assist-all-layout">
        <div class="assist-all-form">
          <el-form label-position="top">
            <el-form-item label="AI 模型">
              <el-select
                v-model="selectedChatModelId"
                placeholder="选择聊天模型"
                clearable
                filterable
                style="width: 100%"
              >
                <el-option
                  v-for="model in chatModels"
                  :key="model.id"
                  :label="model.name + (model.defaultModel ? '（默认）' : '')"
                  :value="String(model.id)"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="歌曲主题">
              <el-select
                v-model="assistAllTheme"
                filterable
                clearable
                placeholder="选择歌曲主题，或留空由风格/描述决定"
                style="width: 100%"
              >
                <el-option :value="CREATIVE_RANDOM" label="随机" />
                <el-option-group v-for="group in MUSIC_THEME_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="t in group.styles" :key="t" :label="t" :value="t" />
                </el-option-group>
              </el-select>
              <div class="form-hint">AI 将围绕主题创作歌词与意境；也可留空，由风格/描述决定</div>
            </el-form-item>
            <el-form-item label="歌曲情绪">
              <el-select
                v-model="assistAllMood"
                filterable
                clearable
                placeholder="选择歌曲情绪，或留空由主题/风格/描述决定"
                style="width: 100%"
              >
                <el-option :value="CREATIVE_RANDOM" label="随机" />
                <el-option-group v-for="group in MUSIC_MOOD_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="m in group.styles" :key="m" :label="m" :value="m" />
                </el-option-group>
              </el-select>
              <div class="form-hint">AI 创作的情感基调；也可留空，由主题/风格/描述决定</div>
            </el-form-item>
            <el-form-item label="音乐风格">
              <el-select
                v-model="assistAllStyle"
                filterable
                clearable
                placeholder="选择音乐风格，或留空由下方描述决定"
                style="width: 100%"
              >
                <el-option :value="CREATIVE_RANDOM" label="随机" />
                <el-option-group v-for="group in MUSIC_STYLE_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="style in group.styles" :key="style" :label="style" :value="style" />
                </el-option-group>
              </el-select>
              <div class="form-hint">AI 将围绕所选风格创作；也可不选风格，仅用描述指定</div>
            </el-form-item>
            <el-form-item label="乐器">
              <div class="instrument-picker" @click="openInstrumentDialog('assistAll')">
                <el-tag
                  v-for="i in assistAllInstrument"
                  :key="i"
                  size="small"
                  closable
                  @close="removeInstrument(i, 'assistAll')"
                >{{ i }}</el-tag>
                <span v-if="!assistAllInstrument.length" class="instrument-picker-placeholder">
                  点击选择主导乐器（可多选），或留空由风格/描述决定
                </span>
              </div>
              <div class="form-hint">AI 将以所选乐器为核心编排；可多选，也可留空由风格/描述决定</div>
            </el-form-item>
            <el-form-item label="音乐风格描述">
              <el-input
                v-model="assistAllPrompt"
                type="textarea"
                :rows="4"
                maxlength="2000"
                show-word-limit
                placeholder="可选：补充情绪、意境、乐器、节奏等细节…"
              />
            </el-form-item>
          </el-form>
        </div>
        <div class="assist-all-output">
          <div v-if="assistAllResult">
            <!-- 标签置顶：名称/风格描述/歌词 的标签显示在内容上方，与左侧表单标签风格一致 -->
            <el-descriptions :column="1" direction="vertical" border size="small">
              <el-descriptions-item label="名称">{{ assistAllResult.name || '—' }}</el-descriptions-item>
              <el-descriptions-item label="时长">{{ assistAllResult.durationSec ? `${assistAllResult.durationSec} 秒` : '—' }}</el-descriptions-item>
              <el-descriptions-item label="风格描述">
                <pre class="assist-all-description">{{ assistAllResult.description || '—' }}</pre>
              </el-descriptions-item>
              <el-descriptions-item :label="`歌词（${lyricsCharCount} 字）`">
                <pre class="assist-all-lyrics">{{ assistAllResult.lyrics || '（纯音乐）' }}</pre>
              </el-descriptions-item>
            </el-descriptions>
          </div>
          <el-empty v-else :image-size="72" description="选择风格或输入描述后点击「开始生成」，结果将展示在这里" />
        </div>
      </div>

      <template #footer>
        <el-button @click="assistAllDialogVisible = false">关闭</el-button>
        <el-button type="primary" :icon="MagicStick" :loading="assistAllLoading" @click="runAssistAll">
          {{ assistAllResult ? '重新生成' : '开始生成' }}
        </el-button>
        <el-button v-if="assistAllResult" type="success" @click="applyAssistAll">应用到表单</el-button>
      </template>
    </el-dialog>

    <!-- 乐器选择弹窗：分组网格一屏展示全部选项，点选 chips；暂存编辑，「确定」才应用、「取消」丢弃 -->
    <el-dialog
      v-model="instrumentDialogVisible"
      title="选择乐器"
      width="min(720px, 92vw)"
      top="6vh"
      :close-on-click-modal="false"
      append-to-body
    >
      <div class="instrument-dialog-body">
        <div v-for="group in MUSIC_INSTRUMENT_GROUPS" :key="group.label" class="instrument-group">
          <div class="instrument-group-label">{{ group.label }}</div>
          <div class="instrument-options">
            <button
              v-for="i in group.styles"
              :key="i"
              type="button"
              class="instrument-chip"
              :class="{ 'instrument-chip--active': instrumentDraft.includes(i) }"
              @click="toggleInstrumentDraft(i)"
            >{{ i }}</button>
          </div>
        </div>
      </div>
      <template #footer>
        <div class="instrument-dialog-footer">
          <span class="instrument-dialog-count">已选 {{ instrumentDraft.length }} 件</span>
          <div class="instrument-dialog-actions">
            <el-button @click="instrumentDraft = []">清空</el-button>
            <el-button @click="instrumentDialogVisible = false">取消</el-button>
            <el-button type="primary" @click="confirmInstrumentSelection">确定</el-button>
          </div>
        </div>
      </template>
    </el-dialog>

    <!-- 创作选项选择弹窗（自动生成任务 主题/情绪/风格/接口协议）：交互与乐器选择器一致——分组 chips 点选、暂存编辑「确定」才应用；
         「随机」与具体选项互斥（后点者生效）：选具体选项=运行时从所选随机挑一个；随机=完整选项池/全部协议随机 -->
    <el-dialog
      v-model="creativeDialogVisible"
      :title="`选择${CREATIVE_FIELD_LABELS[creativeField]}`"
      width="min(720px, 92vw)"
      top="6vh"
      :close-on-click-modal="false"
      append-to-body
    >
      <div class="instrument-dialog-body">
        <div v-for="group in creativeGroups" :key="group.label" class="instrument-group">
          <div class="instrument-group-label">{{ group.label }}</div>
          <div class="instrument-options">
            <button
              v-for="o in group.options"
              :key="o.value"
              type="button"
              class="instrument-chip"
              :class="{ 'instrument-chip--active': creativeDraft.includes(o.value) }"
              @click="toggleCreativeDraft(o.value)"
            >{{ o.label }}</button>
          </div>
        </div>
      </div>
      <template #footer>
        <div class="instrument-dialog-footer">
          <span class="instrument-dialog-count">已选 {{ creativeDraft.length }} 项</span>
          <div class="instrument-dialog-actions">
            <el-button @click="creativeDraft = []">清空</el-button>
            <el-button @click="creativeDialogVisible = false">取消</el-button>
            <el-button type="primary" @click="confirmCreativeSelection">确定</el-button>
          </div>
        </div>
      </template>
    </el-dialog>

    <el-drawer
      v-model="configDrawerVisible"
      direction="rtl"
      size="min(560px, 94vw)"
      :show-close="false"
      :close-on-click-modal="false"
      append-to-body
      class="music-config-drawer"
    >
      <template #header>
        <div class="drawer-header-row">
          <strong class="drawer-title">生成配置</strong>
          <div class="drawer-header-actions">
            <el-button
              type="primary"
              size="small"
              :icon="MagicStick"
              title="根据风格描述一键生成名称、描述和歌词"
              @click="openAssistAll"
            >
              一键生成
            </el-button>
            <el-button link aria-label="关闭生成配置" title="关闭" @click="configDrawerVisible = false">
              <el-icon><Close /></el-icon>
            </el-button>
          </div>
        </div>
      </template>

      <el-form label-position="top" @submit.prevent="generate">
        <el-form-item label="AI 模型">
          <el-select
            v-model="selectedChatModelId"
            placeholder="选择聊天模型"
            clearable
            filterable
            style="width: 100%"
          >
            <el-option
              v-for="model in chatModels"
              :key="model.id"
              :label="model.name + (model.defaultModel ? '（默认）' : '')"
              :value="String(model.id)"
            />
          </el-select>
          <div class="form-hint">用于 AI 生成名称、描述和歌词；留空则使用系统默认模型</div>
        </el-form-item>
        <el-form-item label="名称（可选）">
          <el-input
            v-model="name"
            clearable
            maxlength="128"
            placeholder="留空则按风格描述自动命名，生成后可重命名"
          >
            <template #append>
              <el-button
                :icon="MagicStick"
                :loading="assistLoading === 'name'"
                title="AI 生成名称"
                @click="assist('name')"
              />
            </template>
          </el-input>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="歌曲主题">
              <el-select
                v-model="genTheme"
                filterable
                clearable
                placeholder="选择歌曲主题，或留空"
                style="width: 100%"
              >
                <el-option-group v-for="group in MUSIC_THEME_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="t in group.styles" :key="t" :label="t" :value="t" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="歌曲情绪">
              <el-select
                v-model="genMood"
                filterable
                clearable
                placeholder="选择歌曲情绪，或留空"
                style="width: 100%"
              >
                <el-option-group v-for="group in MUSIC_MOOD_GROUPS" :key="group.label" :label="group.label">
                  <el-option v-for="m in group.styles" :key="m" :label="m" :value="m" />
                </el-option-group>
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="音乐风格">
          <el-select
            v-model="style"
            filterable
            clearable
            placeholder="选择音乐风格，或留空由下方描述决定"
            style="width: 100%"
          >
            <el-option-group v-for="group in MUSIC_STYLE_GROUPS" :key="group.label" :label="group.label">
              <el-option v-for="s in group.styles" :key="s" :label="s" :value="s" />
            </el-option-group>
          </el-select>
        </el-form-item>
        <el-form-item label="音乐风格描述" required>
          <el-input
            v-model="prompt"
            type="textarea"
            :rows="5"
            maxlength="2000"
            show-word-limit
            placeholder="例如：Chinese ancient style (Gufeng), solemn male choir, guqin, bianzhong, steady ceremonial rhythm…"
          />
          <div class="ai-assist-row">
            <el-button
              link
              type="primary"
              size="small"
              :icon="MagicStick"
              :loading="assistLoading === 'description'"
              @click="assist('description')"
            >
              AI 生成描述
            </el-button>
          </div>
        </el-form-item>
        <el-form-item label="歌词（可选）">
          <el-input
            v-model="lyrics"
            type="textarea"
            :rows="8"
            maxlength="20000"
            show-word-limit
            placeholder="留空表示纯音乐；支持 [前奏]/[主歌]/[副歌] 等段落标记"
          />
          <div class="ai-assist-row">
            <el-button
              link
              type="primary"
              size="small"
              :icon="MagicStick"
              :loading="assistLoading === 'lyrics'"
              :title="lyrics.trim()
                ? '歌词已有内容：AI 仅改编编排（段落结构/行序/重复/断句），文字保持不变；清空歌词后点击则创作新词'
                : '根据音乐风格、描述与名称创作新歌词'"
              @click="assist('lyrics')"
            >
              AI 生成歌词
            </el-button>
          </div>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="时长（秒）">
              <el-input-number v-model="durationSec" :min="selectedProtocolMinDuration" :max="selectedProtocolMaxDuration" style="width: 100%" />
              <div class="ai-assist-row ai-assist-row--compact">
                <el-button
                  link
                  type="primary"
                  size="small"
                  :icon="MagicStick"
                  :loading="assistLoading === 'duration'"
                  @click="assistDuration"
                >
                  AI 推荐时长
                </el-button>
              </div>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="随机种子">
              <div class="seed-row">
                <el-input-number v-model="seed" :min="0" :max="2147483647" :controls="false" class="seed-number" />
                <el-button :icon="Refresh" circle title="重新随机种子" @click="seed = randomSeed()" />
              </div>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="接口协议">
              <el-select v-model="selectedProtocolId" style="width: 100%" placeholder="请选择协议" @change="applyProtocolParams(true)">
                <el-option
                  v-for="p in protocolOptions"
                  :key="p.id"
                  :label="p.defaultModel ? `${p.name}（默认）` : p.name"
                  :value="p.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="语言">
              <el-select
                v-model="language"
                filterable
                allow-create
                default-first-option
                style="width: 100%"
                placeholder="例如 auto / zh / en"
                :disabled="selectedProtocolId == null"
              >
                <el-option label="自动 (auto)" value="auto" />
                <el-option label="中文 (zh)" value="zh" />
                <el-option label="英语 (en)" value="en" />
                <el-option label="日语 (ja)" value="ja" />
                <el-option label="韩语 (ko)" value="ko" />
                <el-option label="粤语 (yue)" value="yue" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>

        <div class="model-params-readonly">
          <span class="model-params-caption">生成参数随所选模型（只读）</span>
          <div class="model-params-grid">
            <div class="model-param-item">
              <span class="model-param-label">推理步数</span>
              <span class="model-param-value">{{ steps }}</span>
            </div>
            <div v-if="selectedProtocolSupportsLegacyParams" class="model-param-item">
              <span class="model-param-label">循环深度</span>
              <span class="model-param-value">{{ loopDepth }}</span>
            </div>
            <div v-if="selectedProtocolSupportsLegacyParams" class="model-param-item">
              <span class="model-param-label">采样器模式</span>
              <span class="model-param-value">{{ samplerMode || '—' }}</span>
            </div>
          </div>
        </div>
      </el-form>

      <template #footer>
        <div class="drawer-footer">
          <span class="form-hint">长时长歌曲可能需要数分钟，生成会在后台继续，完成后可在音乐列表中查看结果</span>
          <el-button type="primary" :icon="Headset" @click="generate">开始生成</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 音乐生成接口配置抽屉：destroy-on-close 保证每次打开重新加载最新配置 -->
    <el-drawer
      v-model="musicConfigDrawerVisible"
      title="音乐生成接口配置"
      direction="rtl"
      size="min(560px, 94vw)"
      destroy-on-close
      append-to-body
    >
      <AiMusicConfig />
    </el-drawer>

    <!-- 音乐自动生成任务抽屉（定时版 AI 一键生成）：任务到达生成间隔后由后端定时扫描触发「AI 创作 → 音乐生成」，结果归属当前用户；
         宽度保证任务表格（列宽合计约 891px）+ 抽屉内边距（20px×2）完整显示、不出现横向滚动条 -->
    <el-drawer
      v-model="autoGenDrawerVisible"
      title="音乐自动生成任务"
      direction="rtl"
      size="min(980px, 96vw)"
    >
      <div class="auto-gen-toolbar">
        <span class="auto-gen-hint">任务到达生成间隔后，AI 据所选主题/情绪/风格/乐器自动创作并生成音乐（主题/情绪/风格可多选，运行时从所选随机挑一个；「随机」=完整选项池随机；每次随机种子保证多样），结果出现在音乐列表</span>
        <el-button type="primary" :icon="FolderAdd" @click="openAutoGenForm()">新建任务</el-button>
      </div>
      <el-table :data="autoGenTasks" v-loading="autoGenLoading" stripe border size="small">
        <el-table-column label="名称" min-width="190" show-overflow-tooltip>
          <template #default="{ row }">{{ row.name || '未命名任务' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="70" align="center">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" @change="toggleAutoGenTask(row, $event)" />
          </template>
        </el-table-column>
        <el-table-column label="间隔" width="86" align="center">
          <template #default="{ row }">每 {{ row.intervalMin }} 分</template>
        </el-table-column>
        <el-table-column label="主题/情绪/风格" min-width="120" show-overflow-tooltip>
          <template #default="{ row }">{{ formatCreativeTrio(row.theme, row.mood, row.style, row.prompt) }}</template>
        </el-table-column>
        <el-table-column label="上次触发" width="150">
          <template #default="{ row }">{{ row.lastRunTime ? formatDateTime(row.lastRunTime) : '—' }}</template>
        </el-table-column>
        <el-table-column label="下次触发" width="150">
          <template #default="{ row }">
            {{ !row.enabled ? '已停用' : (row.nextRunTime ? formatDateTime(row.nextRunTime) : '到期即触发') }}
          </template>
        </el-table-column>
        <el-table-column label="操作" width="125" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" :icon="VideoPlay" title="立即运行" :loading="runningTaskId === row.id" @click="runAutoGenTaskNow(row)" />
            <el-button link type="primary" size="small" :icon="EditPen" title="编辑任务" @click="openAutoGenForm(row)" />
            <el-dropdown trigger="click" popper-class="music-row-operation-menu"
              @command="(command: string) => handleAutoGenTaskCommand(command, row)">
              <el-button link class="action-more-btn" title="更多操作"><el-icon><MoreFilled /></el-icon></el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="runs" :icon="Document">运行记录</el-dropdown-item>
                  <el-dropdown-item command="copy" :icon="CopyDocument">复制</el-dropdown-item>
                  <el-dropdown-item command="delete" :icon="Delete" divided class="is-danger">删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
      </el-table>
    </el-drawer>

    <!-- 自动生成任务 新建/编辑 抽屉 -->
    <el-drawer
      v-model="autoGenFormVisible"
      :title="autoGenEditingId == null ? '新建自动生成任务' : '编辑自动生成任务'"
      direction="rtl"
      size="min(560px, 94vw)"
      append-to-body
    >
      <el-form :model="autoGenForm" label-width="96px">
        <el-form-item label="任务名称">
          <el-input v-model="autoGenForm.name" placeholder="可选，列表展示用" maxlength="128" />
        </el-form-item>
        <el-form-item label="歌曲标题">
          <el-input v-model="autoGenForm.title" placeholder="可选：填写后直接作为歌曲标题（不再 AI 生成）；留空由 AI 按主题/情绪/风格创作" maxlength="128" />
        </el-form-item>
        <el-form-item label="AI 模型">
          <el-select v-model="autoGenForm.chatModelId" placeholder="选择聊天模型（留空用系统默认）" clearable filterable style="width: 100%">
            <el-option
              v-for="model in chatModels"
              :key="model.id"
              :label="model.name + (model.defaultModel ? '（默认）' : '')"
              :value="String(model.id)"
            />
          </el-select>
          <div class="form-hint">用于 AI 一键生成创作歌词与风格描述</div>
        </el-form-item>
        <el-form-item label="歌曲主题">
          <div class="instrument-picker" @click="openCreativeDialog('theme')">
            <el-tag
              v-for="t in autoGenForm.theme"
              :key="t"
              size="small"
              closable
              @close="removeCreativeValue('theme', t)"
            >{{ formatCreativeValue(t) }}</el-tag>
            <span v-if="!autoGenForm.theme.length" class="instrument-picker-placeholder">
              点击选择主题（可多选），或留空
            </span>
          </div>
        </el-form-item>
        <el-form-item label="歌曲情绪">
          <div class="instrument-picker" @click="openCreativeDialog('mood')">
            <el-tag
              v-for="m in autoGenForm.mood"
              :key="m"
              size="small"
              closable
              @close="removeCreativeValue('mood', m)"
            >{{ formatCreativeValue(m) }}</el-tag>
            <span v-if="!autoGenForm.mood.length" class="instrument-picker-placeholder">
              点击选择情绪（可多选），或留空
            </span>
          </div>
        </el-form-item>
        <el-form-item label="音乐风格">
          <div class="instrument-picker" @click="openCreativeDialog('style')">
            <el-tag
              v-for="s in autoGenForm.style"
              :key="s"
              size="small"
              closable
              @close="removeCreativeValue('style', s)"
            >{{ formatCreativeValue(s) }}</el-tag>
            <span v-if="!autoGenForm.style.length" class="instrument-picker-placeholder">
              点击选择音乐风格（可多选），或留空由描述决定
            </span>
          </div>
        </el-form-item>
        <el-form-item label="乐器">
          <div class="instrument-picker" @click="openInstrumentDialog('autoGen')">
            <el-tag
              v-for="i in autoGenForm.instruments"
              :key="i"
              size="small"
              closable
              @close="removeInstrument(i, 'autoGen')"
            >{{ i }}</el-tag>
            <span v-if="!autoGenForm.instruments.length" class="instrument-picker-placeholder">
              点击选择主导乐器（可多选），或留空由风格/描述决定
            </span>
          </div>
        </el-form-item>
        <el-form-item label="风格描述">
          <el-input v-model="autoGenForm.prompt" type="textarea" :rows="3" placeholder="可选：补充情绪、意境、乐器、节奏等细节（主题/情绪/风格/乐器/描述至少填一项）" maxlength="2000" />
        </el-form-item>
        <el-form-item label="歌词">
          <el-input
            v-model="autoGenForm.lyrics"
            type="textarea"
            :rows="4"
            :placeholder="autoGenForm.lyricsMode === 'REWRITE'
              ? '可选：预置歌词内容（文字作参考，AI 生成新内容并编排）；留空由 AI 自由创作歌词'
              : '可选：预置歌词内容（歌词不再重新生成，AI 仅改编排：段落结构/行序/重复/断句，文字保持不变）；留空由 AI 自由创作歌词'" />
          <!-- 歌词模式（仅填写预置歌词时生效）：ARRANGE=文字不变、AI 仅编排；REWRITE=文字作参考、AI 生成新内容并编排 -->
          <el-radio-group v-model="autoGenForm.lyricsMode" class="lyrics-mode-group">
            <el-radio value="ARRANGE">文字不变，AI 仅编排</el-radio>
            <el-radio value="REWRITE">文字作参考，AI 生成新内容</el-radio>
          </el-radio-group>
          <div class="form-hint">歌词模式仅在填写了预置歌词时生效；歌词留空时均由 AI 自由创作</div>
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="时长（秒）">
              <el-input-number v-model="autoGenForm.durationSec" :min="1" :max="600" controls-position="right" style="width: 100%" placeholder="空用 AI 推荐" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="生成间隔">
              <el-input-number v-model="autoGenForm.intervalMin" :min="1" :max="10080" controls-position="right" style="width: 100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="语言">
              <el-select v-model="autoGenForm.language" filterable allow-create default-first-option style="width: 100%" placeholder="例如 auto / zh / en">
                <el-option label="自动 (auto)" value="auto" />
                <el-option label="中文 (zh)" value="zh" />
                <el-option label="英语 (en)" value="en" />
                <el-option label="日语 (ja)" value="ja" />
                <el-option label="韩语 (ko)" value="ko" />
                <el-option label="粤语 (yue)" value="yue" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <!-- 接口协议与其他多选 picker（主题/情绪/风格/乐器）一致独占整行：半宽列内协议名标签与占位文案过于拥挤 -->
        <el-form-item label="接口协议">
          <div class="instrument-picker" @click="openCreativeDialog('protocolId')">
            <el-tag
              v-for="p in autoGenForm.protocolId"
              :key="p"
              size="small"
              closable
              @close="removeCreativeValue('protocolId', p)"
            >{{ protocolTagLabel(p) }}</el-tag>
            <span v-if="!autoGenForm.protocolId.length" class="instrument-picker-placeholder">
              点击选择接口协议（可多选），或留空用默认协议
            </span>
          </div>
          <div class="form-hint">音乐生成所用协议（多选时每次触发从所选随机选一个）</div>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="autoGenForm.enabled" />
          <span class="auto-gen-unit">停用后不再自动触发</span>
        </el-form-item>
      </el-form>
      <div class="auto-gen-form-footer">
        <el-button @click="autoGenFormVisible = false">取消</el-button>
        <el-button type="primary" :loading="autoGenSaving" @click="saveAutoGenTask">保存</el-button>
      </div>
    </el-drawer>

    <!-- 自动生成任务 运行记录抽屉：每次运行（定时/立即）快照的全部参数与结果 -->
    <el-drawer
      v-model="runRecordsVisible"
      title="运行记录"
      direction="rtl"
      size="min(760px, 94vw)"
      append-to-body
    >
      <div class="run-records-hint">每次运行快照当次全部参数与结果；「随机」选项记录解析后的实际值，点「详情」查看完整参数</div>
      <el-table :data="runRecords" v-loading="runRecordsLoading" stripe border size="small">
        <el-table-column label="运行时间" width="150">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="触发方式" width="80" align="center">
          <template #default="{ row }">{{ row.triggerType === 'MANUAL' ? '立即运行' : '定时触发' }}</template>
        </el-table-column>
        <el-table-column label="结果" width="70" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 'SUCCESS' ? 'success' : 'danger'" size="small">
              {{ row.status === 'SUCCESS' ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="主题/情绪/风格" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">{{ formatCreativeTrio(row.theme, row.mood, row.style) }}</template>
        </el-table-column>
        <el-table-column label="AI 创作名称" min-width="120" show-overflow-tooltip>
          <template #default="{ row }">{{ row.aiName || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="70" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openRunDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-if="runRecordsTotal"
        class="pagination"
        v-model:current-page="runRecordsPage"
        v-model:page-size="runRecordsPageSize"
        :total="runRecordsTotal"
        :page-sizes="[10, 15, 20, 50]"
        layout="total, sizes, prev, pager, next, jumper"
        @change="loadRunRecords"
      />
    </el-drawer>

    <!-- 歌词对齐引擎选择：默认接口配置所选引擎，本次对齐可切换（STARS 暂仅支持中文歌词） -->
    <el-dialog v-model="alignDialogVisible" title="歌词对齐" width="min(520px, 94vw)" append-to-body>
      <p class="align-dialog-hint">
        {{ alignDialogRecord?.lyricsAligned
          ? `“${alignDialogRecord?.name || '曲目'}”已对齐过，重新对齐将覆盖现有时间轴。`
          : `将对“${alignDialogRecord?.name || '曲目'}”的音频与歌词对齐生成时间轴。` }}
        后台任务，可能需要几分钟。
      </p>
      <el-radio-group v-model="alignEngineChoice" class="align-engine-group">
        <el-radio value="whisperx">whisperX（转写匹配）</el-radio>
        <el-radio value="stars">STARS（歌声强制对齐）</el-radio>
      </el-radio-group>
      <small class="align-dialog-hint">
        默认为「接口配置」所选的对齐引擎（当前 {{ defaultAlignEngine === 'stars' ? 'STARS' : 'whisperX' }}）；
        STARS 暂仅支持中文歌词，所选引擎服务未配置时提交会提示。
      </small>
      <template #footer>
        <el-button @click="alignDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmAlign">开始对齐</el-button>
      </template>
    </el-dialog>

    <!-- 剪切板导入兜底弹窗：Clipboard API 不可用（非安全上下文/权限被拒）时手动粘贴复制的歌曲信息 -->
    <el-dialog v-model="pasteImportVisible" title="从剪切板导入" width="min(560px, 94vw)" append-to-body>
      <div class="paste-import-hint">复制歌曲信息后，在下方文本框按 Ctrl+V（Mac 为 ⌘+V）粘贴</div>
      <el-input
        v-model="pasteImportText"
        type="textarea"
        :rows="8"
        placeholder="在此粘贴复制的歌曲信息…"
      />
      <template #footer>
        <el-button @click="pasteImportVisible = false">取消</el-button>
        <el-button type="primary" @click="confirmPasteImport">导入</el-button>
      </template>
    </el-dialog>

    <!-- 运行记录 详情抽屉：单次运行的全部参数快照 -->
    <el-drawer v-model="runDetailVisible" title="运行详情" direction="rtl" size="min(640px, 94vw)" append-to-body>
      <div class="run-detail">
        <!-- 概览 -->
        <div class="run-detail-meta">
          <div class="run-detail-meta-item">
            <span class="run-detail-meta-label">运行时间</span>
            <span class="run-detail-meta-value">{{ formatDateTime(runDetail.createTime) }}</span>
          </div>
          <div class="run-detail-meta-item">
            <span class="run-detail-meta-label">触发方式</span>
            <span class="run-detail-meta-value">{{ runDetail.triggerType === 'MANUAL' ? '立即运行' : '定时触发' }}</span>
          </div>
          <div class="run-detail-meta-item">
            <span class="run-detail-meta-label">结果</span>
            <span class="run-detail-meta-value">
              <el-tag :type="runDetail.status === 'SUCCESS' ? 'success' : 'danger'" size="small">
                {{ runDetail.status === 'SUCCESS' ? '成功' : '失败' }}
              </el-tag>
            </span>
          </div>
          <div class="run-detail-meta-item">
            <span class="run-detail-meta-label">随机种子</span>
            <span class="run-detail-meta-value">{{ runDetail.seed != null ? runDetail.seed : '—' }}</span>
          </div>
        </div>

        <!-- 失败原因 -->
        <div v-if="runDetail.errorMessage" class="run-detail-error">
          <div class="run-detail-error-label">失败原因</div>
          <div class="run-detail-error-text">{{ runDetail.errorMessage }}</div>
        </div>

        <!-- 创作输入 -->
        <div class="run-detail-section">
          <div class="run-detail-section-title">创作输入</div>
          <div class="run-detail-grid">
            <div class="run-detail-field">
              <span class="run-detail-label">主题</span>
              <span class="run-detail-value">{{ runDetail.theme || '—' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">情绪</span>
              <span class="run-detail-value">{{ runDetail.mood || '—' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">风格</span>
              <span class="run-detail-value">{{ runDetail.style || '—' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">乐器</span>
              <span class="run-detail-value">{{ runDetail.instrument || '—' }}</span>
            </div>
          </div>
          <div class="run-detail-text">
            <div class="run-detail-label">风格描述（输入）</div>
            <div class="run-detail-text-body">{{ runDetail.prompt || '—' }}</div>
          </div>
        </div>

        <!-- 生成配置 -->
        <div class="run-detail-section">
          <div class="run-detail-section-title">生成配置</div>
          <div class="run-detail-grid">
            <div class="run-detail-field">
              <span class="run-detail-label">AI 模型</span>
              <span class="run-detail-value">{{ chatModelLabel(runDetail.chatModelId) }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">接口协议</span>
              <span class="run-detail-value">{{ protocolLabel(runDetail.protocolId) }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">任务时长</span>
              <span class="run-detail-value">{{ runDetail.durationSec != null ? `${runDetail.durationSec} 秒` : '用 AI 推荐' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">AI 推荐时长</span>
              <span class="run-detail-value">{{ runDetail.aiDurationSec != null ? `${runDetail.aiDurationSec} 秒` : '—' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">语言</span>
              <span class="run-detail-value">{{ runDetail.language || '—' }}</span>
            </div>
            <div class="run-detail-field">
              <span class="run-detail-label">生成的音乐记录</span>
              <span class="run-detail-value">{{ runDetail.generationId != null ? `ID ${runDetail.generationId}` : '—' }}</span>
            </div>
          </div>
        </div>

        <!-- AI 创作结果 -->
        <div class="run-detail-section">
          <div class="run-detail-section-title">AI 创作结果</div>
          <div class="run-detail-text">
            <div class="run-detail-label">AI 创作名称</div>
            <div class="run-detail-text-body">{{ runDetail.aiName || '—' }}</div>
          </div>
          <div class="run-detail-text">
            <div class="run-detail-label">AI 风格描述</div>
            <div class="run-detail-text-body">{{ runDetail.aiDescription || '—' }}</div>
          </div>
          <div class="run-detail-text">
            <div class="run-detail-label">AI 歌词</div>
            <pre class="run-detail-lyrics">{{ runDetail.aiLyrics || '（纯音乐）' }}</pre>
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import { Close, CopyDocument, Delete, DocumentCopy, Download, Document, Edit, EditPen, FolderAdd, Headset, MagicStick, MoreFilled, Refresh, Search, Setting, Star, StarFilled, Timer, VideoPlay } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import {
  alignMusicLyrics,
  musicAlignDefaultEngine,
  createMusicAutoGenTask,
  deleteMusicAutoGenTask,
  deleteMusicHistory,
  deleteMusicHistoryBatch,
  getChatModels,
  musicAssist,
  musicAssistAll,
  musicAssistDuration,
  musicAutoGenTaskRuns,
  musicAutoGenTasks,
  musicGenerate,
  musicProtocols,
  musicHistoryAudio,
  musicHistoryDetail,
  musicHistoryLyrics,
  musicHistoryPage,
  renameMusicHistory,
  runMusicAutoGenTaskNow,
  setMusicHistoryFavorite,
  toggleMusicAutoGenTask,
  updateMusicHistory,
  updateMusicAutoGenTask
} from '@/api'
import AiMusicConfig from '@/views/AiMusicConfig.vue'
import { useMusicPlayerStore } from '@/stores/musicPlayer'
import { useUserStore } from '@/stores/user'
import { confirm } from '@/utils/confirm'
import { formatDateTime } from '@/utils/dateTime'

/** 随机种子：生成 [0, 2147483647) 内的随机整数 */
const randomSeed = () => Math.floor(Math.random() * 2147483647)

const name = ref('')
const prompt = ref('')
/** 音乐风格：生成表单选定后随生成记录保存；一键生成「应用到表单」时回填 */
const style = ref('')
/** 歌曲主题/情绪：生成配置表单选定；一键生成「应用到表单」时回填，「再次生成」回填原记录值，随生成保存进记录 */
const genTheme = ref('')
const genMood = ref('')
const lyrics = ref('')
const durationSec = ref(200)
const seed = ref(randomSeed())
const steps = ref(15)
const samplerMode = ref('ab3')
const loopDepth = ref(2)
/** 协议档案选项（启用的）：生成表单下拉，值为档案 id */
interface ProtocolParams {
  defaultDurationSec?: number | null
  maxDurationSec?: number | null
  minDurationSec?: number | null
  defaultSteps?: number | null
  defaultSamplerMode?: string | null
  defaultLoopDepth?: number | null
  defaultLanguage?: string | null
}

const protocolOptions = ref<{ id: number; name: string; apiStyle: string; defaultModel: boolean; params: ProtocolParams }[]>([])
const selectedProtocolId = ref<number | null>(null)
const language = ref('auto')

/** 生成参数内置默认（模型未配置时的全局兜底，与后端 MusicProperties 默认一致） */
const BUILTIN_DEFAULTS = {
  durationSec: 200,
  maxDurationSec: 600,
  minDurationSec: 1,
  steps: 15,
  samplerMode: 'ab3',
  loopDepth: 2,
  language: 'auto'
}

/** 当前所选模型的时长上限（时长输入框 :max） */
const selectedProtocolMaxDuration = computed(() => {
  const selected = protocolOptions.value.find((p) => p.id === selectedProtocolId.value)
  return selected?.params.maxDurationSec ?? BUILTIN_DEFAULTS.maxDurationSec
})

/** 当前所选模型的时长下限（时长输入框 :min） */
const selectedProtocolMinDuration = computed(() => {
  const selected = protocolOptions.value.find((p) => p.id === selectedProtocolId.value)
  return selected?.params.minDurationSec ?? BUILTIN_DEFAULTS.minDurationSec
})

/** 当前所选模型是否支持采样器模式/循环深度：仅 ACE music 旧版协议（ace）支持，ACE-Step 1.5 不发送这两个参数 */
const selectedProtocolSupportsLegacyParams = computed(() => {
  const selected = protocolOptions.value.find((p) => p.id === selectedProtocolId.value)
  return selected?.apiStyle === 'ace'
})

/** 应用所选模型的生成参数：只读参数（步数/循环深度/采样器/语言）始终跟随模型。
 *  时长为用户可调项：全新初始化（preserveDuration=false）按模型默认；
 *  切换协议（preserveDuration=true）时若时长已有值且在新协议范围（下限~上限）内则保留，无值按模型默认，超出范围则收拢到范围内。
 *  （「再次生成」以记录参数为准，不走本函数） */
const applyProtocolParams = (preserveDuration = false) => {
  const selected = protocolOptions.value.find((p) => p.id === selectedProtocolId.value)
  const params = selected?.params
  const maxDuration = selectedProtocolMaxDuration.value
  const minDuration = selectedProtocolMinDuration.value
  const modelDuration = Math.min(Math.max(params?.defaultDurationSec ?? BUILTIN_DEFAULTS.durationSec, minDuration), maxDuration)
  if (preserveDuration) {
    const current = durationSec.value
    const hasValue = current != null && !Number.isNaN(current)
    if (!hasValue) {
      durationSec.value = modelDuration
    } else if (current < minDuration || current > maxDuration) {
      durationSec.value = Math.min(Math.max(current, minDuration), maxDuration)
    }
    // 已有值且在范围内：保持不变
  } else {
    durationSec.value = modelDuration
  }
  steps.value = params?.defaultSteps ?? BUILTIN_DEFAULTS.steps
  samplerMode.value = params?.defaultSamplerMode || BUILTIN_DEFAULTS.samplerMode
  loopDepth.value = params?.defaultLoopDepth ?? BUILTIN_DEFAULTS.loopDepth
  language.value = params?.defaultLanguage || BUILTIN_DEFAULTS.language
}

/** 协议下拉默认选中：优先默认模型，无默认时取第一个启用档案 */
const preferredProtocolId = () =>
  (protocolOptions.value.find((p) => p.defaultModel) ?? protocolOptions.value[0])?.id ?? null

/** 生成配置抽屉显隐：由「音乐列表」卡片右上角「新建生成」或历史记录「再次生成」触发 */
const configDrawerVisible = ref(false)

/** 打开生成配置抽屉：先清空为默认配置，「新建生成」始终从空白开始（「再次生成」流程不走本函数，直接回填参数） */
const openConfigDrawer = () => {
  name.value = ''
  style.value = ''
  genTheme.value = ''
  genMood.value = ''
  prompt.value = ''
  lyrics.value = ''
  seed.value = randomSeed()
  selectedProtocolId.value = preferredProtocolId()
  applyProtocolParams()
  configDrawerVisible.value = true
}

/** 全局播放器：挂载在 Layout.vue，跨页面持续播放 */
const musicPlayerStore = useMusicPlayerStore()

const userStore = useUserStore()
/** 管理员角色编码（与后端 MusicController.requireAdmin 的 roleCode 判断一致；state.role 是显示名「管理员」，不可用于比较） */
const isAdmin = computed(() => userStore.roleCode === 'admin')

/** 音乐生成接口配置抽屉显隐：卡片右上角「接口配置」触发（仅管理员可见） */
const musicConfigDrawerVisible = ref(false)

const list = ref<any[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const total = ref(0)
const keyword = ref('')
/** 风格精确筛选（下拉选择，选项与生成表单风格枚举一致；与关键字模糊搜索 AND 组合） */
const styleFilter = ref('')
/** 收藏筛选：勾选后仅返回已收藏曲目（与关键字/风格筛选 AND 组合；收藏的曲目禁止删除） */
const favoriteOnly = ref(false)
/** 已知最大生成记录 ID：新增轮询据此发现新增歌曲（如后端自动生成任务产出）；只增不减 */
const lastSeenMaxId = ref(0)
/** 新增轮询基线是否已建立：首次成功拉取最新记录时只建基线不提示，避免初始列表加载失败时把存量记录全当新增 */
const recordsBaselineSet = ref(false)

const chatModels = ref<any[]>([])
const selectedChatModelId = ref<string>('')

const loadChatModels = async () => {
  try {
    const res: any = await getChatModels()
    const list = res?.data || []
    chatModels.value = list
    if (selectedChatModelId.value) return
    const def = list.find((m: any) => m.defaultModel)
    if (def) selectedChatModelId.value = String(def.id)
    else if (list.length) selectedChatModelId.value = String(list[0].id)
  } catch {
    // 请求拦截器已提示错误
  }
}

const loadData = async () => {
  loading.value = true
  try {
    const res: any = await musicHistoryPage({
      page: page.value,
      pageSize: size.value,
      keyword: keyword.value.trim() || undefined,
      style: styleFilter.value || undefined,
      favorite: favoriteOnly.value || undefined
    })
    const result = res.data
    list.value = result?.records || []
    total.value = Number(result?.total || 0)
    // 列表中对齐中的曲目恢复轮询（后台任务持续，翻页/刷新后继续跟踪）
    resumeAlignPolling()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    loading.value = false
  }
}

const search = () => {
  page.value = 1
  loadData()
}

const resetFilters = () => {
  keyword.value = ''
  styleFilter.value = ''
  favoriteOnly.value = false
  search()
}

const fetchAudioBlob = async (id: string): Promise<Blob> => {
  const response: any = await musicHistoryAudio(id)
  return response instanceof Blob ? response : response.data
}

/** 播放历史记录：曲目交给全局播放器加载；重复点击同一曲目则从头播放。 */
const playRecord = (record: any) => {
  musicPlayerStore.play(record)
}

/** 音频下载文件名：用歌曲名称，替换常见文件系统非法字符（\ / : * ? " < > | 与控制字符）为 _，
 *  去首尾空白与结尾的点（Windows 不允许）；名称为空时返回空串由调用方回退 */
const sanitizeAudioFileName = (name: unknown) => {
  const text = typeof name === 'string' ? name.trim() : ''
  if (!text) {
    return ''
  }
  return text.replace(/[\\/:*?"<>|\x00-\x1f]/g, '_').replace(/[.\s]+$/, '')
}

const downloadRecord = async (record: any) => {
  let url = ''
  try {
    const blob = await fetchAudioBlob(record.id)
    url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    // 保存文件名用歌曲名称（如「饮酒江湖.mp3」）；名称为空回退 music_<id>
    const baseName = sanitizeAudioFileName(record.name) || `music_${record.id}`
    link.download = `${baseName}.${record.audioFormat || 'wav'}`
    document.body.appendChild(link)
    link.click()
    link.remove()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    if (url) {
      URL.revokeObjectURL(url)
    }
  }
}

const downloadLyrics = async (record: any) => {
  try {
    const res: any = await musicHistoryLyrics(record.id)
    const blob = new Blob([res.data ?? ''], { type: 'text/plain;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `music_${record.id}_lyrics.txt`
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
  } catch {
    // 请求拦截器已提示错误
  }
}

/** 写剪贴板：优先异步 Clipboard API，非安全上下文（http+IP 访问）回退 execCommand */
const writeClipboard = async (text: string) => {
  if (navigator.clipboard && window.isSecureContext) {
    await navigator.clipboard.writeText(text)
    return
  }
  const textarea = document.createElement('textarea')
  textarea.value = text
  textarea.style.position = 'fixed'
  textarea.style.opacity = '0'
  document.body.appendChild(textarea)
  textarea.select()
  document.execCommand('copy')
  document.body.removeChild(textarea)
}

/** 复制歌词到剪贴板 */
const copyLyrics = async (record: any) => {
  const text = record?.lyrics || ''
  if (!text) {
    ElMessage.warning('暂无歌词可复制')
    return
  }
  try {
    await writeClipboard(text)
    ElMessage.success('歌词已复制')
  } catch {
    ElMessage.error('复制失败，请手动选择复制')
  }
}

/** 歌曲信息可复制/可导入的字段（与生成表单回填字段一致；durationSec/seed 为数值） */
const SONG_INFO_FIELDS = ['name', 'theme', 'mood', 'style', 'prompt', 'lyrics', 'durationSec', 'seed'] as const

/** 字段值是否可复制/导入：非空字符串或数值（时长/种子） */
const hasSongInfoValue = (value: unknown) =>
  (typeof value === 'string' && value.trim().length > 0) || (typeof value === 'number' && value >= 0)

/** 复制歌曲信息：创作字段 JSON（名称/主题/情绪/风格/描述/歌词/时长/种子），供「从剪切板导入」解析回填生成表单 */
const copyRecordInfo = async (record: any) => {
  const info: Record<string, string | number> = {}
  for (const key of SONG_INFO_FIELDS) {
    const value = record?.[key]
    if (hasSongInfoValue(value)) info[key] = value as string | number
  }
  if (!Object.keys(info).length) {
    ElMessage.warning('暂无可复制的歌曲信息')
    return
  }
  try {
    await writeClipboard(JSON.stringify(info, null, 2))
    ElMessage.success('歌曲信息已复制，可通过「从剪切板导入」回填生成表单')
  } catch {
    ElMessage.error('复制失败，请手动选择复制')
  }
}

/* ---------------------------------------- 从剪切板导入歌曲信息 ---------------------------------------- */

/** 粘贴兜底弹窗显隐与内容：Clipboard API 读取失败时使用 */
const pasteImportVisible = ref(false)
const pasteImportText = ref('')

/** 导入内容解析并回填生成表单：
 *  JSON 对象含歌曲信息字段 → 逐字段回填（名称/主题/情绪/风格/描述/歌词/时长/种子）；
 *  其余文本 → 导入到「音乐风格描述」；两种情况均打开生成配置抽屉，由用户确认后再生成 */
const applyImportedSongInfo = (raw: string) => {
  const text = (raw || '').trim()
  if (!text) {
    ElMessage.warning('剪切板内容为空，请先复制歌曲信息')
    return
  }
  let info: any = null
  try {
    const parsed = JSON.parse(text)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) info = parsed
  } catch {
    info = null
  }
  if (info && SONG_INFO_FIELDS.some((key) => hasSongInfoValue(info[key]))) {
    name.value = typeof info.name === 'string' ? info.name : ''
    genTheme.value = typeof info.theme === 'string' ? info.theme : ''
    genMood.value = typeof info.mood === 'string' ? info.mood : ''
    style.value = typeof info.style === 'string' ? info.style : ''
    prompt.value = typeof info.prompt === 'string' ? info.prompt : ''
    lyrics.value = typeof info.lyrics === 'string' ? info.lyrics : ''
    // 时长：正数才回填（与「再次生成」一致，不夹取协议上下限，由表单输入框约束）
    if (typeof info.durationSec === 'number' && info.durationSec > 0) durationSec.value = info.durationSec
    // 种子：回显复制时的原始种子（同种子生成完全相同的音频，便于复现），与「再次生成」一致
    if (typeof info.seed === 'number' && info.seed >= 0) seed.value = info.seed
    configDrawerVisible.value = true
    ElMessage.success('已从剪切板导入歌曲信息')
    return
  }
  prompt.value = text
  configDrawerVisible.value = true
  ElMessage.success('已将剪切板内容导入到「音乐风格描述」')
}

/** 从剪切板导入：优先 Clipboard API 直接读取；不可用/被拒/内容为空时回退手动粘贴弹窗 */
const importFromClipboard = async () => {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      const text = await navigator.clipboard.readText()
      if (text.trim()) {
        applyImportedSongInfo(text)
        return
      }
    }
  } catch {
    // 权限被拒或读取失败：走手动粘贴兜底
  }
  pasteImportText.value = ''
  pasteImportVisible.value = true
}

/** 兜底弹窗确认导入 */
const confirmPasteImport = () => {
  if (!pasteImportText.value.trim()) {
    ElMessage.warning('请先粘贴复制的歌曲信息')
    return
  }
  pasteImportVisible.value = false
  applyImportedSongInfo(pasteImportText.value)
}

/** 顶栏「更多」下拉命令：自动生成 / 剪切板导入 / 接口配置（低频操作收纳入口） */
const handleHeaderCommand = (command: string) => {
  if (command === 'auto-gen') {
    openAutoGenDrawer()
  } else if (command === 'import') {
    void importFromClipboard()
  } else if (command === 'config') {
    musicConfigDrawerVisible.value = true
  }
}

/** 时间轴秒数 → mm:ss.d（按十分之一秒计算，避免 59.97 进位成 "00:60.0"） */
const formatLyricTime = (seconds: number) => {
  const tenths = Math.round((Number.isFinite(seconds) && seconds > 0 ? seconds : 0) * 10)
  const minutes = Math.floor(tenths / 600)
  const secs = (tenths - minutes * 600) / 10
  return `${String(minutes).padStart(2, '0')}:${secs < 10 ? '0' : ''}${secs.toFixed(1)}`
}

/** 解析时间轴 JSON：结构非法返回 null（弹窗展示空态提示） */
const parseTimelineJson = (raw: string) => {
  try {
    const data = JSON.parse(raw)
    return data && Array.isArray(data.lines) ? data : null
  } catch {
    return null
  }
}

const detailDialogVisible = ref(false)
const detailRecord = ref<any>(null)
/** 曲目详情抽屉当前 tab（风格描述/歌词/信息，信息含音频与生成参数），每次打开重置回风格描述 */
const detailTab = ref('prompt')

/** 详情歌词 tab 的对齐时间轴视图状态（与原歌词预览抽屉同一套展示、状态独立互不干扰） */
const detailTimeline = ref<any>(null)
const detailTimelineLoading = ref(false)
const detailViewMode = ref<'aligned' | 'raw'>('aligned')
const detailMatchedCount = computed(() =>
  (detailTimeline.value?.lines || []).filter((line: any) => line.matched).length)

/** 打开详情抽屉：默认风格描述 tab；已对齐曲目加载对齐时间轴（优先行内自带，列表接口不携带时间轴时请求详情接口） */
const applyDetailRecord = async (record: any) => {
  detailRecord.value = record
  detailTab.value = 'prompt'
  detailViewMode.value = 'aligned'
  detailTimeline.value = null
  detailDialogVisible.value = true
  if (!record?.lyricsAligned) return
  const raw = typeof record.lyricsTimeline === 'string' ? record.lyricsTimeline : ''
  if (raw) {
    detailTimeline.value = parseTimelineJson(raw)
    return
  }
  detailTimelineLoading.value = true
  try {
    const res: any = await musicHistoryDetail(String(record.id))
    const timeline = typeof res?.data?.lyricsTimeline === 'string' ? res.data.lyricsTimeline : ''
    if (timeline) detailTimeline.value = parseTimelineJson(timeline)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    detailTimelineLoading.value = false
  }
}

const openDetail = (record: any) => {
  void applyDetailRecord(record)
}

const route = useRoute()
const router = useRouter()

/** 播放器点击歌名跳转携带 ?detail=<id>：按需拉取记录并打开详情抽屉；消费后移除参数，避免返回/刷新时重复打开。 */
watch(() => route.query.detail, async (detail) => {
  const id = Array.isArray(detail) ? detail[0] : detail
  if (!id) return
  void router.replace({ query: { ...route.query, detail: undefined } })
  try {
    const res: any = await musicHistoryDetail(String(id))
    if (res?.data) {
      void applyDetailRecord(res.data)
    }
  } catch {
    // 请求拦截器已提示错误
  }
}, { immediate: true })

/** 再次生成：用该记录的参数回填表单并回显原种子（同种子会生成完全相同的音频，便于复现）；打开生成配置抽屉，不自动提交，由用户调整后点击「开始生成」。 */
const regenerate = (record: any) => {
  name.value = record.name || ''
  style.value = record.style || ''
  genTheme.value = record.theme || ''
  genMood.value = record.mood || ''
  prompt.value = record.prompt || ''
  lyrics.value = record.lyrics || ''
  durationSec.value = record.durationSec || BUILTIN_DEFAULTS.durationSec
  steps.value = record.steps || BUILTIN_DEFAULTS.steps
  samplerMode.value = record.samplerMode || BUILTIN_DEFAULTS.samplerMode
  loopDepth.value = record.loopDepth || BUILTIN_DEFAULTS.loopDepth
  language.value = record.language || BUILTIN_DEFAULTS.language
  // 回显该记录的原始种子；记录无种子时回退随机
  seed.value = record.seed ?? randomSeed()
  configDrawerVisible.value = true
}

const assistLoading = ref<'name' | 'description' | 'lyrics' | 'duration' | null>(null)

/** AI 辅助生成：复用项目聊天模型，结合当前表单上下文（名称/描述/歌词）生成目标字段 */
const assist = async (type: 'name' | 'description' | 'lyrics') => {
  if (assistLoading.value) return
  assistLoading.value = type
  try {
    const res: any = await musicAssist({
      type,
      name: name.value.trim() || undefined,
      style: style.value.trim() || undefined,
      prompt: prompt.value.trim() || undefined,
      lyrics: lyrics.value || undefined,
      chatModelId: selectedChatModelId.value || undefined
    })
    const content = String(res?.data ?? '').trim()
    if (!content) {
      ElMessage.warning('AI 未返回内容，请重试')
      return
    }
    if (type === 'name') name.value = content
    else if (type === 'description') prompt.value = content
    else lyrics.value = content
    ElMessage.success('AI 生成完成')
  } catch {
    // 请求拦截器已提示错误
  } finally {
    assistLoading.value = null
  }
}

/** AI 单独推荐时长：独立接口按当前上下文（风格描述/名称/歌词）推荐秒数，钳制到表单允许范围后回填 */
const assistDuration = async () => {
  if (assistLoading.value) return
  assistLoading.value = 'duration'
  try {
    const res: any = await musicAssistDuration({
      name: name.value.trim() || undefined,
      prompt: prompt.value.trim() || undefined,
      lyrics: lyrics.value || undefined,
      chatModelId: selectedChatModelId.value || undefined
    })
    const seconds = Number(res?.data)
    if (!Number.isFinite(seconds) || seconds <= 0) {
      ElMessage.warning('AI 未返回有效时长，请重试')
      return
    }
    durationSec.value = Math.max(Math.round(seconds), 1)
    ElMessage.success(`AI 推荐时长：${durationSec.value} 秒`)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    assistLoading.value = null
  }
}

const assistAllLoading = ref(false)
const assistAllDialogVisible = ref(false)
/** 一键生成可选的音乐风格（按大类分组）：值即风格名，随请求传给后端 AI 创作 */
const MUSIC_STYLE_GROUPS: Array<{ label: string; styles: string[] }> = [
  { label: '流行/都市', styles: ['流行 Pop', '说唱 Rap', '嘻哈 Hip-Hop', 'R&B', '灵魂乐 Soul', '放克 Funk'] },
  { label: '摇滚', styles: ['摇滚 Rock', '朋克 Punk', '金属 Metal'] },
  { label: '电子', styles: ['电子 Electronic', '舞曲 Dance/EDM', '氛围 Ambient', '新世纪 New Age'] },
  { label: '爵士/蓝调', styles: ['爵士 Jazz', '蓝调 Blues'] },
  { label: '古典/严肃', styles: ['古典 Classical', '歌剧 Opera'] },
  { label: '民谣/乡村', styles: ['民谣 Folk', '乡村 Country'] },
  { label: '世界音乐', styles: ['雷鬼 Reggae', '拉丁 Latin', '波萨诺瓦 Bossa Nova', '探戈 Tango'] },
  { label: '中国风', styles: ['古风 Chinese ancient style', '国风 Chinese style', '民族 Chinese ethnic folk', '戏曲 Chinese opera'] },
  { label: '功能/其他', styles: ['轻音乐 Easy Listening', '影视游戏原声 Soundtrack', '儿童 Children'] }
]
/** 一键生成歌曲主题选项（主题=歌曲写什么，风格=怎么写；均可留空，由描述决定） */
const MUSIC_THEME_GROUPS: Array<{ label: string; styles: string[] }> = [
  { label: '情感', styles: ['爱情', '失恋', '暗恋', '表白', '亲情', '友情', '思念'] },
  { label: '青春成长', styles: ['青春', '校园', '毕业', '梦想', '励志', '坚持', '成长'] },
  { label: '生活', styles: ['家乡', '童年', '旅行', '日常', '节日', '美食', '宠物'] },
  { label: '自然意境', styles: ['自然', '季节', '雨天', '雪夜', '山海', '星空', '田园'] },
  { label: '人文家国', styles: ['家国', '人生', '时间', '江湖', '神话传说', '诗意', '祝福'] }
]
/** 一键生成歌曲情绪选项（情绪=歌曲的情感色彩；可留空，由主题/风格/描述决定） */
const MUSIC_MOOD_GROUPS: Array<{ label: string; styles: string[] }> = [
  { label: '积极明快', styles: ['欢快', '轻快', '希望', '浪漫', '温暖', '治愈'] },
  { label: '平静舒缓', styles: ['平静', '舒缓', '空灵', '慵懒', '安宁', '温柔'] },
  { label: '忧郁内省', styles: ['忧郁', '怀旧', '惆怅', '遗憾', '孤独', '失落'] },
  { label: '激烈澎湃', styles: ['激情', '热血', '史诗', '燃', '暗黑', '叛逆'] }
]
/** 一键生成主导乐器选项（乐器=歌曲的核心配器，可多选；可留空，由风格/描述决定）：7 族系 58 件 */
const MUSIC_INSTRUMENT_GROUPS: Array<{ label: string; styles: string[] }> = [
  { label: '键盘', styles: ['钢琴', '电钢琴', '合成器', '管风琴', '羽管键琴', '电键盘'] },
  { label: '弹拨弦乐', styles: ['木吉他', '古典吉他', '电吉他', '尤克里里', '竖琴', '贝斯', '班卓琴', '曼陀林'] },
  { label: '拉弦弦乐', styles: ['小提琴', '中提琴', '大提琴', '低音提琴', '二胡', '板胡', '京胡'] },
  { label: '管乐', styles: ['长笛', '萨克斯', '单簧管', '双簧管', '巴松', '小号', '长号', '圆号', '口琴'] },
  { label: '中国民族乐器', styles: ['古筝', '琵琶', '古琴', '阮', '月琴', '三弦', '箜篌', '扬琴', '笛子', '箫', '笙', '埙', '葫芦丝', '唢呐'] },
  { label: '打击与其他', styles: ['架子鼓', '定音鼓', '箱鼓', '手碟', '邦戈鼓', '铃鼓', '卡林巴', '手风琴'] },
  { label: '世界乐器', styles: ['西塔琴', '日本筝', '三味线', '风笛', '乌德琴', '非洲鼓'] }
]
const assistAllTheme = ref('')
const assistAllMood = ref('')
/** 主导乐器（多选）：提交时以「、」连接为字符串传给 AI */
const assistAllInstrument = ref<string[]>([])
/** 乐器选择弹窗：暂存编辑（打开时复制当前选择），「确定」应用、「取消」丢弃 */
const instrumentDialogVisible = ref(false)
const instrumentDraft = ref<string[]>([])
/** 乐器弹窗当前编辑的表单：'assistAll'=AI 一键生成，'autoGen'=自动生成任务表单 */
const instrumentTarget = ref<'assistAll' | 'autoGen'>('assistAll')

const openInstrumentDialog = (target: 'assistAll' | 'autoGen' = 'assistAll') => {
  instrumentTarget.value = target
  instrumentDraft.value = [...(target === 'autoGen' ? autoGenForm.value.instruments : assistAllInstrument.value)]
  instrumentDialogVisible.value = true
}

const toggleInstrumentDraft = (name: string) => {
  const idx = instrumentDraft.value.indexOf(name)
  if (idx >= 0) instrumentDraft.value.splice(idx, 1)
  else instrumentDraft.value.push(name)
}

const confirmInstrumentSelection = () => {
  if (instrumentTarget.value === 'autoGen') autoGenForm.value.instruments = [...instrumentDraft.value]
  else assistAllInstrument.value = [...instrumentDraft.value]
  instrumentDialogVisible.value = false
}

/** 从 chip 列表移除一件乐器：目标由调用方显式传入（chip 关闭不经过弹窗，不能依赖 instrumentTarget） */
const removeInstrument = (name: string, target: 'assistAll' | 'autoGen' = 'assistAll') => {
  const list = target === 'autoGen' ? autoGenForm.value.instruments : assistAllInstrument.value
  const idx = list.indexOf(name)
  if (idx >= 0) list.splice(idx, 1)
}
const assistAllStyle = ref('')
const assistAllPrompt = ref('')
const assistAllResult = ref<{
  name?: string
  description?: string
  lyrics?: string
  /** AI 推荐的歌曲时长（秒），应用到表单时回填时长输入框 */
  durationSec?: number
} | null>(null)

/** 一键生成解析结果：选定「随机」时在请求时解析为实际值，应用到表单与随生成记录保存的均为实际值 */
const assistAllResolved = ref({ theme: '', mood: '', style: '' })

/** 解析「随机」哨兵：从对应选项池随机挑选一个实际值（与后端 MusicCreativeOptions.resolveRandom 口径一致）；非哨兵值原样返回 */
const resolveCreativeOption = (value: string, groups: Array<{ label: string; styles: string[] }>) => {
  if (value !== CREATIVE_RANDOM) return value
  const pool = groups.flatMap(group => group.styles)
  return pool[Math.floor(Math.random() * pool.length)] || ''
}

/** 歌词字数：剥离段落标记与空白（与后端时长估算口径一致），结果面板标签展示 */
const lyricsCharCount = computed(() => {
  const lyrics = assistAllResult.value?.lyrics || ''
  return lyrics.replace(/\[[^\]]*\]/g, '').replace(/\s/g, '').length
})

/** 打开一键生成弹窗：重置内部内容（清空风格、描述输入与上次生成结果），AI 模型沿用当前选择 */
const openAssistAll = () => {
  assistAllTheme.value = ''
  assistAllMood.value = ''
  assistAllInstrument.value = []
  assistAllStyle.value = ''
  assistAllPrompt.value = ''
  assistAllResult.value = null
  assistAllResolved.value = { theme: '', mood: '', style: '' }
  assistAllDialogVisible.value = true
}

/** 弹窗内生成：单次 AI 调用同时产出名称/描述/歌词，结果展示在弹窗中（不直接改表单） */
const runAssistAll = async () => {
  const theme = assistAllTheme.value.trim()
  const mood = assistAllMood.value.trim()
  const instruments = assistAllInstrument.value
  const style = assistAllStyle.value.trim()
  const desc = assistAllPrompt.value.trim()
  if (!theme && !mood && !instruments.length && !style && !desc) {
    ElMessage.warning('请先选择主题/情绪/乐器/风格或输入风格描述')
    return
  }
  if (assistAllLoading.value) return
  assistAllLoading.value = true
  try {
    // 「随机」选项在请求时解析为实际值：AI 围绕实际值创作，应用到表单/随生成记录保存的也是实际值
    const resolvedTheme = resolveCreativeOption(theme, MUSIC_THEME_GROUPS)
    const resolvedMood = resolveCreativeOption(mood, MUSIC_MOOD_GROUPS)
    const resolvedStyle = resolveCreativeOption(style, MUSIC_STYLE_GROUPS)
    assistAllResolved.value = { theme: resolvedTheme, mood: resolvedMood, style: resolvedStyle }
    const res: any = await musicAssistAll({
      name: name.value.trim() || undefined,
      theme: resolvedTheme || undefined,
      mood: resolvedMood || undefined,
      instrument: instruments.length ? instruments.join('、') : undefined,
      style: resolvedStyle || undefined,
      prompt: desc || undefined,
      lyrics: lyrics.value || undefined,
      chatModelId: selectedChatModelId.value || undefined
    })
    const data = res?.data
    if (!data || (!data.name && !data.description && !data.lyrics)) {
      ElMessage.warning('AI 未返回内容，请重试')
      return
    }
    assistAllResult.value = data
  } catch {
    // 请求拦截器已提示错误
  } finally {
    assistAllLoading.value = false
  }
}

/** 将弹窗生成结果应用到表单名称/时长/描述/歌词 */
const applyAssistAll = () => {
  const data = assistAllResult.value
  if (!data) return
  if (data.description) prompt.value = data.description
  if (data.name) name.value = data.name
  if (data.lyrics) lyrics.value = data.lyrics
  // 风格/主题/情绪由一键生成回填：弹窗选定（「随机」已解析）的实际值随生成保存进记录（未选时保持表单现值）
  const resolved = assistAllResolved.value
  if (resolved.style) style.value = resolved.style
  if (resolved.theme) genTheme.value = resolved.theme
  if (resolved.mood) genMood.value = resolved.mood
  // 时长仅在 AI 返回合法值时覆盖（后端仅保证 1 秒下限，时长不设上限）
  if (data.durationSec && data.durationSec > 0) durationSec.value = data.durationSec
  assistAllDialogVisible.value = false
  ElMessage.success('已应用到表单')
}

/**
 * 生成任务完成后交给播放器：当前已有歌曲在播放时，把新生成的歌曲加入播放列表（不打断当前播放）；
 * 当前没有播放时，直接播放新生成的歌曲（播放即会自动加入播放列表）。
 */
const handleGeneratedTrack = (record: any) => {
  if (musicPlayerStore.isPlaying) {
    musicPlayerStore.addToPlaylist(record)
    return
  }
  musicPlayerStore.play(record)
}

/** 加载启用的协议档案：生成表单下拉选项；默认选中默认模型（无默认时第一个），已选项被删除/停用时同样回退 */
const loadProtocols = async () => {
  try {
    const res: any = await musicProtocols()
    protocolOptions.value = (res?.data || [])
      .filter((p: any) => p.enabled)
      .map((p: any) => ({
        id: Number(p.id),
        name: p.name,
        apiStyle: p.apiStyle || 'acestep15',
        defaultModel: !!p.defaultModel,
        params: {
          defaultDurationSec: p.defaultDurationSec ?? null,
          maxDurationSec: p.maxDurationSec ?? null,
          minDurationSec: p.minDurationSec ?? null,
          defaultSteps: p.defaultSteps ?? null,
          defaultSamplerMode: p.defaultSamplerMode ?? null,
          defaultLoopDepth: p.defaultLoopDepth ?? null,
          defaultLanguage: p.defaultLanguage ?? null
        }
      }))
    if (selectedProtocolId.value == null
        || !protocolOptions.value.some((p) => p.id === selectedProtocolId.value)) {
      selectedProtocolId.value = preferredProtocolId()
      // 重新选中模型后同步其生成参数，保证「参数始终跟随所选模型」
      applyProtocolParams()
    }
  } catch {
    // 请求拦截器已提示错误
  }
}

const generate = async () => {
  if (!prompt.value.trim()) {
    ElMessage.warning('请输入音乐风格描述')
    return
  }
  if (selectedProtocolId.value == null) {
    ElMessage.warning('没有可用的接口协议，请先在接口配置中添加')
    return
  }
  // 提交生成请求后立即关闭抽屉：后端异步生成、请求即时返回，可连续提交多个任务排队；完成状态由轮询跟踪
  configDrawerVisible.value = false
  page.value = 1
  try {
    const res: any = await musicGenerate({
      name: name.value.trim() || undefined,
      style: style.value.trim() || undefined,
      theme: genTheme.value.trim() || undefined,
      mood: genMood.value.trim() || undefined,
      prompt: prompt.value.trim(),
      lyrics: lyrics.value || undefined,
      durationSec: durationSec.value,
      seed: seed.value,
      steps: steps.value,
      samplerMode: samplerMode.value.trim() || undefined,
      loopDepth: loopDepth.value,
      language: language.value.trim() || undefined,
      protocolId: selectedProtocolId.value
    })
    // 后端即时返回「排队中」记录：刷新列表显示条目，并加入轮询跟踪直至完成/失败
    await loadData()
    if (res?.data?.id != null) {
      trackRecord(res.data)
    }
  } catch {
    // 请求拦截器已提示错误（提交阶段失败）；重新打开抽屉并保留已填配置，便于用户修正后直接重试
    configDrawerVisible.value = true
  }
}

let pollingTimer: ReturnType<typeof setInterval> | null = null

/** 进行中的生成任务 ID（含排队）：共享一个轮询定时器，逐个查询直至完成或失败 */
const pendingRecordIds = new Set<string>()

const stopPolling = () => {
  if (pollingTimer) {
    clearInterval(pollingTimer)
    pollingTimer = null
  }
}

/** 是否待完成状态（排队中/生成中）：此类记录不可播放/下载，需轮询跟踪直至完成 */
const isPendingStatus = (status: string) => status === 'QUEUED' || status === 'GENERATING'

/** 状态标签类型与文案（列表状态列与详情抽屉共用口径，颜色区分状态）：QUEUED=灰、GENERATING=橙、COMPLETED=绿 */
const statusTagType = (status: string): 'info' | 'warning' | 'success' =>
  status === 'QUEUED' ? 'info' : status === 'GENERATING' ? 'warning' : 'success'
const statusLabel = (status: string) =>
  status === 'QUEUED' ? '排队中' : status === 'GENERATING' ? '生成中' : '已完成'

/** 列表歌名按状态着色（不设状态列，标题颜色区分）：QUEUED=灰、GENERATING=橙、COMPLETED=主题色（不加修饰类） */
const statusNameClass = (status: string) =>
  status === 'QUEUED' ? 'song-name-queued' : status === 'GENERATING' ? 'song-name-generating' : ''

/** 批量完成提示文案：单首为「《名称》+动作」，多首为「N 首歌曲动作：《A》《B》等」（名称截断 3 个）——多首同时完成时只弹一条，避免消息堆叠 */
const formatBatchDone = (action: string, names: any[]) => {
  const labels = names.map((n) => (n && String(n).trim() ? `《${String(n).trim()}》` : '《未命名》'))
  if (!labels.length) return action
  if (labels.length === 1) return `${labels[0]}${action}`
  const shown = labels.slice(0, 3).join('')
  return `${labels.length} 首歌曲${action}：${shown}${labels.length > 3 ? ' 等' : ''}`
}

/** 轮询在途标记：后端繁忙时详情请求可能慢于轮询间隔，上一轮未返回则跳过本轮，
 *  避免两轮快照重叠把同一条记录重复处理（重复弹「生成完成」） */
let pollPendingInFlight = false

const pollPendingRecords = async () => {
  if (pollPendingInFlight) return
  pollPendingInFlight = true
  const completed: any[] = []
  try {
    await Promise.all([...pendingRecordIds].map(async (id) => {
      try {
        const res: any = await musicHistoryDetail(id)
        // 请求返回后复查记录是否仍在跟踪：已被其它轮次处理过则跳过，确保每条记录只完成提示一次
        if (!pendingRecordIds.has(id)) return
        const data = res?.data
        if (data && !isPendingStatus(data.status)) {
          pendingRecordIds.delete(id)
          completed.push(data)
          handleGeneratedTrack(data)
        }
      } catch (e: any) {
        if (!pendingRecordIds.has(id)) return
        // 仅当记录已不存在时结束（生成失败被清理或用户取消）；网络抖动等临时错误继续轮询
        if (String(e?.message || '').includes('不存在')) {
          pendingRecordIds.delete(id)
          ElMessage.warning('生成任务已结束（失败或已取消）')
          void loadData()
        }
      }
    }))
  } finally {
    pollPendingInFlight = false
  }
  // 同一轮轮询内的完成聚合提示：多首同时完成只弹一条汇总
  if (completed.length) {
    ElMessage.success(formatBatchDone('生成完成', completed.map((r) => r.name)))
    void loadData()
  }
  if (pendingRecordIds.size === 0) {
    stopPolling()
  }
}

/**
 * 跟踪一个生成任务（会话内提交与页面刷新后回显共用）：加入待处理集合并启动共享轮询；
 * 记录完成时展示结果并交给播放器，记录已不存在（生成失败被清理或用户取消）时结束跟踪。
 */
const trackRecord = (record: any) => {
  const id = String(record.id)
  if (pendingRecordIds.has(id)) return
  pendingRecordIds.add(id)
  // 用户提交/新跟踪的记录纳入已知最大 ID，避免新增轮询把己方记录重复提示为「新增」
  const numId = Number(record.id)
  if (numId > lastSeenMaxId.value) lastSeenMaxId.value = numId
  if (!pollingTimer) {
    pollingTimer = setInterval(() => {
      void pollPendingRecords()
    }, 5000)
  }
}

let newRecordTimer: ReturnType<typeof setInterval> | null = null

const stopNewRecordPolling = () => {
  if (newRecordTimer) {
    clearInterval(newRecordTimer)
    newRecordTimer = null
  }
}

/**
 * 定时轮询新增：查询无筛选的最新记录（ID 倒序），发现大于已知最大 ID 的记录即后端自动生成任务等新增的歌曲——
 * 提示并刷新列表，其中仍排队/生成中的加入轮询跟踪直至完成。首次成功拉取只建立基线不提示
 * （避免初始列表加载失败、基线缺失时把存量记录误报为新增）。
 */
const checkNewRecords = async () => {
  try {
    const res: any = await musicHistoryPage({ page: 1, pageSize: size.value })
    const records: any[] = res?.data?.records || []
    if (!records.length) {
      if (!recordsBaselineSet.value) {
        lastSeenMaxId.value = 0
        recordsBaselineSet.value = true
      }
      return
    }
    const latestMax = Math.max(...records.map((r) => Number(r.id) || 0))
    if (!recordsBaselineSet.value) {
      lastSeenMaxId.value = Math.max(lastSeenMaxId.value, latestMax)
      recordsBaselineSet.value = true
      return
    }
    const prevMax = lastSeenMaxId.value
    const newRecords = records.filter((r) => Number(r.id) > prevMax)
    lastSeenMaxId.value = Math.max(prevMax, latestMax)
    if (!newRecords.length) return
    ElNotification({
      title: '音乐列表有新增歌曲',
      message: `发现 ${newRecords.length} 首新歌曲`,
      type: 'success',
      duration: 5000
    })
    // 仍排队/生成中的新增记录加入轮询跟踪，完成后提示并交给播放器
    newRecords.filter((r) => isPendingStatus(r.status)).forEach((r) => trackRecord(r))
    void loadData()
  } catch {
    // 网络抖动等临时错误静默忽略，下次轮询重试
  }
}

/** 收藏/取消收藏：同步列表行与详情抽屉状态；收藏筛选开启时取消收藏后该曲不再匹配筛选，刷新列表 */
const toggleFavorite = async (record: any) => {
  const next = !record.isFavorite
  try {
    const res: any = await setMusicHistoryFavorite(record.id, next)
    const isFavorite = Number(res?.data?.isFavorite ?? (next ? 1 : 0))
    record.isFavorite = isFavorite
    if (detailRecord.value && String(detailRecord.value.id) === String(record.id)) {
      detailRecord.value.isFavorite = isFavorite
    }
    ElMessage.success(isFavorite ? '已收藏，该曲目不能删除' : '已取消收藏')
    if (!isFavorite && favoriteOnly.value) await loadData()
  } catch {
    // 请求拦截器已提示错误
  }
}

const removeRecord = async (record: any) => {
  // 收藏拦截（后端同样拦截并返回明确原因）：已收藏的曲目禁止删除
  if (record.isFavorite) {
    ElMessage.warning('该曲目已收藏，不能删除，请先取消收藏')
    return
  }
  const ok = await confirm(
    `确定删除歌曲「${record.name || `曲目 #${record.id}`}」（${formatDateTime(record.createTime)}）吗？对应音频文件也会删除。`,
    { danger: true }
  )
  if (!ok) return
  try {
    await deleteMusicHistory(record.id)
    ElMessage.success('已删除')
    // 播放器状态清理：从播放列表移除；若删除的是正在播放的曲目则自动切下一首（没有下一首则清空状态）
    musicPlayerStore.handleTracksDeleted([record.id])
    // 被删记录若仍在生成跟踪中，结束其轮询，避免「生成任务已结束」误报（与批量删除一致）
    if (pendingRecordIds.delete(String(record.id)) && !pendingRecordIds.size) stopPolling()
    if (list.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await loadData()
  } catch {
    // 请求拦截器已提示错误
  }
}

const selectedRows = ref<any[]>([])

const handleSelectionChange = (rows: any[]) => {
  selectedRows.value = rows
}

/** 批量删除：确认 → 调批量接口（后端整批预校验，任一无权/不存在则整批失败）→
 *  清理播放器关联状态与被删任务的轮询跟踪 → 刷新列表（当前页被删空且非首页时回退一页）。 */
const handleBatchDelete = async () => {
  if (!selectedRows.value.length) return
  // 确认提示列出选中歌曲名称（超过 10 首截断，避免提示过长）
  const names = selectedRows.value.map(row => row.name || `曲目 #${row.id}`)
  const nameText = names.length > 10 ? `${names.slice(0, 10).join('、')} 等` : names.join('、')
  const ok = await confirm(
    `确定删除选中的 ${selectedRows.value.length} 条生成记录吗？\n${nameText}\n对应音频与歌词文件也会删除。`,
    { title: '批量删除', danger: true }
  )
  if (!ok) return
  loading.value = true
  try {
    const ids = selectedRows.value.map(row => row.id)
    const res: any = await deleteMusicHistoryBatch(ids)
    ElMessage.success(`已删除 ${res?.data ?? ids.length} 条记录`)
    // 播放器状态清理：批量从播放列表移除；若正在播放的曲目被删则自动切下一首（没有下一首则清空状态）
    musicPlayerStore.handleTracksDeleted(ids)
    // 被删记录若仍在生成跟踪中，结束其轮询，避免「生成任务已结束」误报
    for (const id of ids) {
      pendingRecordIds.delete(String(id))
    }
    if (!pendingRecordIds.size) stopPolling()
    selectedRows.value = []
    if (list.value.length <= ids.length && page.value > 1) {
      page.value -= 1
    }
    await loadData()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    loading.value = false
  }
}

/** 历史行「更多」下拉菜单命令分发。 */
/* 歌词对齐（异步任务）：引擎选择弹窗（默认接口配置所选引擎，可按次切换）后提交（接口即返回，alignStatus=ALIGNING），
 * 轮询详情接口跟踪至终态（ALIGNED 成功提示并刷新播放器缓存 / FAILED 提示原因）。
 * 多曲目可并行对齐、各自轮询；页面卸载时清理定时器（后台任务不受影响，刷新/翻页后恢复轮询） */
const aligningId = ref<string | null>(null)
/** 歌词对齐引擎选择弹窗：显隐、目标记录、本次所选引擎 */
const alignDialogVisible = ref(false)
const alignDialogRecord = ref<any>(null)
const alignEngineChoice = ref('whisperx')
/** 默认对齐引擎（接口配置所选引擎，页面加载时拉取；拉取失败回退 whisperx） */
const defaultAlignEngine = ref('whisperx')
const loadDefaultAlignEngine = async () => {
  try {
    const res: any = await musicAlignDefaultEngine()
    defaultAlignEngine.value = res?.data === 'stars' ? 'stars' : 'whisperx'
  } catch {
    // 拉取失败保持 whisperx 默认（后端提交时仍会校验引擎配置可用性）
  }
}
const alignPollTimers = new Map<string, number>()
const ALIGN_POLL_INTERVAL_MS = 3000

const stopAlignPolling = (id: string) => {
  const timer = alignPollTimers.get(id)
  if (timer !== undefined) {
    window.clearInterval(timer)
    alignPollTimers.delete(id)
  }
}

/** 对齐完成提示聚合：对齐任务在 STARS 端串行处理、每首各自独立轮询（3 秒间隔）、无自然批次——
 *  即使服务端几乎同时完成，前端检测也会因轮询间隔错开，短窗口会把同一批拆成多条。
 *  改为「收尾式聚合」：仍有对齐轮询在进行（其他曲目未完成）就暂缓，待全部对齐结束后合并为一条提示；
 *  兜底：暂缓超过上限仍照常弹出，避免对齐任务久拖时长时间静默 */
const alignDoneNames: string[] = []
let alignNotifyTimer: ReturnType<typeof setTimeout> | null = null
let alignNotifyWaitSince = 0
const ALIGN_NOTIFY_MAX_WAIT_MS = 30_000
const flushAlignDoneNotify = () => {
  if (alignNotifyTimer) {
    clearTimeout(alignNotifyTimer)
    alignNotifyTimer = null
  }
  const names = alignDoneNames.splice(0)
  if (names.length) ElMessage.success(formatBatchDone('歌词时间轴对齐完成', names))
}
const queueAlignDoneNotify = (name: any) => {
  alignDoneNames.push(name)
  if (alignNotifyTimer) return
  alignNotifyWaitSince = Date.now()
  const schedule = () => {
    // 还有其他曲目在对齐（轮询定时器仍在）：每秒复查，等其完成并入同一条提示
    if (alignPollTimers.size > 0 && Date.now() - alignNotifyWaitSince < ALIGN_NOTIFY_MAX_WAIT_MS) {
      alignNotifyTimer = setTimeout(schedule, 1000)
      return
    }
    flushAlignDoneNotify()
  }
  schedule()
}

/** 轮询单曲目对齐状态：同步列表行与歌词弹窗状态；终态时停止轮询并提示 */
const pollAlignStatus = (id: string) => {
  if (alignPollTimers.has(id)) return
  let failures = 0
  const timer = window.setInterval(async () => {
    let data: any
    try {
      const res: any = await musicHistoryDetail(id)
      data = res?.data
    } catch {
      // 网络抖动或记录已删除：连续 3 次失败后停止，避免无效轮询
      failures += 1
      if (failures >= 3) stopAlignPolling(id)
      return
    }
    failures = 0
    if (!data) return
    const patch = {
      alignStatus: data.alignStatus || '',
      lyricsAligned: data.lyricsAligned,
      lyricsTimeline: data.lyricsTimeline
    }
    const row = list.value.find(item => String(item.id) === id)
    if (row) Object.assign(row, patch)
    if (data.alignStatus === 'ALIGNED') {
      stopAlignPolling(id)
      musicPlayerStore.invalidateLyrics(id)
      queueAlignDoneNotify(data.name)
    } else if (data.alignStatus === 'FAILED') {
      stopAlignPolling(id)
      ElMessage.error(`歌词对齐失败：${data.alignError || '未知原因'}`)
    }
  }, ALIGN_POLL_INTERVAL_MS)
  alignPollTimers.set(id, timer)
}

/** 列表中对齐中的曲目恢复轮询（翻页/刷新/挂载后继续跟踪，后台任务不受页面切换影响） */
const resumeAlignPolling = () => {
  for (const item of list.value) {
    if (item.alignStatus === 'ALIGNING') {
      pollAlignStatus(String(item.id))
    }
  }
}

/** 打开歌词对齐弹窗：引擎默认接口配置所选引擎，本次对齐可切换 */
const openAlignDialog = (record: any) => {
  if (aligningId.value || record.alignStatus === 'ALIGNING') return
  alignDialogRecord.value = record
  alignEngineChoice.value = defaultAlignEngine.value
  alignDialogVisible.value = true
}

/** 确认对齐：按弹窗所选引擎提交对齐任务（接口即返回），轮询详情接口跟踪至终态 */
const confirmAlign = async () => {
  const record = alignDialogRecord.value
  if (!record) return
  const id = String(record.id)
  if (aligningId.value || record.alignStatus === 'ALIGNING') return
  alignDialogVisible.value = false
  aligningId.value = id
  try {
    const response: any = await alignMusicLyrics(id, alignEngineChoice.value)
    const data = response?.data
    if (data && typeof data === 'object') {
      Object.assign(record, {
        alignStatus: data.alignStatus || 'ALIGNING',
        lyricsAligned: data.lyricsAligned,
        lyricsTimeline: data.lyricsTimeline
      })
    } else {
      record.alignStatus = 'ALIGNING'
    }
    pollAlignStatus(id)
    ElMessage.info('歌词对齐任务已提交，完成后自动提示')
  } catch {
    // 请求拦截器已提示错误
  } finally {
    aligningId.value = null
    alignDialogRecord.value = null
  }
}

const handleRowCommand = (command: string, record: any) => {
  if (command === 'download') {
    downloadRecord(record)
  } else if (command === 'align') {
    openAlignDialog(record)
  } else if (command === 'add-playlist') {
    musicPlayerStore.addToPlaylist(record)
  } else if (command === 'copy') {
    void copyRecordInfo(record)
  } else if (command === 'edit') {
    openEditRecord(record)
  } else if (command === 'rename') {
    renameRecord(record)
  } else if (command === 'delete') {
    removeRecord(record)
  }
}

/** 编辑音乐信息表单状态：抽屉保存时提交完整可编辑字段（名称/主题/情绪/风格/描述/歌词） */
const editDrawerVisible = ref(false)
const editSaving = ref(false)
const editRecord = ref<any>(null)
const editForm = ref({
  name: '',
  theme: '',
  mood: '',
  style: '',
  prompt: '',
  lyrics: ''
})

const openEditRecord = (record: any) => {
  if (isPendingStatus(record.status)) {
    ElMessage.warning('生成中的记录暂不支持编辑，请等待生成完成')
    return
  }
  editRecord.value = record
  editForm.value = {
    name: record.name || '',
    theme: record.theme || '',
    mood: record.mood || '',
    style: record.style || '',
    prompt: record.prompt || '',
    lyrics: record.lyrics || ''
  }
  editDrawerVisible.value = true
}

/** 保存音乐信息：成功后同步列表行、详情/歌词弹窗与当前播放曲目的元数据，并刷新列表以符合当前搜索筛选 */
const saveEditRecord = async () => {
  if (editSaving.value) return
  const payload = {
    name: editForm.value.name.trim(),
    theme: editForm.value.theme.trim(),
    mood: editForm.value.mood.trim(),
    style: editForm.value.style.trim(),
    prompt: editForm.value.prompt.trim(),
    lyrics: editForm.value.lyrics
  }
  if (!payload.name) {
    ElMessage.warning('请输入名称')
    return
  }
  if (!payload.prompt) {
    ElMessage.warning('请输入音乐风格描述')
    return
  }
  editSaving.value = true
  try {
    const res: any = await updateMusicHistory(String(editRecord.value.id), payload)
    const updated = res?.data
    if (!updated) return
    const record = editRecord.value
    Object.assign(record, updated)
    if (detailRecord.value && String(detailRecord.value.id) === String(updated.id)) {
      Object.assign(detailRecord.value, updated)
    }
    const playerTrack = musicPlayerStore.currentTrack
    if (playerTrack && String(playerTrack.id) === String(updated.id)) {
      Object.assign(playerTrack, {
        name: updated.name,
        theme: updated.theme,
        mood: updated.mood,
        style: updated.style
      })
    }
    editDrawerVisible.value = false
    ElMessage.success('音乐信息已更新')
    await loadData()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    editSaving.value = false
  }
}

/** 重命名历史记录：沿用对话列表的命名交互（ElMessageBox.prompt）。 */
const renameRecord = async (record: any) => {
  let newName: string
  try {
    const result = await ElMessageBox.prompt('请输入新的名称', '重命名', {
      inputValue: record.name || '',
      inputPlaceholder: '记录名称',
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValidator: value => {
        if (!value?.trim()) return '名称不能为空'
        return value.trim().length <= 128 || '名称不能超过 128 个字符'
      }
    })
    newName = result.value.trim()
  } catch {
    return
  }
  if (!newName || newName === record.name) return
  try {
    const res: any = await renameMusicHistory(record.id, newName)
    if (!res) return
    record.name = res.data
    const playerTrack = musicPlayerStore.currentTrack
    if (playerTrack && playerTrack.id === record.id) {
      playerTrack.name = res.data
    }
    ElMessage.success('名称已更新')
  } catch {
    // 请求拦截器已提示错误
  }
}

const formatSize = (bytes: any) => {
  const value = Number(bytes || 0)
  if (value >= 1024 * 1024) return `${(value / 1024 / 1024).toFixed(2)} MB`
  if (value >= 1024) return `${(value / 1024).toFixed(1)} KB`
  return `${value} B`
}

/** 音频时长秒数转「分秒」展示：不足 1 分钟按秒（如 45s），1 分钟及以上按「X分YY秒」（如 3分20秒）；无效值显示「—」 */
const formatDuration = (seconds: any) => {
  const total = Math.round(Number(seconds || 0))
  if (!Number.isFinite(total) || total <= 0) return '—'
  const mins = Math.floor(total / 60)
  const secs = total % 60
  if (mins === 0) return `${secs}s`
  return `${mins}分${String(secs).padStart(2, '0')}秒`
}

/** 曲目详情时长展示：分秒 + 括号保留原秒数（如 3分20秒（200 秒））；不足 1 分钟只显示秒数 */
const formatDurationDetail = (seconds: any) => {
  const total = Math.round(Number(seconds || 0))
  if (!Number.isFinite(total) || total <= 0) return '—'
  if (total < 60) return `${total} 秒`
  return `${formatDuration(total)}（${total} 秒）`
}

/** 格式化生成耗时：不足 1 秒按毫秒、不足 1 分钟按秒、1 分钟及以上按「X 分 Y 秒」；生成中（0）由列模板显示「—」 */
const formatElapsed = (ms: any) => {
  const value = Math.max(0, Math.round(Number(ms || 0)))
  if (value < 1000) return `${value} 毫秒`
  const seconds = value / 1000
  if (seconds < 60) return `${seconds.toFixed(1)} 秒`
  const minutes = Math.floor(seconds / 60)
  return `${minutes} 分 ${Math.round(seconds - minutes * 60)} 秒`
}

/** 语言代码 → 可读名称：列表/详情展示用；未知代码（含自定义输入）原样显示 */
const LANGUAGE_LABELS: Record<string, string> = {
  auto: '自动',
  zh: '中文',
  en: '英语',
  ja: '日语',
  ko: '韩语',
  yue: '粤语'
}
const formatLanguage = (lang?: string | null) => {
  if (!lang || !lang.trim()) return '—'
  const key = lang.trim().toLowerCase()
  return LANGUAGE_LABELS[key] || lang.trim()
}

/* ------------------------------ 音乐自动生成任务 ------------------------------ */
/** 「随机」选项哨兵值：主题/情绪/风格选此项时，任务触发时由后端从对应选项池随机挑选（与后端 MusicCreativeOptions.RANDOM 一致） */
const CREATIVE_RANDOM = '__random__'
/** 创作选项展示：哨兵值显示为「随机」 */
const formatCreativeValue = (v?: string | null) => (!v ? '' : v === CREATIVE_RANDOM ? '随机' : v)
/** 主题/情绪/风格/接口协议存储值 → 表单多选数组（「、」连接的多选/哨兵/空）；数值容错（旧后端 protocolId 按数字返回） */
const parseCreativeSelection = (v?: string | number | null) => {
  if (v == null) return []
  const text = String(v).trim()
  if (!text) return []
  return text === CREATIVE_RANDOM ? [CREATIVE_RANDOM] : text.split('、').filter(Boolean)
}
/** 表单多选数组 → 主题/情绪/风格存储值：空=未设置，哨兵优先（与具体选项互斥），多选「、」连接（与乐器同约定） */
const joinCreativeSelection = (values: string[]) =>
  (!values.length ? '' : values.includes(CREATIVE_RANDOM) ? CREATIVE_RANDOM : values.join('、'))

/* ---- 创作选项选择弹窗（主题/情绪/风格/接口协议）：交互与乐器选择器一致（分组 chips 点选、暂存「确定」才应用） ---- */
/** 当前编辑的字段（autoGenForm 键名）、弹窗显隐与暂存草稿 */
const creativeDialogVisible = ref(false)
const creativeField = ref<'theme' | 'mood' | 'style' | 'protocolId'>('theme')
const creativeDraft = ref<string[]>([])
const CREATIVE_FIELD_LABELS: Record<'theme' | 'mood' | 'style' | 'protocolId', string> = { theme: '歌曲主题', mood: '歌曲情绪', style: '音乐风格', protocolId: '接口协议' }
/** 弹窗选项组：「随机」组 + 当前字段选项（label 展示、value 存储）；接口协议选项来自协议档案列表（value=档案 ID 字符串） */
const creativeGroups = computed(() => {
  const randomGroup = {
    label: '随机',
    options: [{
      label: creativeField.value === 'protocolId' ? '随机（全部协议）' : '随机（完整选项池）',
      value: CREATIVE_RANDOM
    }]
  }
  if (creativeField.value === 'protocolId') {
    return [randomGroup, {
      label: '协议档案',
      options: protocolOptions.value.map((p) => ({
        label: p.name + (p.defaultModel ? '（默认）' : ''),
        value: String(p.id)
      }))
    }]
  }
  const groups = creativeField.value === 'theme' ? MUSIC_THEME_GROUPS
    : creativeField.value === 'mood' ? MUSIC_MOOD_GROUPS
    : MUSIC_STYLE_GROUPS
  return [randomGroup, ...groups.map((g) => ({
    label: g.label,
    options: g.styles.map((s) => ({ label: s, value: s }))
  }))]
})

const openCreativeDialog = (field: 'theme' | 'mood' | 'style' | 'protocolId') => {
  creativeField.value = field
  creativeDraft.value = [...autoGenForm.value[field]]
  creativeDialogVisible.value = true
}

/** chips 点选：「随机」与具体选项互斥（后点者生效）——点「随机」仅保留随机；点具体选项去掉随机后加入 */
const toggleCreativeDraft = (name: string) => {
  const idx = creativeDraft.value.indexOf(name)
  if (idx >= 0) {
    creativeDraft.value.splice(idx, 1)
    return
  }
  creativeDraft.value = name === CREATIVE_RANDOM
    ? [CREATIVE_RANDOM]
    : [...creativeDraft.value.filter((v) => v !== CREATIVE_RANDOM), name]
}

const confirmCreativeSelection = () => {
  autoGenForm.value[creativeField.value] = [...creativeDraft.value]
  creativeDialogVisible.value = false
}

/** picker 盒移除单个选项（与 removeInstrument 同语义） */
const removeCreativeValue = (field: 'theme' | 'mood' | 'style' | 'protocolId', value: string) => {
  const idx = autoGenForm.value[field].indexOf(value)
  if (idx >= 0) autoGenForm.value[field].splice(idx, 1)
}
/** 主题/情绪/风格三维展示：与表头逐位对应，空值显示「—」；全空时回退 fallback（如任务风格描述），仍空则「—」 */
const formatCreativeTrio = (theme?: string | null, mood?: string | null, style?: string | null, fallback?: string | null) => {
  if (!theme && !mood && !style) return fallback || '—'
  return [theme, mood, style].map((v) => formatCreativeValue(v) || '—').join(' / ')
}
/** 自动生成任务抽屉显隐、任务列表与加载态 */
const autoGenDrawerVisible = ref(false)
const autoGenTasks = ref<any[]>([])
const autoGenLoading = ref(false)
/** 新建/编辑弹窗：autoGenEditingId 为 null 表示新建，否则为编辑中的任务 id */
const autoGenFormVisible = ref(false)
const autoGenEditingId = ref<number | null>(null)
const autoGenSaving = ref(false)
const autoGenForm = ref({
  name: '',
  title: '',
  chatModelId: '',
  theme: [] as string[],
  mood: [] as string[],
  style: [] as string[],
  instruments: [] as string[],
  prompt: '',
  lyrics: '',
  /** 歌词模式（预置歌词时生效）：ARRANGE=文字不变、AI 仅编排；REWRITE=文字作参考、AI 生成新内容并编排 */
  lyricsMode: 'ARRANGE',
  durationSec: undefined as number | undefined,
  intervalMin: 60,
  language: 'auto',
  protocolId: [] as string[],
  enabled: true
})

const openAutoGenDrawer = () => {
  autoGenDrawerVisible.value = true
  void loadAutoGenTasks()
}

const loadAutoGenTasks = async () => {
  autoGenLoading.value = true
  try {
    const res: any = await musicAutoGenTasks()
    autoGenTasks.value = Array.isArray(res?.data) ? res.data : []
  } catch {
    // 请求拦截器已提示错误
  } finally {
    autoGenLoading.value = false
  }
}

/** 打开新建/编辑任务表单；asCopy=true 为复制：以新建方式打开（不编辑源任务），预填全部配置、名称加「 副本」后缀，确认后保存 */
const openAutoGenForm = (task?: any, asCopy = false) => {
  autoGenEditingId.value = asCopy ? null : (task?.id ?? null)
  autoGenForm.value = task
    ? {
        name: asCopy
          ? (task.name ? `${String(task.name).trim().slice(0, 125)} 副本` : '')
          : (task.name || ''),
        title: task.title || '',
        chatModelId: task.chatModelId != null ? String(task.chatModelId) : '',
        theme: parseCreativeSelection(task.theme),
        mood: parseCreativeSelection(task.mood),
        style: parseCreativeSelection(task.style),
        instruments: task.instrument ? task.instrument.split('、') : [],
        prompt: task.prompt || '',
        lyrics: task.lyrics || '',
        lyricsMode: task.lyricsMode === 'REWRITE' ? 'REWRITE' : 'ARRANGE',
        durationSec: task.durationSec ?? undefined,
        intervalMin: task.intervalMin ?? 60,
        language: task.language || 'auto',
        protocolId: parseCreativeSelection(task.protocolId),
        enabled: task.enabled !== false
      }
    : {
        name: '',
        title: '',
        chatModelId: '',
        theme: [],
        mood: [],
        style: [],
        instruments: [],
        prompt: '',
        lyrics: '',
        lyricsMode: 'ARRANGE',
        durationSec: undefined,
        intervalMin: 60,
        language: 'auto',
        protocolId: [],
        enabled: true
      }
  autoGenFormVisible.value = true
}

const saveAutoGenTask = async () => {
  const { theme, mood, style, instruments, prompt } = autoGenForm.value
  // 与 AI 一键生成校验一致：主题/情绪/风格/乐器/风格描述至少其一
  if (!theme.length && !mood.length && !style.length && !instruments.length && !prompt.trim()) {
    ElMessage.warning('请选择主题/情绪/乐器/风格或输入风格描述')
    return
  }
  autoGenSaving.value = true
  try {
    const payload = {
      name: autoGenForm.value.name.trim() || undefined,
      title: autoGenForm.value.title.trim() || undefined,
      chatModelId: autoGenForm.value.chatModelId || undefined,
      theme: joinCreativeSelection(theme) || undefined,
      mood: joinCreativeSelection(mood) || undefined,
      style: joinCreativeSelection(style) || undefined,
      instrument: instruments.length ? instruments.join('、') : undefined,
      prompt: prompt.trim() || undefined,
      lyrics: autoGenForm.value.lyrics.trim() || undefined,
      lyricsMode: autoGenForm.value.lyricsMode,
      durationSec: autoGenForm.value.durationSec,
      language: autoGenForm.value.language.trim() || undefined,
      protocolId: joinCreativeSelection(autoGenForm.value.protocolId) || undefined,
      intervalMin: autoGenForm.value.intervalMin ?? 60,
      enabled: autoGenForm.value.enabled
    }
    if (autoGenEditingId.value == null) {
      await createMusicAutoGenTask(payload)
      ElMessage.success('自动生成任务已创建')
    } else {
      await updateMusicAutoGenTask(autoGenEditingId.value, payload)
      ElMessage.success('自动生成任务已更新')
    }
    autoGenFormVisible.value = false
    await loadAutoGenTasks()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    autoGenSaving.value = false
  }
}

const toggleAutoGenTask = async (task: any, enabled: unknown) => {
  const newVal = !!enabled
  const oldVal = task.enabled
  task.enabled = newVal // 乐观更新：接口失败时回滚
  try {
    await toggleMusicAutoGenTask(task.id, newVal)
    ElMessage.success(newVal ? '已启用' : '已停用')
  } catch {
    task.enabled = oldVal
  }
}

/** 立即运行中的任务 id：按钮 loading + 防重复点击 */
const runningTaskId = ref<number | null>(null)
const runAutoGenTaskNow = async (task: any) => {
  if (runningTaskId.value != null) return
  runningTaskId.value = task.id
  try {
    await runMusicAutoGenTaskNow(task.id)
    ElMessage.success('已触发：AI 正在后台创作并生成，结果见运行记录与音乐列表')
    await loadAutoGenTasks()
  } catch {
    // 请求拦截器已提示错误
  } finally {
    runningTaskId.value = null
  }
}

const removeAutoGenTask = async (task: any) => {
  const ok = await confirm(`确定删除自动生成任务「${task.name || '未命名任务'}」吗？`, { danger: true })
  if (!ok) return
  try {
    await deleteMusicAutoGenTask(task.id)
    ElMessage.success('已删除')
    await loadAutoGenTasks()
  } catch {
    // 请求拦截器已提示错误
  }
}

/** 运行记录弹窗：展示某任务每次运行（定时/立即）的全部参数快照与结果（分页） */
const runRecordsVisible = ref(false)
const runRecords = ref<any[]>([])
const runRecordsLoading = ref(false)
const runRecordsTaskId = ref<number | null>(null)
const runRecordsPage = ref(1)
const runRecordsPageSize = ref(15)
const runRecordsTotal = ref(0)

const loadRunRecords = async () => {
  if (runRecordsTaskId.value == null) return
  runRecordsLoading.value = true
  try {
    const res: any = await musicAutoGenTaskRuns(runRecordsTaskId.value, {
      page: runRecordsPage.value,
      pageSize: runRecordsPageSize.value
    })
    const result = res?.data
    runRecords.value = result?.records || []
    runRecordsTotal.value = Number(result?.total || 0)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    runRecordsLoading.value = false
  }
}

const openRunRecords = (task: any) => {
  runRecordsTaskId.value = task.id
  runRecordsPage.value = 1
  runRecords.value = []
  runRecordsTotal.value = 0
  runRecordsVisible.value = true
  void loadRunRecords()
}

/** 运行详情抽屉：单次运行的全部参数快照 */
const runDetailVisible = ref(false)
const runDetail = ref<any>({})

const openRunDetail = (row: any) => {
  runDetail.value = row || {}
  runDetailVisible.value = true
}

/** 运行详情展示：聊天模型 ID → 名称（模型列表查不到时回退显示 ID） */
const chatModelLabel = (id?: string | number | null) => {
  if (id == null) return '系统默认'
  const m = chatModels.value.find((x: any) => Number(x.id) === Number(id))
  return m?.name || `ID ${id}`
}

/** 协议 ID → 名称（运行详情与任务 picker 标签共用；协议列表查不到时回退显示 ID） */
const protocolLabel = (id?: string | number | null) => {
  if (id == null) return '默认协议'
  const p = protocolOptions.value.find((x) => Number(x.id) === Number(id))
  return p?.name || `ID ${id}`
}

/** 任务接口协议 picker 标签：「随机」哨兵显示为随机，协议 ID 显示名称 */
const protocolTagLabel = (v: string) => (v === CREATIVE_RANDOM ? '随机' : protocolLabel(v))

/** 任务操作下拉菜单命令分发（运行记录/复制/删除；编辑已提升为行内按钮） */
const handleAutoGenTaskCommand = (command: string, task: any) => {
  if (command === 'runs') {
    openRunRecords(task)
  } else if (command === 'copy') {
    openAutoGenForm(task, true)
  } else if (command === 'delete') {
    removeAutoGenTask(task)
  }
}

onMounted(async () => {
  await Promise.all([loadData(), loadChatModels(), loadProtocols(), loadDefaultAlignEngine()])
  // 页面刷新回显：跟踪所有生成中/排队的任务（完成后提示、交给播放器并刷新列表）
  list.value.forEach((row: any) => {
    if (isPendingStatus(row.status)) {
      trackRecord(row)
    }
  })
  // 新增轮询：先立即建立基线（不提示），之后每 30 秒检查后端自动生成任务等的新增歌曲
  void checkNewRecords()
  newRecordTimer = setInterval(() => {
    void checkNewRecords()
  }, 30000)
})

onUnmounted(() => {
  stopPolling()
  stopNewRecordPolling()
  // 清理歌词对齐轮询定时器（后台对齐任务不受影响，重新进入页面后恢复轮询）
  alignPollTimers.forEach(timer => window.clearInterval(timer))
  alignPollTimers.clear()
  if (alignNotifyTimer) clearTimeout(alignNotifyTimer)
})
</script>

<style scoped>
.ai-music-page { margin: 16px; }

.form-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

/* 任务表单歌词模式单选组：独占一行（位于歌词输入框下方） */
.lyrics-mode-group { width: 100%; margin-top: 8px; }

/* 历史工具栏左侧筛选组：关键字输入 + 风格下拉（间距放宽，避免挨太近） */
.history-toolbar-filters {
  display: flex;
  align-items: center;
  gap: 16px;
}

.history-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.pagination {
  justify-content: flex-end;
  margin-top: 16px;
}

.action-more-btn {
  margin-left: 8px;
  font-weight: 700;
}

:global(.music-row-operation-menu .el-dropdown-menu__item.is-danger:not(.is-disabled)) {
  color: var(--el-color-danger);
}

:global(.music-row-operation-menu .el-dropdown-menu__item.is-danger:not(.is-disabled):hover) {
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

/* 歌词元信息行（详情歌词 tab 对齐统计行复用） */
.lyrics-dialog-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-bottom: 10px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

/* 详情歌词 tab 操作行：左标题右按钮组（视图切换/复制/下载），按钮组 margin-left:auto 恒靠右 */
.lyrics-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 2px 0 6px;
}

.lyrics-toolbar-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
}

.lyrics-align-meta {
  margin-bottom: 6px;
}

/* 歌曲名称突出显示：主题色 + 加粗 + 大字号，列表中一眼可辨 */
.song-name-cell {
  font-weight: 700;
  font-size: 16px;
  color: var(--el-color-primary);
}
/* 歌名状态颜色（不设状态列，标题颜色区分）：排队中=灰、生成中=橙；已完成保持主题色 */
.song-name-cell.song-name-queued { color: var(--el-text-color-secondary); }
.song-name-cell.song-name-generating { color: var(--el-color-warning); }
/* 收藏星标：列表歌名旁已收藏标记与操作列收藏按钮（未收藏灰、已收藏金色） */
.row-favorite-star {
  color: #f7ba2a;
  margin: 0 4px;
  vertical-align: -2px;
}

.row-favorite-btn {
  color: var(--el-text-color-secondary);
}

.row-favorite-btn.is-active {
  color: #f7ba2a;
}

/* 对齐时间轴区域（详情歌词 tab）：纵向 flex 承载统计行 + 逐行列表 */
.lyrics-align-body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.lyrics-align-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 4px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}

.lyrics-align-line {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 0;
  font-size: 13px;
  line-height: 1.5;
}

.lyrics-align-line.is-interpolated .lyrics-align-text {
  color: var(--el-text-color-secondary);
}

.lyrics-align-time {
  flex-shrink: 0;
  font-family: monospace;
  color: var(--el-color-primary);
}

.lyrics-align-text {
  flex: 1;
  min-width: 0;
  white-space: pre-wrap;
  word-break: break-all;
}

.lyrics-align-empty {
  flex: 1;
  padding: 14px 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

/* 曲目详情抽屉：顶部名称/状态/播放条（其余分节样式复用 run-detail-*） */
.track-detail-top { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.track-detail-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.track-detail-name { font-size: 16px; font-weight: 600; color: var(--ink-900); word-break: break-word; }
.track-detail-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }

/* textarea 字数统计移到输入框下方（Element Plus is-outside 样式），
   避免默认定位在右下角、带不透明背景挡住文字 */
:deep(.el-textarea .el-input__count) {
  top: 100%;
  right: 0;
  bottom: unset;
  background: transparent;
  padding-top: 2px;
}

/* 卡片标题行：标题左、操作按钮右（音乐列表右上角「新建生成」触发抽屉） */
.card-header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

/* 卡片标题行右侧按钮组：播放器开关 + 新建生成 + 更多下拉（自动生成/剪切板导入/接口配置） */
.card-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* 播放器显示开关：标签 + 开关水平排列 */
.player-bar-switch {
  display: flex;
  align-items: center;
  gap: 6px;
}
.player-bar-switch-label {
  font-size: 13px;
  color: var(--ink-500);
}

/* AI 生成按钮行：右对齐；textarea 场景留出字数统计的高度，避免重叠 */
.ai-assist-row {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 18px;
}

/* 时长字段 AI 推荐按钮：input-number 无字数统计占位，收窄行距 */
.ai-assist-row--compact {
  margin-top: 6px;
}

/* 乐器选择：触发框（仿输入框样式，点击打开选择弹窗；已选乐器以可关闭 tag 展示） */
.instrument-picker {
  width: 100%;
  min-height: 32px;
  box-sizing: border-box;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  padding: 3px 8px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  transition: border-color 0.2s;
}

.instrument-picker:hover {
  border-color: var(--el-color-primary);
}

.instrument-picker-placeholder {
  color: var(--el-text-color-placeholder);
  font-size: 14px;
}

/* 乐器弹窗内容区：选项较多时限高内部滚动，底部按钮保持可见 */
.instrument-dialog-body {
  max-height: 62vh;
  overflow-y: auto;
  padding-right: 4px;
}

/* 乐器选择弹窗：分组网格 chips，全部选项一屏可见、点选切换 */
.instrument-group {
  margin-bottom: 14px;
}

.instrument-group:last-child {
  margin-bottom: 0;
}

.instrument-group-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-secondary);
  margin-bottom: 8px;
}

.instrument-options {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.instrument-chip {
  padding: 5px 14px;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: var(--el-fill-color-blank);
  color: var(--el-text-color-regular);
  font-family: inherit;
  font-size: 13px;
  line-height: 1.4;
  cursor: pointer;
  transition: all 0.15s;
}

.instrument-chip:hover {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
}

.instrument-chip--active {
  background: var(--el-color-primary);
  border-color: var(--el-color-primary);
  color: #fff;
}

.instrument-chip--active:hover {
  color: #fff;
}

.instrument-dialog-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  /* 全局 .el-dialog__footer 为 justify-content: flex-end 的 flex 容器：不加 flex:1 时
     本容器收缩为内容宽、整体贴右（计数与按钮挤在一起）；撑满全宽后 space-between
     才能把计数分到最左、按钮留在最右（乐器/创作选项两个弹窗共用，口径一致） */
  flex: 1;
  min-width: 0;
}

.instrument-dialog-count {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.instrument-dialog-actions {
  display: flex;
  gap: 8px;
}

/* AI 一键生成弹窗：左侧输入（固定宽）、右侧结果并列展示 */
.assist-all-layout {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}

.assist-all-form {
  flex: 0 0 320px;
  min-width: 0;
}

.assist-all-output {
  flex: 1 1 auto;
  min-width: 0;
}

.assist-all-lyrics {
  margin: 0;
  max-height: 260px;
  overflow-y: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: inherit;
  font-size: 13px;
  line-height: 1.7;
}

.assist-all-description {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: inherit;
  font-size: 13px;
  line-height: 1.7;
}

/* 生成配置抽屉：头部标题左、操作右；底部提示左、生成按钮右 */
.drawer-header-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  width: 100%;
}

.drawer-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink-900);
}

.drawer-header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.drawer-footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}

.drawer-footer .form-hint {
  flex: 1;
  text-align: left;
}

:global(.music-config-drawer .el-drawer__header) {
  margin-bottom: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--chrome-line);
}

.model-params-readonly {
  margin-top: 4px;
  padding: 12px 14px;
  border: 1px dashed var(--chrome-line);
  border-radius: 8px;
}
.model-params-caption {
  display: block;
  margin-bottom: 10px;
  color: var(--ink-500);
  font-size: 12px;
}
.model-params-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 16px;
}
.model-param-item { display: flex; flex-direction: column; gap: 2px; }
.model-param-label { color: var(--ink-500); font-size: 12px; }
.model-param-value { color: var(--ink-900); font-size: 14px; font-weight: 500; }
.seed-row { display: flex; align-items: center; gap: 8px; width: 100%; }
.seed-number { flex: 1; min-width: 0; }
.auto-gen-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.auto-gen-hint { color: var(--ink-500); font-size: 12px; }
.auto-gen-unit { margin-left: 8px; color: var(--ink-500); font-size: 12px; }
.auto-gen-form-footer { display: flex; justify-content: flex-end; gap: 8px; margin-top: 8px; padding-top: 16px; border-top: 1px solid var(--el-border-color); }
.run-records-hint { color: var(--ink-500); font-size: 12px; margin-bottom: 12px; }
.paste-import-hint { color: var(--ink-500); font-size: 12px; margin-bottom: 12px; }
/* 提示文本：block 化（<small> 默认内联，vertical margin 不生效会导致间距不均） */
.align-dialog-hint { display: block; margin: 0 0 12px; color: var(--ink-500); font-size: 12px; line-height: 1.6; }
/* 引擎单选纵向布局：重置 Element Plus 默认值（.el-radio 横向 margin-right:30px、组 font-size:0），避免纵向排列错位 */
.align-engine-group { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; margin-bottom: 12px; }
.align-engine-group :deep(.el-radio) { margin-right: 0; }
.run-detail-meta { display: grid; grid-template-columns: repeat(2, 1fr); gap: 12px 16px; padding: 14px 16px; background: var(--el-fill-color-light); border-radius: 8px; }
.run-detail-meta-item { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.run-detail-meta-label { font-size: 12px; color: var(--ink-500); }
.run-detail-meta-value { font-size: 14px; color: var(--ink-900); font-weight: 600; word-break: break-word; }
.run-detail-error { margin-top: 14px; padding: 10px 14px; border-radius: 8px; background: var(--el-color-danger-light-9); }
.run-detail-error-label { font-size: 12px; font-weight: 600; color: var(--el-color-danger); margin-bottom: 4px; }
.run-detail-error-text { font-size: 13px; color: var(--el-color-danger); line-height: 1.5; word-break: break-word; }
.run-detail-section { margin-top: 20px; }
.run-detail-section-title { display: flex; align-items: center; gap: 8px; font-size: 13px; font-weight: 600; color: var(--ink-700); margin-bottom: 12px; }
.run-detail-section-title::before { content: ''; width: 3px; height: 14px; border-radius: 2px; background: var(--el-color-primary); }
.run-detail-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 12px 16px; }
.run-detail-field { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.run-detail-label { font-size: 12px; color: var(--ink-500); }
.run-detail-value { font-size: 14px; color: var(--ink-900); word-break: break-word; }
.run-detail-text { margin-top: 14px; }
.run-detail-text-body { margin-top: 4px; font-size: 14px; color: var(--ink-900); line-height: 1.6; word-break: break-word; white-space: pre-wrap; }
.run-detail-lyrics { margin: 4px 0 0; padding: 12px 14px; background: var(--el-fill-color-light); border-radius: 8px; white-space: pre-wrap; word-break: break-word; font-family: inherit; font-size: 14px; line-height: 1.6; color: var(--ink-900); max-height: 300px; overflow: auto; }
/* 曲目详情抽屉分 tab 展示：tab 头与内容留间距；本抽屉内歌词不限高、随抽屉体滚动（避免双滚动条），
   运行详情抽屉的 .run-detail-lyrics 限高保持不变 */
.track-detail-tabs :deep(.el-tabs__header) { margin-bottom: 12px; }
.track-detail-tabs .run-detail-lyrics { max-height: none; }
</style>
