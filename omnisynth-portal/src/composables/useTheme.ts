import { computed, ref, watch } from 'vue'

/**
 * 主题模式：浅色 / 深色 / 跟随系统。
 *
 * <p>Arco Design 通过 body 上的 `arco-theme="dark"` 切换组件库配色，
 * 同时给 html 打上 `data-theme`，供项目自定义样式复用同一套语义变量。</p>
 */
export type ThemeMode = 'light' | 'dark' | 'auto'

const STORAGE_KEY = 'omnisynth:theme'
const media = window.matchMedia('(prefers-color-scheme: dark)')

function readMode(): ThemeMode {
  const saved = localStorage.getItem(STORAGE_KEY)
  return saved === 'light' || saved === 'dark' || saved === 'auto' ? saved : 'auto'
}

export const themeMode = ref<ThemeMode>(readMode())
const systemDark = ref(media.matches)

export const resolvedTheme = computed<'light' | 'dark'>(() => {
  if (themeMode.value === 'auto') return systemDark.value ? 'dark' : 'light'
  return themeMode.value
})

export const isDark = computed(() => resolvedTheme.value === 'dark')

/** 把主题写到 DOM：Arco 读 body 属性，自定义样式读 html 属性 */
function applyTheme() {
  const dark = resolvedTheme.value === 'dark'
  document.documentElement.setAttribute('data-theme', dark ? 'dark' : 'light')
  document.documentElement.style.colorScheme = dark ? 'dark' : 'light'
  if (dark) {
    document.body.setAttribute('arco-theme', 'dark')
  } else {
    document.body.removeAttribute('arco-theme')
  }
}

watch(resolvedTheme, applyTheme, { immediate: true })

media.addEventListener('change', event => {
  systemDark.value = event.matches
})

/** 切换主题并持久化；auto 表示跟随操作系统 */
export function setThemeMode(mode: ThemeMode) {
  themeMode.value = mode
  localStorage.setItem(STORAGE_KEY, mode)
}

/** 应用启动时调用，避免首屏先渲染浅色再闪切 */
export function initTheme() {
  applyTheme()
}

export function useTheme() {
  return { themeMode, resolvedTheme, isDark, setThemeMode }
}
