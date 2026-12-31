<template>
  <audio
    v-if="track"
    ref="audioRef"
    :src="audioUrl"
    preload="auto"
    @timeupdate="onTimeUpdate"
    @loadedmetadata="onLoadedMetadata"
    @ended="onEnded"
    @error="onAudioError"
    @play="onPlay"
    @pause="onPause"
  />
  <!-- 收起态：整体缩小为右下角悬浮方框，点击展开；audio 元素在条件分支之外，收起不中断播放 -->
  <div
    v-if="collapsed && !musicPlayerStore.hidden && (track || playlist.length)"
    class="music-player-mini"
    :title="track ? `展开播放器：${track.name}` : '展开播放器'"
    @click="toggleCollapsed"
  >
    <el-icon><VideoPause v-if="playing" /><VideoPlay v-else /></el-icon>
  </div>
  <!-- 全屏模式：整屏展示（大标题 + 大歌词 + 完整控制条）；走浏览器全屏 API，Esc 或退出按钮回到播放条 -->
  <div v-else-if="fullscreen && !musicPlayerStore.hidden && (track || playlist.length)" ref="fullscreenRef" class="music-player-fullscreen">
    <div class="fs-header">
      <div
        class="fs-title"
        :class="{ 'is-clickable': !!track }"
        :title="error || (track ? '查看详情' : undefined)"
        @click="openTrackDetail"
      >
        <el-icon v-if="loading" class="is-loading"><Loading /></el-icon>
        <span>{{ playerTitle }}</span>
      </div>
      <div class="fs-sub">
        <template v-if="track">
          <!-- 创作信息键值分明：标签小字次级色、值常规色突出，风格为主项值加粗；旧记录回退为时长/时间/格式 -->
          <template v-if="track.theme || track.mood || track.style">
            <span v-if="track.style" class="sub-style"><span class="sub-label">风格</span><span class="sub-value">{{ track.style }}</span></span>
            <span v-if="track.theme"><span class="sub-label">主题</span><span class="sub-value">{{ track.theme }}</span></span>
            <span v-if="track.mood"><span class="sub-label">情绪</span><span class="sub-value">{{ track.mood }}</span></span>
          </template>
          <template v-else>
            <span v-if="track.durationSec"><span class="sub-label">时长</span><span class="sub-value">{{ track.durationSec }} 秒</span></span>
            <span v-if="track.createTime">{{ formatDateTime(track.createTime) }}</span>
            <span v-if="!loading && !error"><span class="sub-label">格式</span><span class="sub-value">{{ String(track.audioFormat || 'wav').toUpperCase() }}</span></span>
          </template>
        </template>
        <span v-else>{{ playlist.length ? `共 ${playlist.length} 首，点击播放从列表首曲开始` : '暂无曲目' }}</span>
        <span v-if="remotePlaying" class="remote-hint">正在其他窗口播放</span>
      </div>
      <!-- 全屏播放历史/播放列表面板：teleported=false 使弹层渲染在全屏元素内部（浏览器全屏时挂载到 body 的弹层不可见） -->
      <div class="fs-aux-group">
        <el-popover placement="bottom-end" trigger="click" :width="380" :teleported="false" popper-class="music-playlist-popover">
          <template #reference>
            <el-button circle text title="播放历史（仅本机保存）">
              <el-icon><Clock /></el-icon>
            </el-button>
          </template>
          <div class="playlist-panel">
            <div class="playlist-header">
              <span class="playlist-title">播放历史（{{ playHistory.length }} 首）</span>
              <el-button v-if="playHistory.length" link type="danger" size="small" @click="clearPlayHistory">清空</el-button>
            </div>
            <div class="playlist-items">
              <el-empty
                v-if="!playHistory.length"
                description="暂无播放历史：播放歌曲后会记录在这里（仅保存在本机浏览器）"
                :image-size="56"
              />
              <div
                v-for="(item, index) in playHistory"
                :key="`${item.id}-${index}`"
                class="playlist-item"
                :class="{ 'is-current': track && String(item.id) === String(track.id) }"
                @click="playPlaylistItem(item)"
              >
                <span class="playlist-index">{{ index + 1 }}</span>
                <div class="playlist-item-info">
                  <div class="playlist-item-name">{{ item.name || `曲目 #${item.id}` }}</div>
                  <div class="playlist-item-meta">
                    <span>{{ formatDateTime(item.playedAt) }}</span>
                    <span v-if="item.playCount > 1">播放 {{ item.playCount }} 次</span>
                  </div>
                </div>
                <el-button link type="primary" title="加入播放列表" @click.stop="addHistoryToPlaylist(item)">
                  <el-icon><FolderAdd /></el-icon>
                </el-button>
                <el-button link type="danger" title="从历史移除" @click.stop="removeHistoryAt(index)">
                  <el-icon><CircleClose /></el-icon>
                </el-button>
              </div>
            </div>
          </div>
        </el-popover>
        <el-popover placement="bottom-end" trigger="click" :width="380" :teleported="false" popper-class="music-playlist-popover">
          <template #reference>
            <el-badge :value="playlist.length" :max="99" :hidden="!playlist.length" class="player-playlist-badge">
              <el-button circle text title="播放列表">
                <el-icon><List /></el-icon>
              </el-button>
            </el-badge>
          </template>
          <div class="playlist-panel">
            <div class="playlist-header">
              <span class="playlist-title">播放列表（{{ playlist.length }} 首）</span>
              <el-button v-if="playlist.length" link type="danger" size="small" @click="clearPlaylist">清空</el-button>
            </div>
            <div class="playlist-items">
              <el-empty
                v-if="!playlist.length"
                description="暂无歌曲：在历史记录「更多」菜单中选择「加入播放列表」"
                :image-size="56"
              />
              <div
                v-for="(item, index) in playlist"
                :key="`${item.id}-${index}`"
                class="playlist-item"
                :class="{ 'is-current': track && String(item.id) === String(track.id) }"
                @click="playPlaylistItem(item)"
              >
                <span class="playlist-index">{{ index + 1 }}</span>
                <div class="playlist-item-info">
                  <div class="playlist-item-name">{{ item.name || `曲目 #${item.id}` }}</div>
                  <div class="playlist-item-meta">
                    <span v-if="item.durationSec">{{ item.durationSec }} 秒</span>
                    <span v-if="item.createTime">{{ formatDateTime(item.createTime) }}</span>
                  </div>
                </div>
                <el-button link type="danger" title="从播放列表移除" @click.stop="removeAt(index)">
                  <el-icon><CircleClose /></el-icon>
                </el-button>
              </div>
            </div>
          </div>
        </el-popover>
      </div>
      <el-button class="fs-exit" circle text title="退出全屏（Esc）" @click="exitFullscreen">
        <el-icon><Close /></el-icon>
      </el-button>
    </div>
    <!-- 大歌词区：当前行高亮放大并居中滚动，点击行跳转到该行开始时间 -->
    <div ref="fsLyricsScrollerRef" class="fs-lyrics">
      <div v-if="lyricsLoading" class="fs-state">歌词加载中…</div>
      <div v-else-if="lyricsError" class="fs-state">{{ lyricsError }}</div>
      <div v-else-if="!lyricLines.length" class="fs-state">{{ track ? '纯音乐，暂无歌词' : '开始播放后在此显示歌词' }}</div>
      <div v-else ref="fsLyricsListRef" class="fs-lyrics-list">
        <div
          v-for="(line, index) in timedLyrics"
          :key="index"
          class="fs-lyric-line"
          :class="{ 'is-section': line.isSection, 'is-active': index === activeLyricIndex }"
          :title="lyricDuration > 0 ? '点击跳转到该行' : undefined"
          @click="seekToLyric(index)"
        >{{ line.text }}</div>
      </div>
    </div>
    <div class="fs-controls">
      <div class="fs-buttons">
        <!-- 传输区：居中列（播放按钮始终水平居中） -->
        <div class="fs-transport">
          <el-button circle :disabled="!playlist.length" title="上一首" @click="playPrevious">
            <!-- 上一首：竖线 + 左向三角（skip 图标） -->
            <svg class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path d="M6.2 5.8h2.3v12.4H6.2z" />
              <path d="M18.8 18.2 9.9 12 18.8 5.8z" />
            </svg>
          </el-button>
          <el-button
            circle
            class="player-play-btn"
            type="primary"
            size="large"
            :disabled="loading || !!error || (!track && !playlist.length)"
            :title="playing ? '暂停' : '播放'"
            @click="onPlayPauseClick"
          >
            <el-icon><VideoPause v-if="playing" /><VideoPlay v-else /></el-icon>
          </el-button>
          <el-button circle :disabled="!playlist.length" title="下一首" @click="playNext">
            <!-- 下一首：右向三角 + 竖线 -->
            <svg class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path d="M5.2 5.8 14.1 12 5.2 18.2z" />
              <path d="M15.5 5.8h2.3v12.4h-2.3z" />
            </svg>
          </el-button>
          <el-button
            circle
            class="player-mode-btn"
            :class="{ 'is-loop-active': playMode !== 'sequential' }"
            :title="`播放模式：${playModeLabel}（点击切换）`"
            @click="cyclePlayMode"
          >
            <!-- 顺序播放：右向箭头；列表循环：环形箭头；单曲循环：环形箭头 + 中心「1」 -->
            <svg v-if="playMode === 'sequential'" class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <path d="M4.6 11h9.4v2H4.6z" />
              <path d="M13.4 7.2 19.6 12 13.4 16.8z" />
            </svg>
            <svg v-else class="player-svg-icon" viewBox="0 0 24 24" aria-hidden="true">
              <path d="M12 5A7 7 0 1 0 19 12" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" />
              <path d="M19 7.6 16.5 12.1h5z" fill="currentColor" />
              <text v-if="playMode === 'singleLoop'" x="12" y="15.2" text-anchor="middle" font-size="8" font-weight="700" fill="currentColor">1</text>
            </svg>
          </el-button>
        </div>
        <!-- 音量组：靠右列 -->
        <div class="fs-vol">
          <el-icon class="player-volume-icon" title="音量"><Headset /></el-icon>
          <el-slider
            class="fs-volume"
            :model-value="volume"
            :min="0"
            :max="100"
            :step="1"
            :show-tooltip="false"
            @input="onVolumeChange"
          />
        </div>
      </div>
    </div>
    <!-- 底部：进度条全宽撑开（与底栏播放器一致） -->
    <div class="fs-progress-row">
      <span class="player-time">{{ formatTime(currentTime) }}</span>
      <el-slider
        class="fs-progress"
        :model-value="currentTime"
        :max="duration || 0"
        :step="1"
        :show-tooltip="false"
        :disabled="loading || !duration || !!error"
        @input="onSeek"
      />
      <span class="player-time">{{ formatTime(duration) }}</span>
    </div>
  </div>
  <!-- 展开态：完整播放器条——隐藏开关关闭时始终显示（含无曲目且无列表的空状态）；✕ 关闭按钮只暂停并隐藏（保留曲目/播放列表），开关重新打开即恢复 -->
  <div v-else-if="!musicPlayerStore.hidden" class="music-player">
    <!-- 歌曲信息：左侧独立一列（歌名 + 创作信息） -->
    <div class="player-info">
      <div
        class="player-title"
        :class="{ 'is-clickable': !!track }"
        :title="error || (track ? '查看详情' : undefined)"
        @click="openTrackDetail"
      >
        <el-icon v-if="loading" class="is-loading"><Loading /></el-icon>
        <span>{{ playerTitle }}</span>
      </div>
      <div class="player-sub">
        <template v-if="track">
          <!-- 创作信息键值分明：标签小字次级色、值常规色突出，风格为主项值加粗；旧记录回退为时长/时间/格式 -->
          <template v-if="track.theme || track.mood || track.style">
            <span v-if="track.style" class="sub-style"><span class="sub-label">风格</span><span class="sub-value">{{ track.style }}</span></span>
            <span v-if="track.theme"><span class="sub-label">主题</span><span class="sub-value">{{ track.theme }}</span></span>
            <span v-if="track.mood"><span class="sub-label">情绪</span><span class="sub-value">{{ track.mood }}</span></span>
          </template>
          <template v-else>
            <span v-if="track.durationSec"><span class="sub-label">时长</span><span class="sub-value">{{ track.durationSec }} 秒</span></span>
            <span v-if="track.createTime">{{ formatDateTime(track.createTime) }}</span>
            <span v-if="!loading && !error"><span class="sub-label">格式</span><span class="sub-value">{{ String(track.audioFormat || 'wav').toUpperCase() }}</span></span>
          </template>
        </template>
        <span v-else>{{ playlist.length ? `共 ${playlist.length} 首，点击播放从列表首曲开始` : '暂无曲目' }}</span>
        <span v-if="remotePlaying" class="remote-hint">正在其他窗口播放</span>
      </div>
    </div>
    <!-- 播放控制（右上）+ 音量 + 功能图标 -->
    <div class="player-controls">
      <!-- 传输区：控制格内水平居中（播放按钮始终居中） -->
      <div class="player-transport">
        <el-button
          circle
          text
          :disabled="!playlist.length"
          title="上一首"
          @click="playPrevious"
        >
          <!-- 上一首：竖线 + 左向三角（skip 图标） -->
          <svg class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M6.2 5.8h2.3v12.4H6.2z" />
            <path d="M18.8 18.2 9.9 12 18.8 5.8z" />
          </svg>
        </el-button>
        <el-button
          circle
          class="player-play-btn"
          type="primary"
          :disabled="loading || !!error || (!track && !playlist.length)"
          :title="playing ? '暂停' : '播放'"
          @click="onPlayPauseClick"
        >
          <el-icon><VideoPause v-if="playing" /><VideoPlay v-else /></el-icon>
        </el-button>
        <el-button
          circle
          text
          :disabled="!playlist.length"
          title="下一首"
          @click="playNext"
        >
          <!-- 下一首：右向三角 + 竖线 -->
          <svg class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M5.2 5.8 14.1 12 5.2 18.2z" />
            <path d="M15.5 5.8h2.3v12.4h-2.3z" />
          </svg>
        </el-button>
        <el-button
          circle
          text
          class="player-mode-btn"
          :class="{ 'is-loop-active': playMode !== 'sequential' }"
          :title="`播放模式：${playModeLabel}（点击切换）`"
          @click="cyclePlayMode"
        >
          <!-- 顺序播放：右向箭头；列表循环：环形箭头；单曲循环：环形箭头 + 中心「1」 -->
          <svg v-if="playMode === 'sequential'" class="player-svg-icon" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M4.6 11h9.4v2H4.6z" />
            <path d="M13.4 7.2 19.6 12 13.4 16.8z" />
          </svg>
          <svg v-else class="player-svg-icon" viewBox="0 0 24 24" aria-hidden="true">
            <path d="M12 5A7 7 0 1 0 19 12" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" />
            <path d="M19 7.6 16.5 12.1h5z" fill="currentColor" />
            <text v-if="playMode === 'singleLoop'" x="12" y="15.2" text-anchor="middle" font-size="8" font-weight="700" fill="currentColor">1</text>
          </svg>
        </el-button>
      </div>
      <!-- 音量组：靠右排列，与左侧播放控制分隔 -->
      <div class="player-vol-group">
        <el-icon class="player-volume-icon" title="音量"><Headset /></el-icon>
        <el-slider
          class="player-volume"
          size="small"
          :model-value="volume"
          :min="0"
          :max="100"
          :step="1"
          :show-tooltip="false"
          @input="onVolumeChange"
        />
      </div>
      <span class="player-divider" />
      <!-- 右侧功能图标组：面板入口（歌词/历史/列表）与窗口控制（全屏/收起/关闭），组内间距收紧 -->
      <div class="player-aux-group">
        <!-- 同步歌词面板：当前行随播放进度高亮并居中滚动，点击行跳转到该行开始时间 -->
        <el-popover
          v-model:visible="lyricsVisible"
          placement="top-end"
          trigger="click"
          :width="460"
          popper-class="music-lyrics-popover"
        >
          <template #reference>
            <el-button circle text title="同步歌词" :disabled="!track">
              <el-icon><Document /></el-icon>
            </el-button>
          </template>
          <div class="lyrics-panel">
            <div class="lyrics-header">
              <span class="lyrics-title">同步歌词</span>
              <span class="lyrics-hint">{{ lyricsHint }}</span>
            </div>
            <div v-if="lyricsLoading" class="lyrics-state">歌词加载中…</div>
            <div v-else-if="lyricsError" class="lyrics-state">{{ lyricsError }}</div>
            <div v-else-if="!lyricLines.length" class="lyrics-state">该曲目没有歌词（纯音乐）</div>
            <div v-else ref="lyricsListRef" class="lyrics-list">
              <div
                v-for="(line, index) in timedLyrics"
                :key="index"
                class="lyric-line"
                :class="{ 'is-section': line.isSection, 'is-active': index === activeLyricIndex }"
                :title="lyricDuration > 0 ? '点击跳转到该行' : undefined"
                @click="seekToLyric(index)"
              >{{ line.text }}</div>
            </div>
          </div>
        </el-popover>
        <!-- 播放历史面板：本机浏览器记录的最近播放曲目（localStorage），点击播放、可单条移除/清空 -->
        <el-popover placement="top-end" trigger="click" :width="380" popper-class="music-playlist-popover">
          <template #reference>
            <el-button circle text title="播放历史（仅本机保存）">
              <el-icon><Clock /></el-icon>
            </el-button>
          </template>
          <div class="playlist-panel">
            <div class="playlist-header">
              <span class="playlist-title">播放历史（{{ playHistory.length }} 首）</span>
              <el-button v-if="playHistory.length" link type="danger" size="small" @click="clearPlayHistory">清空</el-button>
            </div>
            <div class="playlist-items">
              <el-empty
                v-if="!playHistory.length"
                description="暂无播放历史：播放歌曲后会记录在这里（仅保存在本机浏览器）"
                :image-size="56"
              />
              <div
                v-for="(item, index) in playHistory"
                :key="`${item.id}-${index}`"
                class="playlist-item"
                :class="{ 'is-current': track && String(item.id) === String(track.id) }"
                @click="playPlaylistItem(item)"
              >
                <span class="playlist-index">{{ index + 1 }}</span>
                <div class="playlist-item-info">
                  <div class="playlist-item-name">{{ item.name || `曲目 #${item.id}` }}</div>
                  <div class="playlist-item-meta">
                    <span>{{ formatDateTime(item.playedAt) }}</span>
                    <span v-if="item.playCount > 1">播放 {{ item.playCount }} 次</span>
                  </div>
                </div>
                <el-button link type="primary" title="加入播放列表" @click.stop="addHistoryToPlaylist(item)">
                  <el-icon><FolderAdd /></el-icon>
                </el-button>
                <el-button link type="danger" title="从历史移除" @click.stop="removeHistoryAt(index)">
                  <el-icon><CircleClose /></el-icon>
                </el-button>
              </div>
            </div>
          </div>
        </el-popover>
        <el-popover placement="top-end" trigger="click" :width="380" popper-class="music-playlist-popover">
          <template #reference>
            <el-badge :value="playlist.length" :max="99" :hidden="!playlist.length" class="player-playlist-badge">
              <el-button circle text title="播放列表">
                <el-icon><List /></el-icon>
              </el-button>
            </el-badge>
          </template>
          <div class="playlist-panel">
            <div class="playlist-header">
              <span class="playlist-title">播放列表（{{ playlist.length }} 首）</span>
              <el-button v-if="playlist.length" link type="danger" size="small" @click="clearPlaylist">清空</el-button>
            </div>
            <div class="playlist-items">
              <el-empty
                v-if="!playlist.length"
                description="暂无歌曲：在历史记录「更多」菜单中选择「加入播放列表」"
                :image-size="56"
              />
              <div
                v-for="(item, index) in playlist"
                :key="`${item.id}-${index}`"
                class="playlist-item"
                :class="{ 'is-current': track && String(item.id) === String(track.id) }"
                @click="playPlaylistItem(item)"
              >
                <span class="playlist-index">{{ index + 1 }}</span>
                <div class="playlist-item-info">
                  <div class="playlist-item-name">{{ item.name || `曲目 #${item.id}` }}</div>
                  <div class="playlist-item-meta">
                    <span v-if="item.durationSec">{{ item.durationSec }} 秒</span>
                    <span v-if="item.createTime">{{ formatDateTime(item.createTime) }}</span>
                  </div>
                </div>
                <el-button link type="danger" title="从播放列表移除" @click.stop="removeAt(index)">
                  <el-icon><CircleClose /></el-icon>
                </el-button>
              </div>
            </div>
          </div>
        </el-popover>
        <el-button circle text title="全屏模式" :disabled="!track && !playlist.length" @click="toggleFullscreen">
          <el-icon><FullScreen /></el-icon>
        </el-button>
        <el-button circle text title="收起播放器" @click="toggleCollapsed">
          <el-icon><ArrowDown /></el-icon>
        </el-button>
        <el-button circle text class="player-close-btn" title="暂停并隐藏播放器（保留曲目与播放列表）" @click="handleClose">
          <el-icon><CircleClose /></el-icon>
        </el-button>
      </div>
    </div>
    <!-- 底行：进度条全宽 -->
    <div class="player-progress-row">
      <span class="player-time player-current-time">{{ formatTime(currentTime) }}</span>
      <el-slider
        class="player-progress"
        size="small"
        :model-value="currentTime"
        :max="duration || 0"
        :step="1"
        :show-tooltip="false"
        :disabled="loading || !duration || !!error"
        @input="onSeek"
      />
      <span class="player-time player-duration">{{ formatTime(duration) }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowDown, CircleClose, Clock, Close, Document, FolderAdd, FullScreen, Headset, List, Loading, VideoPause, VideoPlay } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import { musicHistoryDetail } from '@/api'
