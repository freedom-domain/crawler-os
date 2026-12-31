import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { MusicPlayerTrack } from '@/components/MusicPlayer.vue'

/** MusicPlayer 组件对外暴露的方法（组件挂载时注册到 store） */
interface MusicPlayerControls {
  restart: () => void
  addToPlaylist: (track: MusicPlayerTrack) => void
  removeFromPlaylist: (id: string | number) => void
  handleTracksDeleted: (ids: (string | number)[]) => void
  /** 清除某曲目歌词缓存并重载（外部完成歌词对齐后调用） */
  invalidateLyrics: (id: string | number) => void
}

/**
 * 全局音乐播放器 store：MusicPlayer 挂载在 Layout.vue，跨页面持续播放；
 * 播放器组件挂载时注册自身方法，音乐生成等页面通过本 store 与播放器交互。
 */
export const useMusicPlayerStore = defineStore('musicPlayer', () => {
  /** 当前曲目：变化时播放器自动加载并播放 */
  const currentTrack = ref<MusicPlayerTrack | null>(null)

  /** 当前是否正在播放：MusicPlayer 同步自身播放状态；页面据此判断播放器是否空闲（无曲目或已暂停） */
  const isPlaying = ref(false)

  /** 播放器当前是否显示：隐藏开关关闭即为显示（底栏常驻，含无曲目且无列表的空状态；迷你球/全屏需有曲目或列表） */
  const visible = ref(false)

  /** 播放器界面隐藏开关（用户偏好，localStorage 持久化）：隐藏后底栏/迷你球/全屏 UI 均不显示，
 *  音频播放不受影响（audio 元素独立于 UI 分支）；音乐页头部开关控制 */
  const PLAYER_HIDDEN_STORAGE_KEY = 'crawler-music-player-hidden'
  const loadPlayerHidden = (): boolean => {
    try {
      return localStorage.getItem(PLAYER_HIDDEN_STORAGE_KEY) === '1'
    } catch {
      return false
    }
  }
  const hidden = ref(loadPlayerHidden())

  /** 设置播放器界面隐藏开关（持久化到 localStorage） */
  const setHidden = (value: boolean) => {
    hidden.value = value
    try {
      localStorage.setItem(PLAYER_HIDDEN_STORAGE_KEY, value ? '1' : '0')
    } catch {
      // 存储失败忽略（如隐私模式）
    }
  }

  /** 播放器组件注册的方法集合（组件未挂载时为 null） */
  let controls: MusicPlayerControls | null = null

  /** 注册/注销播放器方法（MusicPlayer 挂载/卸载时调用） */
  const registerControls = (instance: MusicPlayerControls | null) => {
    controls = instance
  }

  /** 同步播放器播放状态（MusicPlayer 在播放/暂停变化时调用） */
  const setPlaying = (value: boolean) => {
    isPlaying.value = value
  }

  /** 同步播放器显示状态（MusicPlayer 在曲目/播放列表变化时调用） */
  const setVisible = (value: boolean) => {
    visible.value = value
  }

  /** 播放曲目：当前曲目则从头播放，否则切换曲目；同时显示播放器条
   *  （页面点击播放时即使播放器此前被隐藏也会展示出来） */
  const play = (track: MusicPlayerTrack) => {
    hidden.value = false
    if (currentTrack.value && String(currentTrack.value.id) === String(track.id)) {
      controls?.restart()
      return
    }
    currentTrack.value = track
  }

  /** 同步播放器内部切曲（播放列表切歌/上一首下一首/刷新恢复） */
  const setTrack = (track: MusicPlayerTrack | null) => {
    currentTrack.value = track
  }

  /** 加入播放列表（按 ID 去重由播放器处理） */
  const addToPlaylist = (track: MusicPlayerTrack) => {
    controls?.addToPlaylist(track)
  }

  /** 按曲目 ID 从播放列表移除 */
  const removeFromPlaylist = (id: string | number) => {
    controls?.removeFromPlaylist(id)
  }

  /** 生成记录被删除：播放器批量移除播放列表中的被删曲目；当前曲目被删时自动切下一首（没有下一首则清空当前曲目状态） */
  const handleTracksDeleted = (ids: (string | number)[]) => {
    controls?.handleTracksDeleted(ids)
  }

  /** 歌词对齐完成后清除播放器歌词缓存：当前曲目为重载（使用最新时间轴），其余下次播放时生效 */
  const invalidateLyrics = (id: string | number) => {
    controls?.invalidateLyrics(id)
  }

  /** 清空当前曲目（播放器关闭按钮/记录被删除） */
  const clearTrack = () => {
    currentTrack.value = null
  }

  return { currentTrack, isPlaying, visible, hidden, setPlaying, setVisible, setHidden, registerControls, play, setTrack, addToPlaylist, removeFromPlaylist, handleTracksDeleted, invalidateLyrics, clearTrack }
})
