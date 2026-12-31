/**
 * 歌词同步工具：把歌词文本解析为行，并按播放时长构建时间轴。
 *
 * 歌词有两种形态：
 * 1. 带 LRC 时间戳（[00:12.34]）：按时间戳精确同步，无时间戳的行在相邻锚点间按字数填充；
 * 2. 无时间戳（ACE music 生成的纯文本歌词）：时间轴按「字符权重」估算——
 *    每行分得的时长与其字符数成正比，段落标记（如 [主歌]、[副歌]）取较小的固定权重。
 */

/** 歌词行 */
export interface LyricLine {
  /** 行内容（已去除时间戳与空行） */
  text: string
  /** 是否段落标记（如 [主歌]、[副歌]、[Bridge]） */
  isSection: boolean
  /** LRC 时间戳（秒）；null 表示该行无时间戳 */
  timestamp: number | null
}

/** 带时间轴的歌词行 */
export interface TimedLyricLine extends LyricLine {
  /** 行开始时间（秒） */
  start: number
  /** 行结束时间（秒） */
  end: number
}

/** 行首 LRC 时间戳：[mm:ss]、[mm:ss.xx]、[mm:ss:xx]，允许连续多个（取第一个为行时间） */
const LRC_TAG_RE = /^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]\s*/
/** 段落标记：整行为方括号内容且非时间戳（时间戳已在前面被剥离） */
const SECTION_RE = /^\[[^\]]+\]$/
/** 元数据标签：[ar:xxx]、[ti:xxx] 等，不作为歌词内容展示 */
const META_TAG_RE = /^\[(ar|ti|al|by|re|ve|offset|length):[^\]]*\]$/i
/** 段落标记的字符权重：略高于短行，体现其代表的器乐/段落间隔 */
const SECTION_WEIGHT = 4

const tagToSeconds = (minutes: string, seconds: string, frac: string | undefined): number => {
  const ms = frac ? Number((frac + '000').slice(0, 3)) : 0
  return Number(minutes) * 60 + Number(seconds) + ms / 1000
}

/** 解析歌词文本为行：去空行、剥离行首 LRC 时间戳、识别段落标记与元数据标签 */
export const parseLyrics = (raw: string): LyricLine[] => {
  if (!raw) return []
  const lines: LyricLine[] = []
  for (const rawLine of raw.split(/\r?\n/)) {
    let line = rawLine.trim()
    if (!line) continue
    let timestamp: number | null = null
    // 剥离行首连续 LRC 时间戳（第一个作为该行时间）
    for (;;) {
      const match = line.match(LRC_TAG_RE)
      if (!match) break
      if (timestamp === null) timestamp = tagToSeconds(match[1], match[2], match[3])
      line = line.slice(match[0].length).trim()
    }
    if (!line || META_TAG_RE.test(line)) continue
    lines.push({ text: line, isSection: SECTION_RE.test(line), timestamp })
  }
  return lines
}

/** 单行字符权重：段落标记取固定值，其余按 Unicode 字符数（至少 1） */
const lineWeight = (line: LyricLine): number => {
  if (line.isSection) return SECTION_WEIGHT
  return Math.max([...line.text].length, 1)
}

/**
 * 构建时间轴：
 * - 时长未知（<= 0）时仅返回行结构，start/end 均为 0；
 * - 无时间戳时按字符权重占比分配总时长；
 * - 有时间戳时以时间戳为锚点（保证单调不降），锚点间与首尾的无时间戳行按权重填充。
 * 每行 end 统一取下一行 start（末行为总时长），保证时间轴连续。
 */
