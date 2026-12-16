<template>
  <!--
    公共门户（Public Portal）
    ------------------------------------------------------------------
    1. 访问路径 /portal，无需登录即可浏览，是平台对外统一入口；
    2. 内容口径来自工作区 portal.html（Hero / 核心能力 / 智能体超市 / 关于平台 / 页脚）；
    3. 视觉沿用门户浅色明亮口径：白底 + 品牌蓝紫渐变 + 轻阴影 + 柔和动效，
       与登录后控制台（Arco 浅色主题）保持统一，避免深浅色来回跳变；
    4. 智能体超市直接复用 api.listAgents()，与登录后的控制台广场同源，
       避免门户与控制台出现两套数据；
    5. 页面按区块拆分为 components/ 下的子组件，本文件只保留数据加载、
       筛选状态与跳转链路，样式以 portal-shared.scss 承载跨区块共享部分。
  -->
  <div class="portal">
    <PortalNav
      v-model:keyword="keyword"
      :active-nav="activeNav"
      :platform-name="settings.data.platformName"
      :subtitle="settings.data.platformSubtitle || ''"
      :logo-char="settings.logoChar"
      :logo="settings.data.logo"
      :logged-in="user.isLoggedIn"
      :name="user.name"
      :avatar="user.avatar || ''"
      @scroll-to="scrollTo"
      @search="goMall"
      @login="goLogin"
      @logout="logout"
      @console="enterConsole"
    />

    <PortalHero :stats="stats" @scroll-to="scrollTo" @console="enterConsole" />

    <PortalMarquee />

    <PortalCapabilities @scroll-to="scrollTo" @console="enterConsole" />

    <PortalAgentMall
      v-model:tab="mallTab"
      v-model:scene="scene"
      v-model:domain="domainFilter"
      v-model:keyword="keyword"
      :agents="filteredAgents"
      :loading="loading"
      :scene-options="sceneOptions"
      :domain-options="domainOptions"
      :gen-count="genCount"
      :pro-count="proCount"
      @scroll-to="scrollTo"
      @console="enterConsole"
      @open="openDetail"
      @use="useAgent"
    />

    <PortalAbout />

    <PortalInterest @scroll-to="scrollTo" @console="enterConsole" />

    <PortalFooter
      :platform-name="settings.data.platformName"
      :subtitle="settings.data.platformSubtitle || ''"
      :logo-char="settings.logoChar"
      :logo="settings.data.logo"
      :copyright="settings.copyright"
      :beian-no="settings.data.beianNo"
      @scroll-to="scrollTo"
      @module="goModule"
    />

    <PortalAgentDialog :agent="detail" :gradient="detailGradient" @close="detail = null" @use="useAgent" />
  </div>
</template>

<script setup lang="ts">
/**
 * 门户页逻辑
 * - 数据：智能体列表与平台指标均来自后端接口，与控制台同源；
 * - 分类：以智能体创建时落库的业务分类为准，职能类为通用智能体，细分行业领域为专业智能体；
 * - 动效：IntersectionObserver 驱动滚动渐入，requestAnimationFrame 驱动数字增长；
 * - 链路：未登录点击「进入控制台」跳到登录页并携带 redirect，登录后直达控制台首页。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import { useSettingsStore } from '@/stores/settings'
import type { Agent } from '@/types'
import PortalNav from './components/PortalNav.vue'
import PortalHero from './components/PortalHero.vue'
import PortalMarquee from './components/PortalMarquee.vue'
import PortalCapabilities from './components/PortalCapabilities.vue'
import PortalAgentMall from './components/PortalAgentMall.vue'
import PortalAbout from './components/PortalAbout.vue'
import PortalInterest from './components/PortalInterest.vue'
import PortalFooter from './components/PortalFooter.vue'
import PortalAgentDialog from './components/PortalAgentDialog.vue'
import { NAV_LINKS, avatarGradient } from './components/constants'

const router = useRouter()
const user = useUserStore()
const settings = useSettingsStore()

/* ============ 状态 ============ */
const agents = ref<Agent[]>([])
const loading = ref(true)
const mallTab = ref<'pro' | 'gen'>('gen')
const scene = ref('')
const domainFilter = ref('')
const keyword = ref('')
const activeNav = ref('top')
const detail = ref<Agent | null>(null)

const stats = reactive({ online: 0, calls: 0, rate: 0, pendingHitl: 0 })
/** 门户统计轮询句柄：与控制台共用同一统计接口，卸载时释放 */
let statsTimer: number | undefined

/* ============ 分类与筛选 ============ */
/** 分类以落库的业务分类为准，而不是按形态临时推断：职能类为通用，细分行业领域为专业 */
function isPro(a: Agent) {
  return a.agentType === '专业智能体'
}

const proCount = computed(() => agents.value.filter(isPro).length)
const genCount = computed(() => agents.value.filter(a => !isPro(a)).length)

const sceneOptions = computed(() => ['全部场景', ...Array.from(new Set(agents.value.map(a => a.group)))])
const domainOptions = computed(() => Array.from(new Set(agents.value.map(a => a.domain))))

const filteredAgents = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return agents.value.filter(a => {
    if (mallTab.value === 'pro' ? !isPro(a) : isPro(a)) return false
    if (scene.value && a.group !== scene.value) return false
    if (domainFilter.value && a.domain !== domainFilter.value) return false
    if (kw) {
      const text = `${a.name}${a.group}${a.form}${a.description}${a.domain}`.toLowerCase()
      if (!text.includes(kw)) return false
    }
    return true
  })
})