import { useUserStore } from '@/stores/user'
import { useMusicPlayerStore } from '@/stores/musicPlayer'
import { formatDateTime } from '@/utils/dateTime'
import { buildTimeline, findActiveIndex, parseAlignedTimeline, parseLyrics } from '@/utils/lyricsSync'

/** 播放器曲目信息：来自音乐生成历史记录。 */
export interface MusicPlayerTrack {
  id: string | number
  name?: string
  durationSec?: number
  createTime?: string
  audioFormat?: string
  /** 歌曲主题（历史记录随生成保存，空表示未选择） */
  theme?: string
  /** 歌曲情绪（历史记录随生成保存，空表示未选择） */
  mood?: string
  /** 音乐风格（生成时选择，空表示未选择） */
  style?: string
  /** 歌词文本：历史列表/详情接口随记录返回；空字符串表示纯音乐；缺省时按需请求详情接口 */
  lyrics?: string
  /** 歌词时间轴是否已用 whisperX 对齐：已对齐的曲目按需请求详情接口获取时间轴 */
  lyricsAligned?: boolean
  /** whisperX 对齐时间轴 JSON：详情/对齐接口随记录返回；缺省时播放器退回字符权重估算 */
  lyricsTimeline?: string
}

const props = defineProps<{ track: MusicPlayerTrack | null }>()
const emit = defineEmits<{
  clear: []
  /** 播放器内部切换当前曲目（点击播放列表项/自动播下一首）时通知父页面同步选中状态 */
  'track-change': [track: MusicPlayerTrack | null]
}>()

