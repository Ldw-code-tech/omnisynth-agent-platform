/**
 * 公共门户静态内容
 * 说明：导航锚点、生态伙伴、核心能力与首屏柱状图高度均为门户固定文案，
 * 与后端数据无关，集中在此便于子组件复用与后续运营调整。
 */
import { IconApps, IconBook, IconBranch, IconCommand } from '@arco-design/web-vue/es/icon'

/** 吸顶导航锚点：id 与页面区块 id 一一对应 */
export const NAV_LINKS = [
  { id: 'top', label: '首页' },
  { id: 'cap', label: '平台能力' },
  { id: 'mall', label: '智能体超市' },
  { id: 'about', label: '关于平台' }
]

/** 生态伙伴跑马灯文案 */
export const PARTNERS = [
  '企业微信',
  '钉钉',
  '飞书',
  '金蝶',
  '用友',
  '华为云',
  '阿里云',
  '腾讯云',
  '麒麟软件',
  '统信 UOS'
]

/** 核心能力卡片：to 为 mall 时滚动到超市，其余进入控制台 */
export const CAPABILITIES = [
  {
    title: '智能体广场',
    desc: '统一门户与分类检索，找得到、用得上。',
    go: '浏览 57 个场景',
    icon: IconApps,
    bg: '#e8f0ff',
    color: '#165dff',
    to: 'mall'
  },
  {
    title: '工作流编排',
    desc: '可视化拖拽编排，人机协同、全程留痕。',
    go: '进入编排',
    icon: IconBranch,
    bg: '#e8ffea',
    color: '#00b42a',
    to: 'console'
  },
  {
    title: '组件与原子库',
    desc: '知识问答、内容生成、审核检测、数据分析。',
    go: '查看组件',
    icon: IconCommand,
    bg: '#fff3e8',
    color: '#ff7d00',
    to: 'console'
  },
  {
    title: '知识库中心',
    desc: 'RAG 多路召回与重排，带引用溯源与权限隔离。',
    go: '进入知识库',
    icon: IconBook,
    bg: '#f3e8ff',
    color: '#7b61ff',
    to: 'console'
  }
]

/** 首屏实时卡片柱状高度（百分比） */
export const BAR_HEIGHTS = [34, 52, 44, 68, 58, 82, 72]

/** 头像渐变底色：按列表下标轮转，保证同一列表内配色稳定 */
export function avatarGradient(i: number): string {
  const palettes: string[] = [
    'linear-gradient(135deg,#165dff,#7b61ff)',
    'linear-gradient(135deg,#00b42a,#165dff)',
    'linear-gradient(135deg,#ff7d00,#f53f3f)',
    'linear-gradient(135deg,#7b61ff,#ff7ac6)',
    'linear-gradient(135deg,#13c2c2,#165dff)'
  ]
  return palettes[i % palettes.length]!
}

/** 调用量口径：过万折算为「万」，避免卡片数字过长 */
export function formatCalls(n: number) {
  return n >= 10000 ? `${(n / 10000).toFixed(1)} 万` : String(n)
}