const detailGradient = computed(() => {
  const idx = detail.value ? agents.value.findIndex(a => a.id === detail.value?.id) : 0
  return avatarGradient(Math.max(idx, 0))
})

/* ============ 导航与链路 ============ */
function scrollTo(id: string) {
  if (id === 'top') {
    window.scrollTo({ top: 0, behavior: 'smooth' })
    return
  }
  document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function goMall() {
  if (keyword.value.trim()) scene.value = ''
  scrollTo('mall')
}

function goLogin() {
  router.push({ path: '/login', query: { redirect: '/home' } })
}

/** 退出登录：清空会话并停留在门户（页面随登录态自动切回「登录」按钮） */
async function logout() {
  user.logout()
  Message.success('已退出登录')
}

/** 已登录直接进控制台，未登录跳登录页并回跳控制台首页 */
function enterConsole() {
  if (user.isLoggedIn) router.push('/home')
  else router.push({ path: '/login', query: { redirect: '/home' } })
}

/** 页脚模块链接：已登录直达控制台对应页面，未登录先登录并回跳目标页 */
function goModule(path: string) {
  if (user.isLoggedIn) router.push(path)
  else router.push({ path: '/login', query: { redirect: path } })
}

/**
 * 「立即使用」：先校验登录态，未登录跳登录页并带回跳地址；
 * 已登录直接进入该智能体的在线使用页（对话问答 / 流程执行由智能体形态自动判定）。
 */
function useAgent(a: Agent) {
  detail.value = null
  const path = `/portal/agent/${encodeURIComponent(a.id)}`
  if (!user.isLoggedIn) {
    Message.info('请先登录，登录后即可在线使用该智能体')
    router.push({ path: '/login', query: { redirect: path } })
    return
  }
  router.push(path)
}

function openDetail(a: Agent) {
  detail.value = a
}

/* ============ 动效 ============ */
let revealObserver: IntersectionObserver | null = null
const rafIds: number[] = []

/** 数字增长：easeOutCubic，避免首屏静态数字缺乏“实时感” */
function countUp(key: keyof typeof stats, target: number, duration = 1400) {
  const start = performance.now()
  const tick = (now: number) => {
    const p = Math.min((now - start) / duration, 1)
    const eased = 1 - Math.pow(1 - p, 3)
    stats[key] = Number((target * eased).toFixed(1))
    if (p < 1) rafIds.push(requestAnimationFrame(tick))
  }
  rafIds.push(requestAnimationFrame(tick))
}

/** 滚动时高亮导航；以各区块顶部距视口 140px 为基准 */
function onScroll() {
  const ids = NAV_LINKS.map(l => l.id)
  let current = 'top'
  for (const id of ids) {
    if (id === 'top') continue
    const el = document.getElementById(id)
    if (el && el.getBoundingClientRect().top <= 140) current = id
  }
  activeNav.value = current
}

onMounted(async () => {
  // 登录前即可拉取平台品牌设置（名称 / LOGO / 页脚 / 备案号），失败时回退默认值
  settings.load()
  // 滚动渐入：一次性观察所有 .reveal 元素
  revealObserver = new IntersectionObserver(
    entries => {
      entries.forEach(entry => {
        if (entry.isIntersecting) {
          entry.target.classList.add('in')
          revealObserver?.unobserve(entry.target)
        }
      })
    },
    { threshold: 0.12, rootMargin: '0px 0px -60px 0px' }
  )
  document.querySelectorAll('.portal .reveal').forEach(el => revealObserver?.observe(el))

  window.addEventListener('scroll', onScroll, { passive: true })

  try {
    const [agentList, aggregate] = await Promise.all([api.listAgents(), api.metrics()])
    // 公共门户只展示已上线智能体：草稿/待审核/灰度中不应对外露出
    agents.value = agentList.filter(a => a.status === '已上线')
    // 首屏数字全部来自后端实时统计：online 与控制台首页使用同一个 /v1/agents/stats 口径
    countUp('online', aggregate.agentsOnline)
    countUp('calls', aggregate.totalRuns / 10000)
    countUp('rate', aggregate.successRate)
    countUp('pendingHitl', aggregate.pendingHitl)
    // 控制台发布/下线后，门户每 30 秒同步一次，避免数量长期不一致
    statsTimer = window.setInterval(async () => {
      try {
        const [list, metrics] = await Promise.all([api.listAgents(), api.metrics()])
        agents.value = list
        stats.online = metrics.agentsOnline
        stats.calls = metrics.totalRuns / 10000
        stats.rate = metrics.successRate
        stats.pendingHitl = metrics.pendingHitl
      } catch {
        // 轮询失败时保留上一帧数据，不打断用户浏览
      }
    }, 30_000)
  } finally {
    loading.value = false
  }
})

onBeforeUnmount(() => {
  revealObserver?.disconnect()
  window.removeEventListener('scroll', onScroll)
  rafIds.forEach(id => cancelAnimationFrame(id))
  if (statsTimer !== undefined) window.clearInterval(statsTimer)
})
</script>

<style lang="scss">
/* 共享的容器、按钮、section、动效与响应式样式在 portal-shared.scss 维护，
   由 main.ts 全局引入（不能写在本文件的 scoped 块内，否则会被加上本组件的 data-v，
   拆出的子组件各自持有不同哈希而导致共享样式全部失配）。 */
</style>