/** 全局播放器 store：组件挂载时把自身方法注册进去，供页面跨路由调用 */
const musicPlayerStore = useMusicPlayerStore()

/** 路由：点击歌名跳转音乐生成页查看曲目详情 */
const router = useRouter()

const VOLUME_STORAGE_KEY = 'crawler-music-player-volume'
const PLAYLIST_STORAGE_KEY = 'crawler-music-playlist'
const CURRENT_STORAGE_KEY = 'crawler-music-current'
const COLLAPSED_STORAGE_KEY = 'crawler-music-player-collapsed'
const MODE_STORAGE_KEY = 'crawler-music-player-mode'

const audioRef = ref<HTMLAudioElement | null>(null)
const audioUrl = ref('')
const playing = ref(false)
const loading = ref(false)
const error = ref('')
const currentTime = ref(0)
const duration = ref(0)
const pendingPlay = ref(false)
/** 当前 pendingPlay 是否为「刷新/新标签恢复」的自动续播：决定 onLoadedMetadata 是否跟随探测结果续播 */
const pendingPlayIsRestore = ref(false)
const volume = ref(loadVolume())

function loadVolume() {
  const saved = Number(localStorage.getItem(VOLUME_STORAGE_KEY))
  return Number.isFinite(saved) && saved >= 0 && saved <= 100 ? saved : 70
}