export const buildTimeline = (lines: LyricLine[], durationSec: number): TimedLyricLine[] => {
  if (!lines.length) return []
  const total = Number.isFinite(durationSec) && durationSec > 0 ? durationSec : 0
  const timed: TimedLyricLine[] = lines.map(line => ({ ...line, start: 0, end: 0 }))
  if (total <= 0) return timed

  const weights = lines.map(lineWeight)

  if (!lines.some(line => line.timestamp !== null)) {
    // 纯估算模式：按字符权重占比分配
    const totalWeight = weights.reduce((sum, weight) => sum + weight, 0)
    let elapsed = 0
    timed.forEach((line, index) => {
      line.start = elapsed
      elapsed += (weights[index] / totalWeight) * total
    })
  } else {
    // 时间戳模式：先单调化锚点时间（截断到 [0, total]）
    let lastAnchorTime = 0
    const anchorTimes = lines.map(line => {
      if (line.timestamp === null) return null
      const clamped = Math.min(Math.max(line.timestamp, 0), total)
      lastAnchorTime = Math.max(clamped, lastAnchorTime)
      return lastAnchorTime
    })
    // 在相邻锚点之间（以及首锚点前、末锚点后）按权重填充无时间戳的行
    const fillGap = (fromIndex: number, toIndex: number, startTime: number, endTime: number) => {
      const indexes: number[] = []
      let gapWeight = 0
      for (let i = fromIndex; i < toIndex; i++) {
        indexes.push(i)
        gapWeight += weights[i]
      }
      if (!indexes.length) return
      const span = endTime - startTime
      let elapsed = startTime
      for (const index of indexes) {
        timed[index].start = elapsed
        elapsed += gapWeight > 0 ? (weights[index] / gapWeight) * span : span / indexes.length
      }
    }
    // 区间分配规则：锚点行从自己的时间戳开始演唱，它与后继无时间戳的行共同分享
    // 「本锚点 → 下一锚点」的区间；首锚点前的行分享 [0, 首锚点]，末锚点后的行分享 [末锚点, 总时长]
    let prevAnchorIndex = 0
    let prevAnchorTime = 0
    let isFirstAnchor = true
    anchorTimes.forEach((anchorTime, index) => {
      if (anchorTime === null) return
      if (isFirstAnchor) {
        fillGap(0, index, 0, anchorTime)
        isFirstAnchor = false
      } else {
        fillGap(prevAnchorIndex, index, prevAnchorTime, anchorTime)
      }
      timed[index].start = anchorTime
      prevAnchorIndex = index
      prevAnchorTime = anchorTime
    })
    fillGap(prevAnchorIndex, lines.length, prevAnchorTime, total)
  }

  // 行结束时间统一为下一行开始时间（末行为总时长）
  for (let i = 0; i < timed.length; i++) {
    timed[i].end = i < timed.length - 1 ? timed[i + 1].start : total
  }
  return timed
}

/**
 * 解析后端保存的 whisperX 对齐时间轴 JSON（结构见迁移 120 注释：
 * {language, duration, lines:[{text, section, start, end, words:[{text, start, end}]}]}）。
 * 结构非法或无有效行时返回 null——调用方据此退回字符权重/LRC 锚点估算。
 */
export const parseAlignedTimeline = (raw: string | null | undefined): TimedLyricLine[] | null => {
  if (!raw) return null
  try {
    const data = JSON.parse(raw)
    const lines = Array.isArray(data?.lines) ? data.lines : []
    if (!lines.length) return null
    const timed: TimedLyricLine[] = []
    for (const line of lines) {
      const text = typeof line?.text === 'string' ? line.text : ''
      const start = Number(line?.start)
      const end = Number(line?.end)
      if (!text || !Number.isFinite(start) || !Number.isFinite(end)) continue
      const clampedStart = Math.max(start, 0)
      timed.push({
        text,
        isSection: Boolean(line?.section),
        timestamp: null,
        start: clampedStart,
        end: Math.max(end, clampedStart)
      })
    }
    return timed.length ? timed : null
  } catch {
    return null
  }
}

/** 当前播放时间对应的歌词行下标（start 单调不减，线性扫描；无行时返回 -1） */
export const findActiveIndex = (timed: TimedLyricLine[], time: number): number => {
  if (!timed.length) return -1
  let index = 0
  for (let i = 0; i < timed.length; i++) {
    if (timed[i].start <= time) index = i
    else break
  }
  return index
}