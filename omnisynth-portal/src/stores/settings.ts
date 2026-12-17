/**
 * 平台系统设置状态
 * 承载品牌与合规配置（名称 / 副标题 / LOGO / 登录欢迎语 / 页脚 / 备案号 / 联系邮箱），
 * 由系统管理 → 系统设置页维护；登录页与门户在认证前调用 load() 拉取，
 * 拉取失败时回退内置默认值，保证页面在任何环境下都能正常渲染品牌区。
 */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { api, type SystemSettings } from '@/api'

const DEFAULTS: SystemSettings = {
  platformName: '万象智合',
  platformSubtitle: 'OmniSynth',
  logo: '',
  loginVisual: '',
  loginSlogan: '',
  footerText: '',
  beianNo: '',
  contactEmail: '',
  updatedAt: ''
}

export const useSettingsStore = defineStore('settings', () => {
  const data = ref<SystemSettings>({ ...DEFAULTS })
  const loaded = ref(false)
  let loading: Promise<void> | null = null

  /** 平台名称首字：LOGO 未设置时品牌区的回退字符 */
  const logoChar = computed(() => (data.value.platformName || '万').slice(0, 1))
  /** 页脚版权行：优先使用自定义文案，否则按名称生成默认文案 */
  const copyright = computed(() =>
    data.value.footerText || `© 2026 ${data.value.platformName} ${data.value.platformSubtitle} · 智能体研发应用管理平台`
  )

  /** 拉取设置；并发调用复用同一请求，失败静默回退默认值 */
  async function load(force = false): Promise<void> {
    if (loaded.value && !force) return
    if (loading) return loading
    loading = api.settings()
      .then(s => {
        data.value = s
        loaded.value = true
      })
      .catch(() => { /* 后端不可用时保持默认品牌，不打断页面 */ })
      .finally(() => { loading = null })
    return loading
  }

  /** 保存设置（系统设置页专用），成功后同步本地状态 */
  async function update(payload: Partial<SystemSettings>): Promise<SystemSettings> {
    const saved = await api.updateSettings(payload)
    data.value = saved
    loaded.value = true
    return saved
  }

  return { data, loaded, logoChar, copyright, load, update }
})