const loadStoredPlaylist = (): MusicPlayerTrack[] => {
  try {
    const raw = localStorage.getItem(PLAYLIST_STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter(item => item && item.id != null)
  } catch {
    return []
  }
}

const playlist = ref<MusicPlayerTrack[]>(loadStoredPlaylist())

const persistPlaylist = () => {
  try {
    localStorage.setItem(PLAYLIST_STORAGE_KEY, JSON.stringify(playlist.value))
  } catch {
    // 存储失败不影响播放（如隐私模式）
  }
}

/* ---------------------------------------- 播放历史（仅本机保存） ---------------------------------------- */

const HISTORY_STORAGE_KEY = 'crawler-music-play-history'
/** 历史上限（按曲目去重）：超出后淘汰最久未播放的 */
const PLAY_HISTORY_LIMIT = 100

/** 播放历史条目：曲目信息 + 最近播放时间（epoch ms）+ 累计播放次数 */
interface PlayHistoryItem extends MusicPlayerTrack {
  playedAt: number
  playCount: number
}

const loadStoredHistory = (): PlayHistoryItem[] => {
  try {
    const raw = localStorage.getItem(HISTORY_STORAGE_KEY)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed
      .filter(item => item && item.id != null && Number.isFinite(Number(item.playedAt)))
      .map(item => ({
        ...item,
        playedAt: Number(item.playedAt),
        playCount: Math.max(1, Math.floor(Number(item.playCount) || 1))
      }))
  } catch {
    return []
  }
}

const playHistory = ref<PlayHistoryItem[]>(loadStoredHistory())

const persistPlayHistory = () => {
  try {
    localStorage.setItem(HISTORY_STORAGE_KEY, JSON.stringify(playHistory.value))
  } catch {
    // 存储失败不影响播放（如隐私模式）
  }
}

/**
 * 记录播放历史：同一曲目连续播放（暂停后续播/刷新续播/让位给其他标签）不重复计为新的播放，
 * 仅在切换曲目或从头播放（含点击同一曲目重播、单曲循环重播）时记录：已有曲目置顶并累计次数，新曲目插入队首。
 */
let lastRecordedPlayId: string | null = null

const recordPlayHistory = (track: MusicPlayerTrack | null, currentTime: number) => {
  if (!track || track.id == null) return
  const id = String(track.id)
  const fromStart = currentTime < 1
  if (lastRecordedPlayId === id && !fromStart) return
  lastRecordedPlayId = id
  const playedAt = Date.now()
  const index = playHistory.value.findIndex(item => String(item.id) === id)
  if (index >= 0) {
    const [existing] = playHistory.value.splice(index, 1)
    playHistory.value.unshift({ ...existing, ...track, playedAt, playCount: existing.playCount + 1 })
  } else {
    playHistory.value.unshift({ ...track, playedAt, playCount: 1 })
  }
  if (playHistory.value.length > PLAY_HISTORY_LIMIT) {
    playHistory.value.length = PLAY_HISTORY_LIMIT
  }
  persistPlayHistory()
}

/** 从历史移除单条 */
const removeHistoryAt = (index: number) => {
  playHistory.value.splice(index, 1)
  persistPlayHistory()
}

/** 历史条目加入播放列表：剥离历史专有字段（playedAt/playCount），复用播放列表加入逻辑（按 ID 去重 + 提示）。
 *  播放历史仅本机保存，曲目可能已被删除：加入前先查详情校验记录仍存在，避免加入无法播放的条目；
 *  记录不存在/无权访问等错误由请求拦截器统一弹出后端提示（如「生成记录不存在」），此处直接拦截不加入。 */
const addHistoryToPlaylist = async (item: PlayHistoryItem) => {
  try {
    await musicHistoryDetail(String(item.id))
  } catch {
    return
  }
  addToPlaylist({
    id: item.id,
    name: item.name,
    durationSec: item.durationSec,
    createTime: item.createTime,
    audioFormat: item.audioFormat,
    theme: item.theme,
    mood: item.mood,
    style: item.style,
    lyrics: item.lyrics
  })
}

/** 清空播放历史 */
const clearPlayHistory = () => {
  playHistory.value = []
  persistPlayHistory()
}

/** 持久化的当前曲目、播放位置与播放状态：刷新后恢复播放器用 */
interface PersistedCurrent {
  track: MusicPlayerTrack
  position: number
  playing: boolean
}

const loadPersistedCurrent = (): PersistedCurrent | null => {
  try {
    const raw = localStorage.getItem(CURRENT_STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed?.track || parsed.track.id == null) return null
    const position = Number(parsed.position)
    return {
      track: parsed.track,
      position: Number.isFinite(position) && position > 0 ? position : 0,
      playing: parsed.playing === true
    }
  } catch {
    return null
  }
}

const persistCurrent = (track: MusicPlayerTrack | null, position: number, playing: boolean) => {
  try {
    if (!track) {
      localStorage.removeItem(CURRENT_STORAGE_KEY)
      return
    }
    localStorage.setItem(CURRENT_STORAGE_KEY, JSON.stringify({
      track,
      position: Math.max(0, Math.floor(position || 0)),
      playing
    }))
  } catch {
    // 存储失败不影响播放（如隐私模式）
  }
}

/** 刷新恢复后的续播位置：仅恢复加载时生效一次，之后切曲从头播放 */
let resumePosition = 0

/** 刷新恢复后是否自动续播（还原刷新前的播放状态）；watch 消费一次后复位 */
let restoreAutoPlay: boolean | null = null

/** 自动播放被浏览器策略拦截时，等待用户首次交互（点击/按键/触摸）再续播 */
let pendingGestureResume = false
const GESTURE_EVENTS = ['pointerdown', 'keydown', 'touchstart']

const stopGestureResume = () => {
  pendingGestureResume = false
  GESTURE_EVENTS.forEach(ev =>
    document.removeEventListener(ev, onFirstGesture, { capture: true })
  )
}

const onFirstGesture = () => {
  GESTURE_EVENTS.forEach(ev =>
    document.removeEventListener(ev, onFirstGesture, { capture: true })
  )
  if (!pendingGestureResume) return
  pendingGestureResume = false
  const audio = audioRef.value
  // 用户首次交互：仍是主动标签、仍暂停且无错误时，从续播位置继续播放（已让位给其他标签则不续播）
  if (audio && props.track && audio.paused && !error.value && isPrimary.value) {
    audio.play().catch(() => {})
  }
}

const enableGestureResume = () => {
  if (pendingGestureResume) return
  pendingGestureResume = true
  GESTURE_EVENTS.forEach(ev =>
    document.addEventListener(ev, onFirstGesture, { capture: true })
  )
}

/* ------------------------------ 跨标签单例协调 ------------------------------
 * 多个浏览器标签是各自独立的 JS 上下文（各有 <audio>），若各播各的会出现「每个标签都在放歌」。
 * 用 BroadcastChannel 协调出一个「主动播放标签」：只有它出声；其余标签检测到别处在播放时自动让位暂停。
 * 新标签加载并按持久化状态续播前会先探测：存在活动标签就让位，不再重复播放。
 */
const TAB_ID = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
/** 本标签是否为主动播放标签：唯一允许出声的一方 */
const isPrimary = ref(false)
/** 其他标签正在播放：本标签已让位（本地不出声），用于提示展示 */
const remotePlaying = ref(false)
let playerChannel: BroadcastChannel | null = null

type PlayerMessage =
  | { t: 'play'; id: string; track: MusicPlayerTrack | null }
  | { t: 'stop'; id: string }
  | { t: 'probe'; id: string }

const postPlayerMessage = (msg: PlayerMessage) => {
  try {
    playerChannel?.postMessage(msg)
  } catch {
    // 通道已关闭等发送失败忽略
  }
}

/** 认领主动播放权（本标签即将出声前调用） */
const claimPlayback = () => {
  isPrimary.value = true
  remotePlaying.value = false
}

/** 让位主动播放权：暂停本地音频，声音由另一标签产生 */
const yieldPlayback = () => {
  isPrimary.value = false
  remotePlaying.value = true
  const audio = audioRef.value
  if (audio && !audio.paused) audio.pause()
  playing.value = false
}

/** 广播「已停止播放」：主动标签暂停/播完/关闭时调用，清除其他标签的让位提示 */
const broadcastStopped = () => {
  if (isPrimary.value) postPlayerMessage({ t: 'stop', id: TAB_ID })
}

/* -- 刷新/新标签续播探测：短暂等待其他活动标签应答，无应答才接管续播 -- */
let restoreProbeTimer: ReturnType<typeof setTimeout> | null = null
let restoreProbing = false
let restoreAudioReady = false

const finishRestoreProbe = (claim: boolean) => {
  if (restoreProbeTimer) {
    clearTimeout(restoreProbeTimer)
    restoreProbeTimer = null
  }
  if (!restoreProbing) return
  restoreProbing = false
  if (claim) {
    claimPlayback()
    if (restoreAudioReady) {
      restoreAudioReady = false
      const audio = audioRef.value
      if (audio && props.track) audio.play().catch(() => enableGestureResume())
    }
  } else {
    isPrimary.value = false
    remotePlaying.value = true
    restoreAudioReady = false
  }
}

const startRestoreProbe = () => {
  restoreProbing = true
  postPlayerMessage({ t: 'probe', id: TAB_ID })
  if (restoreProbeTimer) clearTimeout(restoreProbeTimer)
  restoreProbeTimer = setTimeout(() => {
    restoreProbeTimer = null
    // 超时无活动播放方应答：本标签接管续播
    finishRestoreProbe(true)
  }, 250)
}

const onPlayerMessage = (event: MessageEvent) => {
  const msg = event.data as PlayerMessage | null
  if (!msg || typeof msg !== 'object' || !('t' in msg) || msg.id === TAB_ID) return
  if (msg.t === 'play') {
    // 其他标签在播放：本标签让位（若正在探测续播则放弃接管）
    finishRestoreProbe(false)
    yieldPlayback()
  } else if (msg.t === 'stop') {
    remotePlaying.value = false
  } else if (msg.t === 'probe') {
    // 新标签探测当前活动播放方：本标签正在播放则应答宣示
    if (isPrimary.value && playing.value) {
      postPlayerMessage({ t: 'play', id: TAB_ID, track: props.track })
    }
  }
}

function loadCollapsed() {
  try {
    return localStorage.getItem(COLLAPSED_STORAGE_KEY) === '1'
  } catch {
    return false
  }
}

/** 播放器收起状态：持久化，刷新后保持 */
const collapsed = ref(loadCollapsed())

const toggleCollapsed = () => {
  collapsed.value = !collapsed.value
  try {
    localStorage.setItem(COLLAPSED_STORAGE_KEY, collapsed.value ? '1' : '0')
  } catch {
    // 存储失败忽略（如隐私模式）
  }
}

/** 播放模式：sequential 顺序播放（末曲停止）/ listLoop 列表循环 / singleLoop 单曲循环 */
type PlayMode = 'sequential' | 'listLoop' | 'singleLoop'

function loadPlayMode(): PlayMode {
  try {
    const mode = localStorage.getItem(MODE_STORAGE_KEY)
    if (mode === 'listLoop' || mode === 'singleLoop') return mode
  } catch {
    // 存储失败用默认
  }
  return 'sequential'
}

const playMode = ref<PlayMode>(loadPlayMode())

const playModeLabel = computed(() => {
  if (playMode.value === 'listLoop') return '列表循环'
  if (playMode.value === 'singleLoop') return '单曲循环'
  return '顺序播放'
})

const cyclePlayMode = () => {
  const order: PlayMode[] = ['sequential', 'listLoop', 'singleLoop']
  const index = order.indexOf(playMode.value)
  playMode.value = order[(index + 1) % order.length]
  try {
    localStorage.setItem(MODE_STORAGE_KEY, playMode.value)
  } catch {
    // 存储失败忽略（如隐私模式）
  }
}

// 同步播放状态到全局 store：音乐生成等页面据此判断「没有正在播放」（无曲目或已暂停）时接续播放新曲目
watch(playing, (value) => {
  musicPlayerStore.setPlaying(value)
}, { immediate: true })

// 同步显示状态到全局 store：播放器条在隐藏开关关闭时始终显示（含无曲目且无列表的空状态），
// 音乐生成等页面据此在播放器显示时于生成完成后「加入播放列表并接续播放新曲目」；开关打开（隐藏）时视为未显示（音频仍在播放）
watch(() => !musicPlayerStore.hidden, (value) => {
  musicPlayerStore.setVisible(value)
}, { immediate: true })

// 隐藏开关打开时若处于全屏模式：退出全屏视图（audio 元素独立于 UI 分支，播放不中断）；
// 开关为响应式 store 状态，音乐页头部切换即生效
watch(() => musicPlayerStore.hidden, (value) => {
  if (value && fullscreen.value) {
    exitFullscreen()
  }
})

const playerTitle = computed(() => {
  if (loading.value) return '音频加载中…'
  if (error.value) return error.value
  if (props.track) return props.track.name || `曲目 #${props.track.id}`
  return '播放列表'
})

const formatTime = (seconds: number) => {
  const total = Math.max(0, Math.floor(seconds || 0))
  const m = Math.floor(total / 60)
  const s = total % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

/**
 * 构造带令牌的音频流地址：<audio> 无法携带 Authorization 头，
 * 网关仅对音乐音频路径放行 ?token= 鉴权（见 AuthGlobalFilter）。
 */
const buildAudioUrl = (id: string | number) => {
  const token = useUserStore().token || ''
  return `/api/ai/music/history/${id}/audio?token=${encodeURIComponent(token)}`
}

/* ---------------------------------------- 同步歌词 ---------------------------------------- */

/** 歌词面板显隐（popover）；列表容器用于当前行居中滚动 */
const lyricsVisible = ref(false)
const lyricsListRef = ref<HTMLElement | null>(null)
/** 当前曲目歌词文本：空字符串表示纯音乐（无歌词） */
const lyricsText = ref('')
/** whisperX 对齐时间轴 JSON（详情接口返回）：空字符串表示未对齐，退回字符权重估算 */
const lyricsTimelineText = ref('')
const lyricsLoading = ref(false)
const lyricsError = ref('')

/** 歌词缓存：曲目 ID → { 歌词文本, 对齐时间轴 JSON }；失败不缓存，下次打开面板重试 */
const lyricsCache = new Map<string, { text: string; timeline: string }>()

/** 按需拉取歌词与对齐时间轴：曲目对象未携带 lyrics/timeline 字段时（如旧版本持久化到 localStorage 的数据） */
const fetchLyrics = async (track: MusicPlayerTrack) => {
  const key = String(track.id)
  lyricsLoading.value = true
  lyricsError.value = ''
  try {
    const res: any = await musicHistoryDetail(String(track.id))
    const text = typeof res?.data?.lyrics === 'string' ? res.data.lyrics : ''
    const timeline = typeof res?.data?.lyricsTimeline === 'string' ? res.data.lyricsTimeline : ''
    lyricsCache.set(key, { text, timeline })
    // 请求期间若已切曲，只写缓存不回写面板
    if (props.track && String(props.track.id) === key) {
      lyricsText.value = text
      lyricsTimelineText.value = timeline
    }
  } catch {
    // 请求拦截器已提示错误；面板内仅展示空态文案
    if (props.track && String(props.track.id) === key) lyricsError.value = '歌词加载失败'
  } finally {
    if (props.track && String(props.track.id) === key) lyricsLoading.value = false
  }
}

/** 清除某曲目歌词缓存并重载：外部完成歌词对齐后调用，使播放器使用最新时间轴 */
const invalidateLyrics = (id: string | number) => {
  const key = String(id)
  lyricsCache.delete(key)
  if (props.track && String(props.track.id) === key) {
    void fetchLyrics(props.track)
  }
}

// 切曲时重置并加载歌词：优先用曲目自带字段（歌词/时间轴），缺省或已对齐但行内无时间轴时请求详情接口
watch(() => props.track, (track) => {
  lyricsText.value = ''
  lyricsTimelineText.value = ''
  lyricsLoading.value = false
  lyricsError.value = ''
  if (!track) return
  const key = String(track.id)
  const cached = lyricsCache.get(key)
  if (cached) {
    lyricsText.value = cached.text
    lyricsTimelineText.value = cached.timeline
    return
  }
  const trackTimeline = typeof track.lyricsTimeline === 'string' ? track.lyricsTimeline : ''
  if (typeof track.lyrics === 'string') {
    lyricsText.value = track.lyrics
    lyricsTimelineText.value = trackTimeline
    // 明确未对齐且歌词已知：无需请求详情接口；
    // lyricsAligned 缺省（旧版持久化的播放列表/播放历史/刷新恢复的当前曲目）视为对齐状态未知，
    // 走详情接口确认，避免已对齐曲目被旧数据误判为未对齐
    if (track.lyricsAligned === false) {
      lyricsCache.set(key, { text: track.lyrics, timeline: trackTimeline })
      return
    }
  }
  // 歌词缺省、已对齐但行内无时间轴、或对齐状态未知（旧数据）：请求详情接口补全（歌词 + 时间轴 + 对齐状态）
  void fetchLyrics(track)
}, { immediate: true })

/** 解析后的歌词行 */
const lyricLines = computed(() => parseLyrics(lyricsText.value))
/** whisperX 对齐时间轴（后端保存的识别时间戳）；缺失/非法时为 null */
const alignedTimedLyrics = computed(() => parseAlignedTimeline(lyricsTimelineText.value))
/** 是否含 LRC 时间戳：决定提示文案（精确同步 / 估算） */
const hasLrcTimestamps = computed(() => lyricLines.value.some(line => line.timestamp !== null))
/** 歌词时间轴用的总时长：优先音频实际时长，未加载时退回曲目配置时长 */
const lyricDuration = computed(() => duration.value || Number(props.track?.durationSec) || 0)
/** 带时间轴的歌词行：优先对齐时间轴，未对齐时按 LRC 锚点/字符权重估算 */
const timedLyrics = computed(() => alignedTimedLyrics.value ?? buildTimeline(lyricLines.value, lyricDuration.value))
/** 当前高亮的歌词行下标：时长未知（-1）时不高亮 */
const activeLyricIndex = computed(() =>
  lyricDuration.value > 0 ? findActiveIndex(timedLyrics.value, currentTime.value) : -1
)

const lyricsHint = computed(() => {
  if (!lyricLines.value.length) return ''
  if (alignedTimedLyrics.value) return 'whisperX 对齐时间轴，按识别时间戳精确同步；点击行可跳转'
  if (lyricDuration.value <= 0) return '音频加载完成后即可生成时间轴'
  return hasLrcTimestamps.value
    ? '含时间戳歌词，按时间戳精确同步；点击行可跳转'
    : '歌词无时间戳，时间轴按字符权重估算；点击行可跳转'
})

/** 把歌词行滚动到可视区居中位置：基于 rect 计算，兼容滚动容器与行列表分离、列表 margin 居中等 offsetTop 参照系算偏的场景 */
const scrollLyricLineToCenter = (container: HTMLElement | null, element: HTMLElement | undefined) => {
  if (!container || !element) return
  const elRect = element.getBoundingClientRect()
  const cRect = container.getBoundingClientRect()
  const delta = elRect.top - cRect.top - (cRect.height - elRect.height) / 2
  container.scrollTo({ top: Math.max(0, container.scrollTop + delta), behavior: 'smooth' })
}

/** 当前行变化时把歌词滚动到居中位置：底部条歌词面板与全屏大歌词分别处理（避免无谓渲染） */
watch(activeLyricIndex, (index) => {
  if (index < 0) return
  void nextTick(() => {
    if (lyricsVisible.value) {
      const list = lyricsListRef.value
      scrollLyricLineToCenter(list, list?.children[index] as HTMLElement | undefined)
    }
    if (fullscreen.value) {
      const list = fsLyricsListRef.value
      scrollLyricLineToCenter(fsLyricsScrollerRef.value, list?.children[index] as HTMLElement | undefined)
    }
  })
})

/** 点击歌词行：跳转到该行开始时间（时间轴已构建时可用） */
const seekToLyric = (index: number) => {
  const audio = audioRef.value
  const line = timedLyrics.value[index]
  if (!audio || !line || lyricDuration.value <= 0) return
  const audioDuration = Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : lyricDuration.value
  const target = Math.min(Math.max(line.start, 0), Math.max(0, audioDuration - 0.2))
  audio.currentTime = target
  currentTime.value = target
  // 跳转后立即持久化位置，刷新时从新位置恢复
  if (props.track) {
    lastPersistedSec = Math.floor(target)
    persistCurrent(props.track, target, playing.value)
  }
}

/* ---------------------------------------- 全屏模式 ---------------------------------------- */

/** 全屏模式：整屏大歌词 + 完整控制条；优先走浏览器全屏 API（Esc 退出），被拒绝时退化为页面内覆盖层 */
const fullscreen = ref(false)
/** 全屏容器：浏览器全屏 API 的作用元素 */
const fullscreenRef = ref<HTMLElement | null>(null)
/** 全屏歌词滚动容器（overflow 所在层）与行列表容器：当前行居中滚动 */
const fsLyricsScrollerRef = ref<HTMLElement | null>(null)
const fsLyricsListRef = ref<HTMLElement | null>(null)

/** 浏览器全屏状态变化（含用户按 Esc）：退出浏览器全屏时同步收起全屏模式 */
const onFullscreenChange = () => {
  if (fullscreen.value && !document.fullscreenElement) {
    fullscreen.value = false
  }
}

/** 退出全屏模式：内部状态复位 + 退出浏览器全屏（若处于其中） */
const exitFullscreen = () => {
  fullscreen.value = false
  if (document.fullscreenElement) {
    document.exitFullscreen().catch(() => {
      // 全屏状态已变化时忽略
    })
  }
}

/** 切换全屏模式：进入时渲染全屏视图并请求浏览器全屏，随后把当前歌词行滚动到居中 */
const toggleFullscreen = async () => {
  if (fullscreen.value) {
    exitFullscreen()
    return
  }
  // 底部条的歌词面板若打开则收起：全屏视图内直接展示大歌词
  lyricsVisible.value = false
  fullscreen.value = true
  await nextTick()
  if (fullscreenRef.value?.requestFullscreen) {
    try {
      await fullscreenRef.value.requestFullscreen()
    } catch {
      // 浏览器拒绝全屏（权限/策略）：保持页面内整屏覆盖层
    }
  }
  const list = fsLyricsListRef.value
  scrollLyricLineToCenter(fsLyricsScrollerRef.value, list?.children[activeLyricIndex.value] as HTMLElement | undefined)
}

/** 切换曲目：直接交给 <audio> 流式加载（渐进播放 + Range 续传），不再预先下载完整文件。 */
const loadTrack = (track: MusicPlayerTrack | null) => {
  audioRef.value?.pause()
  playing.value = false
  currentTime.value = 0
  duration.value = 0
  error.value = ''
  lastPersistedSec = -1
  if (!track) {
    audioUrl.value = ''
    loading.value = false
    return
  }
  loading.value = true
  audioUrl.value = buildAudioUrl(track.id)
}

const togglePlay = () => {
  const audio = audioRef.value
  if (!audio || !audioUrl.value) return
  if (audio.paused) {
    // 本标签主动播放：先认领主动权（若正让位给其他标签，此处接管）
    claimPlayback()
    audio.play().catch(() => {})
  } else {
    audio.pause()
  }
}

/** 主播放按钮：有当前曲目时播放/暂停；仅有播放列表时从首曲开始。 */
const onPlayPauseClick = () => {
  if (!props.track) {
    if (playlist.value.length) {
      emit('track-change', playlist.value[0])
    }
    return
  }
  togglePlay()
}

/** 从头播放当前曲目（供父组件在重复点击同一曲目时调用）。 */
const restart = () => {
  const audio = audioRef.value
  if (!audio || !audioUrl.value) return
  audio.currentTime = 0
  claimPlayback()
  audio.play().catch(() => {})
}

/** 播放位置持久化的节流标记：每 5 秒最多写一次 localStorage，避免 timeupdate 高频写入 */
let lastPersistedSec = -1
const POSITION_PERSIST_INTERVAL_SEC = 5

const onTimeUpdate = () => {
  const audio = audioRef.value
  if (!audio) return
  currentTime.value = audio.currentTime
  // 播放中周期性持久化位置：否则位置停留在上次播放/暂停时刻，刷新后总是从头开始
  const sec = Math.floor(audio.currentTime)
  if (sec !== lastPersistedSec && sec % POSITION_PERSIST_INTERVAL_SEC === 0 && props.track) {
    lastPersistedSec = sec
    persistCurrent(props.track, audio.currentTime, playing.value)
  }
}

const onLoadedMetadata = () => {
  const audio = audioRef.value
  if (!audio) return
  duration.value = Number.isFinite(audio.duration) ? audio.duration : 0
  audio.volume = volume.value / 100
  loading.value = false
  // 刷新恢复：从上次播放位置续播（仅恢复加载时生效一次）
  if (resumePosition > 0 && resumePosition < duration.value) {
    audio.currentTime = resumePosition
    currentTime.value = resumePosition
  }
  resumePosition = 0
  if (pendingPlay.value) {
    pendingPlay.value = false
    if (pendingPlayIsRestore.value) {
      // 刷新/新标签恢复：仅当探测认领到主动权才续播；已让位或探测未决则暂不播放
      if (restoreProbing) {
        restoreAudioReady = true // 音频已就绪，等探测结果
      } else if (isPrimary.value) {
        audio.play().catch(() => enableGestureResume())
      }
    } else {
      // 用户点歌/列表切歌：认领主动权并播放
      claimPlayback()
      // 浏览器可能拦截无手势的自动播放：被拦截时等待用户首次交互再续播
      audio.play().catch(() => enableGestureResume())
    }
  }
}

/** 播放时保存播放状态；刷新后据此自动续播 */
const onPlay = () => {
  playing.value = true
  // 主动标签在音频真正开始时广播：其他标签收到后让位
  if (isPrimary.value) postPlayerMessage({ t: 'play', id: TAB_ID, track: props.track })
  if (props.track) {
    persistCurrent(props.track, currentTime.value, true)
    recordPlayHistory(props.track, audioRef.value?.currentTime ?? currentTime.value)
  }
}

/** 暂停时保存播放位置与暂停状态，供刷新后恢复 */
const onPause = () => {
  playing.value = false
  // 主动标签暂停：广播停止，清除其他标签的让位提示（让位方 isPrimary 已为 false，不会误播）
  broadcastStopped()
  if (props.track) {
    persistCurrent(props.track, currentTime.value, false)
  }
}

/** 播放结束：按当前播放模式切歌——单曲循环重播、列表循环末曲回首曲、顺序播放末曲停止。 */
const onEnded = () => {
  playing.value = false
  currentTime.value = 0
  const current = props.track
  if (!current) return
  persistCurrent(current, 0, false)

  // 单曲循环：从头重播当前曲目
  if (playMode.value === 'singleLoop') {
    restart()
    return
  }

  const index = playlist.value.findIndex(item => String(item.id) === String(current.id))
  if (index < 0) {
    broadcastStopped()
    return
  }
  if (index < playlist.value.length - 1) {
    // 还有下一首：顺序播放 / 列表循环都直接切下一首
    emit('track-change', playlist.value[index + 1])
    return
  }
  if (playMode.value === 'listLoop') {
    // 列表循环：末曲回到首曲
    emit('track-change', playlist.value[0])
    return
  }
  // 顺序播放：末曲播完即停止
  broadcastStopped()
}

const onAudioError = () => {
  if (audioUrl.value) {
    error.value = '音频播放失败'
    loading.value = false
  }
}

const onSeek = (value: number | number[]) => {
  const audio = audioRef.value
  const target = Array.isArray(value) ? value[0] : value
  if (!audio || !Number.isFinite(target)) return
  audio.currentTime = target
  currentTime.value = target
  // 拖动进度后立即持久化，刷新时从新位置恢复
  if (props.track) {
    lastPersistedSec = Math.floor(target)
    persistCurrent(props.track, target, playing.value)
  }
}

const onVolumeChange = (value: number | number[]) => {
  const target = Array.isArray(value) ? value[0] : value
  volume.value = target
  if (audioRef.value) audioRef.value.volume = target / 100
  localStorage.setItem(VOLUME_STORAGE_KEY, String(target))
}

/** 加入播放列表（按 ID 去重）；供父页面在历史记录中调用。 */
const addToPlaylist = (record: MusicPlayerTrack) => {
  if (!record || record.id == null) return
  if (playlist.value.some(item => String(item.id) === String(record.id))) {
    ElMessage.info('该曲目已在播放列表中')
    return
  }
  playlist.value.push(record)
  persistPlaylist()
  ElMessage.success(`已加入播放列表（共 ${playlist.value.length} 首）`)
}

/** 确保曲目在播放列表中（静默、按 ID 去重）：播放即入列，保证自动切歌与列表连续 */
const ensureInPlaylist = (record: MusicPlayerTrack) => {
  if (!record || record.id == null) return
  if (playlist.value.some(item => String(item.id) === String(record.id))) return
  playlist.value.push(record)
  persistPlaylist()
}

const removeAt = (index: number) => {
  const [removed] = playlist.value.splice(index, 1)
  persistPlaylist()
  if (!removed || !props.track || String(props.track.id) !== String(removed.id)) return
  // 移除的是当前曲目：自动播放下一首（原位置的下一首）；没有下一首则清空当前曲目状态
  const next = playlist.value[index]
  if (next) {
    emit('track-change', next)
  } else {
    emit('clear')
  }
}

/** 按曲目 ID 从播放列表移除（记录被删除时由父页面调用）。 */
const removeFromPlaylist = (id: string | number) => {
  const index = playlist.value.findIndex(item => String(item.id) === String(id))
  if (index >= 0) {
    removeAt(index)
  }
}

const clearPlaylist = () => {
  playlist.value = []
  persistPlaylist()
}

/** 点击播放列表项：非当前曲目则切换播放，当前曲目则从头播放。 */
const playPlaylistItem = (item: MusicPlayerTrack) => {
  if (props.track && String(props.track.id) === String(item.id)) {
    restart()
    return
  }
  emit('track-change', item)
}

/** 播放列表中上一首（循环：第一首时回到最后一首；无当前曲目时播最后一首） */
const playPrevious = () => {
  if (!playlist.value.length) return
  const current = props.track
  const index = current
    ? playlist.value.findIndex(item => String(item.id) === String(current.id))
    : -1
  const target = playlist.value[index <= 0 ? playlist.value.length - 1 : index - 1]
  if (target) emit('track-change', target)
}

/** 播放列表中下一首（循环：最后一首时回到第一首；无当前曲目时播第一首） */
const playNext = () => {
  if (!playlist.value.length) return
  const current = props.track
  const index = current
    ? playlist.value.findIndex(item => String(item.id) === String(current.id))
    : -1
  const target = playlist.value[(index + 1) % playlist.value.length]
  if (target) emit('track-change', target)
}

/** 关闭按钮：暂停播放并隐藏播放器条——不清空当前曲目与播放列表，
 *  经音乐页「播放器」开关重新显示后可直接续播/继续播放列表。 */
const handleClose = () => {
  audioRef.value?.pause()
  if (fullscreen.value) exitFullscreen()
  musicPlayerStore.setHidden(true)
}

/** 点击歌名：携带 ?detail=<id> 跳转音乐生成页打开曲目详情抽屉；全屏状态下先退出全屏（抽屉挂 body，会被全屏元素遮挡）。 */
const openTrackDetail = () => {
  const track = props.track
  if (!track) return
  if (fullscreen.value) exitFullscreen()
  void router.push({ path: '/ai-music', query: { detail: String(track.id) } })
}

/** 生成记录被删除后：批量从播放列表移除被删曲目；若当前曲目在被删之列，
 *  自动切到下一首（被删曲目原位置之后的第一首未删曲目）；没有下一首则清空当前曲目状态。 */
const handleTracksDeleted = (ids: (string | number)[]) => {
  if (!ids?.length) return
  const idSet = new Set(ids.map(String))
  const current = props.track
  const wasCurrent = !!current && idSet.has(String(current.id))
  const currentIndex = current
    ? playlist.value.findIndex(item => String(item.id) === String(current.id))
    : -1
  // 下一首：当前曲目之后首个未被删除的曲目；当前曲目不在列表时取剩余列表首曲
  const next = wasCurrent
    ? playlist.value.slice(currentIndex >= 0 ? currentIndex + 1 : 0).find(item => !idSet.has(String(item.id)))
    : undefined
  playlist.value = playlist.value.filter(item => !idSet.has(String(item.id)))
  persistPlaylist()
  if (!wasCurrent) return
  if (next) {
    emit('track-change', next)
  } else {
    emit('clear')
  }
}

defineExpose({ restart, addToPlaylist, removeFromPlaylist, handleTracksDeleted })

// 在 watch 的 immediate 运行前读取持久化的当前曲目，供 onMounted 恢复
const persistedCurrent = loadPersistedCurrent()

watch(() => props.track, (track, prevTrack) => {
  // 切曲/恢复时清除上一个曲目遗留的「等待交互续播」状态
  stopGestureResume()
  // 恢复加载时按刷新前的播放状态决定是否自动续播；其余场景（用户点歌/列表切歌）自动播放
  const isRestore = restoreAutoPlay !== null
  const autoPlay = isRestore ? (restoreAutoPlay as boolean) : true
  restoreAutoPlay = null
  pendingPlay.value = !!track && autoPlay
  pendingPlayIsRestore.value = !!track && autoPlay && isRestore
  loadTrack(track)
  if (track) {
    // 播放即入列（静默去重）：保证自动切歌与播放列表连续
    ensureInPlaylist(track)
    // 恢复加载保留已持久化的位置（避免用户未播放又刷新时丢失）；切曲从 0 开始
    persistCurrent(track, isRestore ? resumePosition : 0, autoPlay)
  } else if (prevTrack !== undefined) {
    // 清空当前曲目（关闭播放器/记录被删除）：清除持久化记录；初次挂载时不删（待恢复）
    persistCurrent(null, 0, false)
  }
}, { immediate: true })

const onBeforeUnload = () => {
  if (props.track) {
    persistCurrent(props.track, currentTime.value, playing.value)
  }
}

/** 页面隐藏/关闭：广播停止，清除其他标签「正在其他窗口播放」提示 */
const onPageHideBroadcast = () => {
  broadcastStopped()
}

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  // 注册播放器方法到全局 store，页面（如音乐生成）通过 store 调用播放/播放列表操作
  musicPlayerStore.registerControls({ restart, addToPlaylist, removeFromPlaylist, handleTracksDeleted, invalidateLyrics })
  // 跨标签单例：建立 BroadcastChannel 监听其他标签的播放协调；页面隐藏/关闭前通知其他标签
  if (typeof BroadcastChannel !== 'undefined') {
    playerChannel = new BroadcastChannel('crawler-music-player')
    playerChannel.addEventListener('message', onPlayerMessage)
    window.addEventListener('pagehide', onPageHideBroadcast)
  }
  // 刷新恢复：把上次的当前曲目交回父页面同步选中状态，播放器随之加载并按原播放状态续播
  if (persistedCurrent) {
    resumePosition = persistedCurrent.position
    restoreAutoPlay = persistedCurrent.playing
    // 自动续播前先探测其他活动标签：存在则让位，避免多标签重复播放
    if (persistedCurrent.playing) startRestoreProbe()
    emit('track-change', persistedCurrent.track)
  }
})

