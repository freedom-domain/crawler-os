/**
 * 主题模式管理：支持 light（浅色）、black（纯黑）、navy（深蓝，1Panel 风格暗蓝管理台）。
 *
 * data-theme 在页面首帧前由 index.html 内联脚本写入（避免主题闪烁），
 * 本模块负责运行时切换和持久化（localStorage）。
 */
export type ThemeMode = 'light' | 'black' | 'navy'
export type Theme = 'light' | 'black' | 'navy'

export const THEME_MODE_KEY = 'crawler-theme-mode'

/** 循环切换顺序：浅色 → 纯黑 → 深蓝 → 浅色 */
export const THEME_MODE_ORDER: ThemeMode[] = ['light', 'black', 'navy']

type Listener = (theme: Theme) => void
const listeners = new Set<Listener>()

export const getThemeMode = (): ThemeMode => {
  const v = localStorage.getItem(THEME_MODE_KEY)
  if (v === 'light' || v === 'black' || v === 'navy') return v
  // 兼容旧的 dark 存储值：迁移为 black。
  if (v === 'dark') localStorage.setItem(THEME_MODE_KEY, 'black')
  else localStorage.removeItem(THEME_MODE_KEY)
  return v === 'dark' ? 'black' : 'light'
}

export const effectiveTheme = (): Theme => {
  return getThemeMode()
}

const apply = (theme: Theme) => {
  document.documentElement.dataset.theme = theme
  const meta = document.querySelector('meta[name="theme-color"]')
  if (meta) meta.setAttribute('content', THEME_META_COLOR[theme])
  listeners.forEach(fn => {
    try { fn(theme) } catch { /* 监听器异常不影响其余监听器 */ }
  })
}

/** 浏览器主题色（mobile 状态栏等）：各主题页面底色 */
const THEME_META_COLOR: Record<Theme, string> = {
  light: '#f3f7f8',
  black: '#000000',
  navy: '#141a26',
}

/** 循环切换到下一主题：浅色 → 纯黑 → 深蓝 → 浅色 */
export const nextThemeMode = (mode: ThemeMode): ThemeMode =>
  THEME_MODE_ORDER[(THEME_MODE_ORDER.indexOf(mode) + 1) % THEME_MODE_ORDER.length]

/** 切换主题模式 */
export const setThemeMode = (mode: ThemeMode) => {
  localStorage.setItem(THEME_MODE_KEY, mode)
  apply(mode)
}

/** 订阅主题变化，返回取消函数 */
export const onThemeChange = (fn: Listener) => {
  listeners.add(fn)
  return () => { listeners.delete(fn) }
}

/** 应用启动时调用：确保 data-theme 已写入 */
export const initTheme = () => {
  apply(effectiveTheme())
}
