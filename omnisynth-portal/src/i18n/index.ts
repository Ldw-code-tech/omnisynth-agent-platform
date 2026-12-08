import { ref } from 'vue'

/**
 * 轻量国际化。
 *
 * <p>不引入额外依赖，覆盖应用外壳（搜索、通知、用户菜单等全局文案）；
 * 业务页面文案保持中文，后续可按同一字典扩展。</p>
 */
export type Locale = 'zh-CN' | 'en-US'

const STORAGE_KEY = 'omnisynth:locale'

export const locale = ref<Locale>(
  (localStorage.getItem(STORAGE_KEY) as Locale) === 'en-US' ? 'en-US' : 'zh-CN'
)

const messages: Record<Locale, Record<string, string>> = {
  'zh-CN': {
    search: '全局搜索：智能体 / 工作流 / 知识库',
    notifications: '消息通知',
    unread: '条未读',
    markAllRead: '全部已读',
    noticeLoading: '正在加载通知…',
    noticeEmpty: '暂无新的通知',
    viewTodo: '查看我的待办 →',
    portal: '返回门户',
    myWork: '我的工作',
    switchAccount: '切换账号',
    logout: '退出登录',
    language: '语言',
    theme: '主题',
    themeLight: '浅色',
    themeDark: '深色',
    themeAuto: '跟随系统',
    changeAvatar: '更换头像',
    userInfo: '用户信息',
    profileSaved: '用户信息已更新',
    refresh: '刷新页面',
    fullscreen: '全屏',
    exitFullscreen: '退出全屏',
    online: '在线'
  },
  'en-US': {
    search: 'Search agents / workflows / knowledge',
    notifications: 'Notifications',
    unread: 'unread',
    markAllRead: 'Mark all read',
    noticeLoading: 'Loading notifications…',
    noticeEmpty: 'No new notifications',
    viewTodo: 'View my tasks →',
    portal: 'Back to portal',
    myWork: 'My work',
    switchAccount: 'Switch account',
    logout: 'Sign out',
    language: 'Language',
    theme: 'Theme',
    themeLight: 'Light',
    themeDark: 'Dark',
    themeAuto: 'System',
    changeAvatar: 'Change avatar',
    userInfo: 'User info',
    profileSaved: 'Profile updated',
    refresh: 'Refresh',
    fullscreen: 'Fullscreen',
    exitFullscreen: 'Exit fullscreen',
    online: 'Online'
  }
}

export function t(key: string): string {
  return messages[locale.value][key] ?? key
}

export function setLocale(next: Locale) {
  locale.value = next
  localStorage.setItem(STORAGE_KEY, next)
}