onBeforeUnmount(() => {
  audioRef.value?.pause()
  window.removeEventListener('beforeunload', onBeforeUnload)
  window.removeEventListener('pagehide', onPageHideBroadcast)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
  if (document.fullscreenElement) {
    document.exitFullscreen().catch(() => {
      // 卸载时全屏状态已变化时忽略
    })
  }
  stopGestureResume()
  musicPlayerStore.registerControls(null)
  musicPlayerStore.setPlaying(false)
  musicPlayerStore.setVisible(false)
  // 跨标签单例：卸载前通知其他标签（清除「正在其他窗口播放」提示）并释放通道
  broadcastStopped()
  if (restoreProbeTimer) clearTimeout(restoreProbeTimer)
  if (playerChannel) {
    playerChannel.removeEventListener('message', onPlayerMessage)
    playerChannel.close()
    playerChannel = null
  }
  if (props.track) {
    persistCurrent(props.track, currentTime.value, playing.value)
  }
})
</script>

<style scoped>
/* 全局播放器底栏：Layout.vue 中 el-main 的兄弟节点，固定在内容区底部，不随页面内容滚动 */
.music-player {
  /* 左列歌曲信息 + 右侧播放控制，进度条全宽居底 */
  display: grid;
  grid-template-columns: minmax(0, 300px) minmax(0, 1fr);
  grid-template-rows: auto auto;
  column-gap: 20px;
  row-gap: 8px;
  align-items: center;
  padding: 10px 16px;
  border-top: 1px solid var(--chrome-line);
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-lighter);
}

