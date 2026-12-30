import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { MusicPlayerTrack } from '@/components/MusicPlayer.vue'

/** MusicPlayer 组件对外暴露的方法（组件挂载时注册到 store） */
interface MusicPlayerControls {
  restart: () => void
  addToPlaylist: (track: MusicPlayerTrack) => void
  removeFromPlaylist: (id: string | number) => void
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

  /** 播放器当前是否显示（有可见界面：底栏/迷你球/全屏，即有曲目或播放列表）；无曲目且无列表时完全隐藏。
   *  音乐生成等页面据此决定「生成完成后是否仅在播放器显示时才加入播放列表并接续播放新曲目」（未显示则保持隐藏） */
  const visible = ref(false)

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

  /** 播放曲目：当前曲目则从头播放，否则切换曲目 */
  const play = (track: MusicPlayerTrack) => {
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

  /** 清空当前曲目（播放器关闭按钮/记录被删除） */
  const clearTrack = () => {
    currentTrack.value = null
  }

  return { currentTrack, isPlaying, visible, setPlaying, setVisible, registerControls, play, setTrack, addToPlaylist, removeFromPlaylist, clearTrack }
})