/* 进度条：底部整行（跨两列，出血撑满屏幕两缘） */
.player-progress-row {
  grid-column: 1 / -1;
  grid-row: 2;
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  /* 出血：抵消底栏左右 16px 内边距（移动端媒体查询内以 -10px 覆盖） */
  margin-inline: -16px;
}

/* 收起态：整体缩小为右下角悬浮方框，点击展开 */
.music-player-mini {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-lighter);
  color: var(--el-color-primary);
  font-size: 22px;
  cursor: pointer;
  transition: box-shadow 0.2s ease, transform 0.2s ease;
}

.music-player-mini:hover {
  box-shadow: var(--el-box-shadow-light);
  transform: translateY(-2px);
}

/* 全屏模式：整屏覆盖层；元素本身请求浏览器全屏时即全屏根节点，API 被拒绝时固定覆盖视口 */
.music-player-fullscreen {
  /* --fs-pad-x：水平内边距；进度条全宽出血的负边距跟随该变量，任何断点都与内边距一致 */
  --fs-pad-x: clamp(16px, 6vw, 96px);
  position: fixed;
  inset: 0;
  z-index: 2400;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  padding: 22px var(--fs-pad-x) calc(22px + env(safe-area-inset-bottom));
  background: var(--el-bg-color-overlay);
  box-shadow: var(--el-box-shadow-lighter);
}

.fs-header {
  position: relative;
  flex: none;
  width: 100%;
  text-align: center;
}

.fs-title {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--el-text-color-primary);
  font-size: 22px;
  font-weight: 700;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 全屏歌名同样可点击打开曲目详情（先退出全屏再跳转） */
.fs-title.is-clickable {
  cursor: pointer;
}

.fs-title.is-clickable:hover {
  color: var(--el-color-primary);
}

.fs-sub {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 4px 14px;
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.fs-exit {
  position: absolute;
  top: -4px;
  right: 0;
}

/* 全屏头部右侧功能按钮组（播放历史/播放列表），位于退出按钮左侧 */
.fs-aux-group {
  position: absolute;
  top: -4px;
  right: 44px;
  display: flex;
  align-items: center;
  gap: 4px;
}

/* 歌词区：可滚动；行数少时 margin:auto 让内容整体垂直居中，行数多时不影响从顶部完整滚动 */
.fs-lyrics {
  flex: 1 1 auto;
  width: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  overscroll-behavior-y: contain;
}

.fs-lyrics-list {
  margin: auto 0;
  padding: 16px 0;
}

.fs-state {
  margin: auto 0;
  padding: 36px 0;
  color: var(--el-text-color-secondary);
  font-size: 15px;
  text-align: center;
}

.fs-lyric-line {
  padding: 9px 12px;
  border-radius: 8px;
  color: var(--el-text-color-regular);
  font-size: 17px;
  line-height: 1.6;
  text-align: center;
  white-space: pre-wrap;
  cursor: pointer;
  transition: color 0.15s ease, background 0.15s ease;
}

.fs-lyric-line:hover {
  background: var(--el-fill-color-light);
}

/* 段落标记（[主歌] 等）：弱化展示 */
.fs-lyric-line.is-section {
  color: var(--el-text-color-secondary);
  font-size: 14px;
}

/* 当前行：主题色高亮放大 */
.fs-lyric-line.is-active {
  color: var(--el-color-primary);
  font-size: 21px;
  font-weight: 700;
  background: rgba(var(--el-color-primary-rgb), 0.08);
}

.fs-controls {
  flex: none;
  width: 100%;
  max-width: 860px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

/* 全屏进度行：出血撑满屏幕两缘（负边距抵消容器水平内边距变量） */
.fs-progress-row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  margin-inline: calc(-1 * var(--fs-pad-x));
}

.fs-progress {
  flex: 1 1 0;
  min-width: 60px;
}

/* 全屏按钮行：传输区居中列、音量靠右列（两端 1fr 保证播放按钮水平居中） */
.fs-buttons {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 10px;
  width: 100%;
}

/* 传输区（上一首/播放/下一首/模式）：居中列 */
.fs-transport {
  grid-column: 2;
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 音量组：靠右列 */
.fs-vol {
  grid-column: 3;
  justify-self: end;
  display: flex;
  align-items: center;
  gap: 10px;
}

.fs-volume {
  flex: none;
  width: 90px;
}

@media (max-width: 767px) {
  .music-player-fullscreen {
    --fs-pad-x: 14px;
    gap: 10px;
    padding: 14px var(--fs-pad-x) calc(14px + env(safe-area-inset-bottom));
  }

  .fs-title {
    font-size: 18px;
  }

  .fs-sub {
    font-size: 12px;
  }

  .fs-lyric-line {
    padding: 7px 10px;
    font-size: 15px;
  }

  .fs-lyric-line.is-active {
    font-size: 17px;
  }

  .fs-volume {
    width: 70px;
  }
}

/* 播放控制自定义图标（上一首/下一首/播放模式）：统一 18px，颜色跟随按钮文字色 */
.player-svg-icon {
  display: block;
  width: 18px;
  height: 18px;
}

/* 播放模式按钮：列表循环/单曲循环时主题色高亮，一眼区分当前模式 */
.player-mode-btn.is-loop-active {
  color: var(--el-color-primary);
}

/* 主播放按钮：柔和主题色投影，突出视觉层级 */
.player-play-btn {
  box-shadow: 0 4px 12px rgba(var(--el-color-primary-rgb), 0.35);
}

/* 歌曲信息：左侧独立一列（宽上限 300px，歌名超长省略号） */
.player-info {
  grid-column: 1;
  grid-row: 1;
  min-width: 0;
}

.player-title {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--el-text-color-primary);
  font-size: 15px;
  font-weight: 700;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 歌名可点击：打开曲目详情抽屉，悬停主题色提示 */
.player-title.is-clickable {
  cursor: pointer;
}

.player-title.is-clickable:hover {
  color: var(--el-color-primary);
}

.player-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/* 创作信息键值分明：标签小一次号、次级色弱化，值用常规色突出；风格为主项，值再加粗 */
.sub-label {
  margin-right: 4px;
  color: var(--el-text-color-secondary);
  font-size: 11px;
}

.sub-value {
  color: var(--el-text-color-regular);
}

.sub-style .sub-value {
  font-weight: 600;
}

.remote-hint {
  color: var(--el-color-primary);
}

/* 播放控制：右上单元格——传输区居中列，音量/分隔线/功能图标占右侧列（两端 1fr 保证播放按钮始终水平居中） */
.player-controls {
  grid-column: 2;
  grid-row: 1;
  display: grid;
  grid-template-columns: 1fr auto auto auto auto 1fr;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

/* 传输区（上一首/播放/下一首/模式）：居中列 */
.player-transport {
  grid-column: 2;
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 音量组靠右：左侧播放控制与右侧音量/功能图标自然分隔 */
.player-controls .player-vol-group {
  margin-left: auto;
}

/* 按钮保持自然尺寸：防止被进度条挤压变形、图标溢出叠到相邻元素上 */
.player-controls :deep(.el-button) {
  flex: none;
}

.player-time {
  flex: none;
  min-width: 42px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  text-align: center;
}

/* 进度条 flex-basis 置 0：el-slider 自带 width:100%，若以 auto 为基准会抢占整行空间，把同行按钮挤到重叠 */
.player-progress {
  flex: 1 1 0;
  min-width: 120px;
}

.player-volume-icon {
  flex: none;
  color: var(--el-text-color-secondary);
}

.player-volume {
  flex: none;
  width: 90px;
}

/* 右侧控件分组：细线分隔「进度 / 音量 / 功能图标」三个区块，组内间距收紧、布局更整洁 */
.player-divider {
  flex: none;
  width: 1px;
  height: 20px;
  /* 左右留白叠加在控制条 gap 之上，让分隔线与相邻元素保持舒适距离 */
  margin: 0 6px;
  background: var(--chrome-line);
}

.player-vol-group {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
}

.player-aux-group {
  flex: none;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
}

/* 关闭按钮：悬停变危险色，提示「停止并清空」操作 */
.player-close-btn:hover {
  color: var(--el-color-danger);
}

.player-playlist-badge {
  flex: none;
  line-height: 1;
}

.player-playlist-badge :deep(.el-badge__content) {
  top: 6px;
  right: 10px;
}

.playlist-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.playlist-title {
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
}

.playlist-items {
  max-height: 320px;
  overflow-y: auto;
}

.playlist-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 6px;
  border-radius: 6px;
  cursor: pointer;
}

.playlist-item:hover {
  background: var(--el-fill-color-light);
}

.playlist-item.is-current .playlist-item-name {
  color: var(--el-color-primary);
  font-weight: 600;
}

.playlist-index {
  flex: none;
  width: 20px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-align: center;
}

.playlist-item-info {
  flex: 1;
  min-width: 0;
}

.playlist-item-name {
  color: var(--el-text-color-regular);
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.playlist-item-meta {
  display: flex;
  gap: 8px;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/* 同步歌词面板：行居中排版，当前行高亮；列表 position:relative 供 offsetTop 计算滚动位置 */
.lyrics-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.lyrics-header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}

.lyrics-title {
  flex: none;
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
}

.lyrics-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  text-align: right;
}

.lyrics-state {
  padding: 36px 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  text-align: center;
}

.lyrics-list {
  position: relative;
  max-height: 340px;
  overflow-y: auto;
  overscroll-behavior-y: contain;
}

.lyric-line {
  padding: 7px 10px;
  border-radius: 6px;
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.5;
  text-align: center;
  white-space: pre-wrap;
  cursor: pointer;
  transition: color 0.15s ease, background 0.15s ease;
}

.lyric-line:hover {
  background: var(--el-fill-color-light);
}

/* 段落标记（[主歌] 等）：弱化展示 */
.lyric-line.is-section {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

/* 当前行：主题色高亮 */
.lyric-line.is-active {
  color: var(--el-color-primary);
  font-weight: 600;
  background: rgba(var(--el-color-primary-rgb), 0.08);
}

@media (max-width: 767px), (max-height: 767px) and (max-width: 1023px) {
  .music-player {
    /* 移动端：退回单列堆叠（信息 → 控制 → 进度） */
    display: flex;
    flex-direction: column;
    flex: 0 0 auto;
    width: 100%;
    min-width: 0;
    gap: 6px;
    padding: 8px 10px calc(8px + env(safe-area-inset-bottom));
  }

  .player-title {
    font-size: 14px;
  }

  .player-sub {
    min-height: 0;
    margin-top: 0;
  }

  .player-sub > span:not(.remote-hint) {
    display: none;
  }

  .player-controls {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
  }

  /* 移动端：传输区与功能图标各占一整行并居中（播放按钮始终居中，不再随机换行） */
  .player-transport {
    flex: 1 1 100%;
    justify-content: center;
    gap: 6px;
  }

  .player-aux-group {
    flex: 1 1 100%;
    justify-content: center;
    gap: 4px;
  }

  .player-controls :deep(.el-button) {
    flex: 0 0 40px;
    width: 40px;
    height: 40px;
    padding: 0;
  }

  .player-controls :deep(.el-badge) {
    flex: 0 0 40px;
  }

  .player-progress {
    flex: 1 1 80px;
    min-width: 80px;
  }

  /* 移动端：进度条行撑满整屏宽（负外边距抵消底栏左右内边距），滑块随宽度撑开 */
  .player-progress-row {
    margin-inline: -10px;
  }

  /* 移动端：隐藏两端时长标签，滑块独占整行、占满 100% 宽度 */
  .player-progress-row .player-time {
    display: none;
  }

  .player-divider {
    display: none;
  }

  /* 移动端隐藏音量：实体音量键即媒体音量，腾出横向空间 */
  .player-controls .player-vol-group {
    display: none;
  }

  .music-player-mini {
    right: 12px;
    bottom: max(12px, env(safe-area-inset-bottom));
  }
}

:global(.music-lyrics-popover),
:global(.music-playlist-popover) {
  max-width: calc(100vw - 20px) !important;
}

@media (max-width: 767px), (max-height: 767px) and (max-width: 1023px) {
  :global(.music-lyrics-popover),
  :global(.music-playlist-popover) {
    max-height: calc(100dvh - 24px);
    overflow-y: auto;
  }
}
</style>
