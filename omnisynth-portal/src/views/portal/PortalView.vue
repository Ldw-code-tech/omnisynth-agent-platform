<template>
  <!--
    公共门户（Public Portal）
    ------------------------------------------------------------------
    1. 访问路径 /portal，无需登录即可浏览，是平台对外统一入口；
    2. 内容口径来自工作区 portal.html（Hero / 核心能力 / 智能体超市 / 关于平台 / 页脚）；
    3. 视觉沿用门户浅色明亮口径：白底 + 品牌蓝紫渐变 + 轻阴影 + 柔和动效，
       与登录后控制台（Arco 浅色主题）保持统一，避免深浅色来回跳变；
    4. 智能体超市直接复用 api.listAgents()，与登录后的控制台广场同源，
       避免门户与控制台出现两套数据。
  -->
  <div class="portal">
    <!-- ============ 吸顶导航 ============ -->
    <nav class="pnav">
      <div class="pnav-inner">
        <a class="logo" @click="scrollTo('top')">
          <!-- 有自定义 LOGO 显示图片，否则回退平台名称首字 -->
          <img v-if="settings.data.logo" class="mk mk-img" :src="settings.data.logo" alt="平台 LOGO" />
          <span v-else class="mk">{{ settings.logoChar }}</span>
          <span class="logo-txt">
            <b>{{ settings.data.platformName }}</b>
            <small>{{ settings.data.platformSubtitle ? `${settings.data.platformSubtitle.toUpperCase()} · ` : '' }}智能体应用门户</small>
          </span>
        </a>

        <div class="pnav-links">
          <a
            v-for="l in NAV_LINKS"
            :key="l.id"
            :class="{ on: activeNav === l.id }"
            @click="scrollTo(l.id)"
          >
            {{ l.label }}
          </a>
        </div>

        <div class="pnav-right">
          <div class="pnav-search">
            <icon-search :size="15" />
            <input
              v-model="keyword"
              placeholder="搜索智能体 / 场景…"
              @keyup.enter="goMall"
            />
          </div>
          <!-- 登录态感知：已登录展示用户信息（头像 + 姓名 + 下拉），未登录展示登录按钮 -->
          <a-dropdown v-if="user.isLoggedIn" trigger="hover" position="br">
            <button class="pbtn ghost user-chip" @click="enterConsole">
              <img v-if="user.avatar" :src="user.avatar" class="user-avatar" alt="" />
              <span v-else class="user-avatar user-avatar-fallback">{{ user.name.slice(0, 1) }}</span>
              <span class="user-name">{{ user.name }}</span>
              <icon-down :size="13" />
            </button>
            <template #content>
              <a-doption @click="logout">退出登录</a-doption>
            </template>
          </a-dropdown>
          <button v-else class="pbtn ghost" @click="goLogin">登录</button>
          <button class="pbtn primary" @click="enterConsole">
            <icon-export :size="15" />
            进入控制台
          </button>
        </div>
      </div>
    </nav>

    <!-- ============ Hero 首屏 ============ -->
    <header id="top" class="hero">
      <div class="hero-bg" aria-hidden="true">
        <span class="orb orb-blue" />
        <span class="orb orb-purple" />
        <span class="dot-mask" />
      </div>

      <div class="wrap hero-grid">
        <div class="hero-left">
          <h1 class="reveal" style="--d: 80ms">
            将<em>专属</em>数字员工<br />
            装进一套<em>可管理</em>的智能体应用平台
          </h1>
          <p class="lead reveal" style="--d: 150ms">
            万象智合 OmniSynth 面向中小企业与各类组织，以智能体分类管理为核心、公共组件复用为支撑、MCP
            标准协议统一接入，让智能能力像水电一样即取即用。
          </p>
          <div class="cta reveal" style="--d: 220ms">
            <button class="pbtn primary lg" @click="scrollTo('mall')">
              <icon-thunderbolt :size="16" />
              免费开通
            </button>
            <button class="pbtn outline lg" @click="enterConsole">
              进入控制台
              <icon-arrow-right :size="16" />
            </button>
          </div>
          <div class="hero-meta reveal" style="--d: 290ms">
            <span><b>9</b> 大业务域</span>
            <i />
            <span><b>4</b> 类原子组件</span>
            <i />
            <span><b>全量</b> 运行记录审计</span>
          </div>
        </div>

        <div class="hero-right reveal" style="--d: 180ms">
          <div class="live-card">
            <div class="live-head">
              <span class="live-flag"><span class="live-dot" />LIVE 实时运行中</span>
              <span class="live-caption">数据每 5 秒刷新</span>
            </div>

            <div class="live-title">
              <span class="live-ic"><icon-robot :size="22" /></span>
              <div>
                <b>企业级智能体底座</b>
                <span>研发 · 编排 · 治理 · 运营 一体化</span>
              </div>
            </div>

            <div class="live-bars" aria-hidden="true">
              <i v-for="(h, i) in BAR_HEIGHTS" :key="i" :style="{ height: h + '%', animationDelay: i * 120 + 'ms' }" />
            </div>

            <div class="live-metrics">
              <div class="lv-kv">
                <span>已上线智能体</span>
                <b>{{ stats.online.toFixed(0) }}</b>
              </div>
              <div class="lv-kv">
                <span>累计运行总量</span>
                <b>{{ stats.calls.toFixed(1) }}<i> 万次</i></b>
              </div>
              <div class="lv-kv">
                <span>平均成功率</span>
                <b>{{ stats.rate.toFixed(1) }}<i> %</i></b>
              </div>
              <div class="lv-kv">
                <span>待人工确认</span>
                <b>{{ stats.pendingHitl.toFixed(0) }}<i> 项</i></b>
              </div>
            </div>
          </div>
        </div>
      </div>
    </header>

    <!-- ============ 合作伙伴跑马灯 ============ -->
    <section class="marquee" aria-label="生态伙伴">
      <div class="marquee-track">
        <span v-for="(b, i) in [...PARTNERS, ...PARTNERS]" :key="i">{{ b }}</span>
      </div>
    </section>

    <!-- ============ 核心能力 ============ -->
    <section id="cap" class="sec">
      <div class="wrap">
        <div class="sec-head reveal">
          <span class="eyebrow">CORE CAPABILITIES</span>
          <h2>核心产品能力</h2>
          <p>从智能体研发到运营治理，四大核心能力支撑组织智能化落地全链路。</p>
        </div>
        <div class="cap-grid">
          <div
            v-for="(c, i) in CAPABILITIES"
            :key="c.title"
            class="cap reveal"
            :style="{ '--d': i * 90 + 'ms' }"
            @click="c.to === 'mall' ? scrollTo('mall') : enterConsole()"
          >
            <span class="cap-ic" :style="{ background: c.bg, color: c.color }">
              <component :is="c.icon" :size="22" />
            </span>
            <b>{{ c.title }}</b>
            <span class="cap-desc">{{ c.desc }}</span>
            <span class="cap-go">{{ c.go }}<icon-arrow-right :size="13" /></span>
          </div>
        </div>
      </div>
    </section>

    <!-- ============ 智能体超市 ============ -->
    <section id="mall" class="sec mall-sec">
      <div class="wrap">
        <div class="mall-head reveal">
          <div class="txt">
            <div class="crumb"><a @click="scrollTo('top')">首页</a> / 智能体超市</div>
            <h2>智能体超市</h2>
            <p>
              已上架多款企业级智能体，按「通用智能体」与「专业智能体」分类：
              通用即点即用、自动跳转；专业按用量计费、支持规模生产。
            </p>
          </div>
          <div class="mall-search">
            <div class="inp">
              <icon-search :size="15" />
              <input ref="mallSearchRef" v-model="keyword" placeholder="搜索应用名称或场景" />
            </div>
            <button class="grad-btn" @click="focusMallSearch">
              <icon-command :size="15" />
              按场景筛选应用
            </button>
          </div>
        </div>

        <div class="tabs reveal">
          <button :class="{ on: mallTab === 'gen' }" @click="mallTab = 'gen'">
            通用智能体
            <em>{{ genCount }}</em>
          </button>
          <button :class="{ on: mallTab === 'pro' }" @click="mallTab = 'pro'">
            专业智能体
            <em>{{ proCount }}</em>
          </button>
        </div>

        <div class="mall-body">
          <aside class="filter reveal">
            <div class="ft">业务场景</div>
            <div
              v-for="s in sceneOptions"
              :key="s"
              class="opt"
              :class="{ on: (scene || '全部场景') === s }"
              @click="scene = s === '全部场景' ? '' : s"
            >
              <span class="rd" />{{ s }}
            </div>
            <div class="fsep" />
            <div class="ft">业务域</div>
            <select v-model="domainFilter" class="fselect">
              <option value="">全部业务域</option>
              <option v-for="d in domainOptions" :key="d" :value="d">{{ d }}</option>
            </select>
            <div class="tip-card">
              <b>找不到合适应用？</b>
              <p>提交定制需求，我们将在 15 个工作日内完成定制智能体交付。</p>
              <button class="pbtn primary sm" @click="enterConsole">提交定制需求</button>
            </div>
          </aside>

          <div class="mall-main">
            <div v-if="loading" class="agent-grid">
              <div v-for="n in 6" :key="n" class="acard skeleton">
                <span class="sk-av" /><span class="sk-line w60" /><span class="sk-line" /><span class="sk-line w80" />
              </div>
            </div>

            <div v-else-if="filteredAgents.length" class="agent-grid">
              <article
                v-for="(a, i) in filteredAgents"
                :key="a.id"
                class="acard"
                :style="{ animationDelay: Math.min(i, 8) * 55 + 'ms' }"
                @click="openDetail(a)"
              >
                <div class="ah">
                  <span class="av" :style="{ background: avatarGradient(i) }">{{ a.name.slice(0, 1) }}</span>
                  <div class="ah-t">
                    <b>{{ a.name }}</b>
                    <span>{{ a.group }} · {{ a.form }}</span>
                  </div>
                  <span class="ah-badge" :class="isPro(a) ? 'pro' : 'gen'">{{ isPro(a) ? '专业' : '通用' }}</span>
                </div>
                <p class="ad">{{ a.description }}</p>
                <div class="tags">
                  <span class="g">{{ isPro(a) ? '按用量开通' : '即点即用' }}</span>
                  <span v-if="a.hitl" class="w">HITL</span>
                  <span>{{ a.successRate }}% 成功率</span>
                </div>
                <div class="afoot">
                  <span class="calls"><b>{{ formatCalls(a.calls) }}</b> 次调用</span>
                  <button class="pbtn primary sm" @click.stop="useAgent(a)">
                    {{ isPro(a) ? '按用量开通' : '立即使用' }}
                  </button>
                </div>
              </article>
            </div>

            <div v-else class="empty">
              未找到匹配的智能体，试试调整筛选或
              <a @click="enterConsole">提交定制需求</a>
            </div>

            <div class="compare">
              <div class="cmp reveal">
                <div class="ct"><span class="cmp-ic gen"><icon-check :size="16" /></span><b>通用智能体 · 即点即用</b></div>
                <p>面向通用问答、信息检索与日常辅助，开箱即用。</p>
                <ul>
                  <li><icon-check :size="14" />使用方式：即点即用、自动跳转</li>
                  <li><icon-check :size="14" />计费：按席位 / 包年包月</li>
                </ul>
              </div>
              <div class="cmp pro reveal" style="--d: 90ms">
                <div class="ct"><span class="cmp-ic pro"><icon-apps :size="16" /></span><b>专业智能体 · 按量开通</b></div>
                <p>面向专业任务与规模化生产，支持流程执行与系统集成。</p>
                <ul>
                  <li><icon-check :size="14" />使用方式：按用量开通、API 集成</li>
                  <li><icon-check :size="14" />计费：按调用量 / 计费点</li>
                </ul>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- ============ 关于平台 ============ -->
    <section id="about" class="sec alt">
      <div class="wrap about">
        <div class="pic reveal">
          <div class="orbit">
            <span class="ring r1" />
            <span class="ring r2" />
            <span class="ring r3" />
            <span class="core"><icon-robot :size="30" /></span>
            <span class="node n1" /><span class="node n2" /><span class="node n3" /><span class="node n4" />
          </div>
        </div>
        <div class="about-txt">
          <span class="eyebrow reveal">ABOUT OMNISYNTH</span>
          <h2 class="reveal" style="--d: 60ms">一个平台，承载组织全部<br />智能体研发与运营</h2>
          <p class="reveal" style="--d: 120ms">
            万象智合 OmniSynth 以「智能体分类管理」为核心，将会议协同、知识问答、通知中枢、文档写作、合同用印、任务督办、客户服务、舆情与人事行政等 9
            大业务域场景，沉淀为可编排、可治理、可扩展的标准化产品。
          </p>
          <p class="reveal" style="--d: 170ms">
            依托 MCP 标准协议统一服务接入与原子组件复用，平台让每一个智能体都能被看见、被调用、被治理、被度量。
          </p>
          <div class="nums reveal" style="--d: 220ms">
            <div class="num"><b>57</b><span>标准化业务场景</span></div>
            <div class="num"><b>9</b><span>业务域全覆盖</span></div>
            <div class="num"><b>4</b><span>原子组件大类</span></div>
          </div>
        </div>
      </div>
    </section>

    <!-- ============ 您可能感兴趣 ============ -->
    <section id="more" class="sec">
      <div class="wrap">
        <div class="sec-head reveal">
          <span class="eyebrow">YOU MAY ALSO LIKE</span>
          <h2>您可能感兴趣</h2>
          <p>进入控制台，探索智能体研发、编排、治理与运营的完整能力。</p>
        </div>
        <div class="interest-grid">
          <a class="interest reveal" @click="scrollTo('mall')">
            <span class="in-ic blue"><icon-apps :size="22" /></span>
            <b>智能体广场</b>
            <p>统一门户与分类检索，57 个场景一键直达。</p>
            <span class="go">立即浏览 <icon-arrow-right :size="13" /></span>
          </a>
          <a class="interest reveal" style="--d: 90ms" @click="enterConsole">
            <span class="in-ic green"><icon-bar-chart :size="22" /></span>
            <b>运营数据大屏</b>
            <p>实时观测调用量、成功率与治理指标。</p>
            <span class="go">进入控制台 <icon-arrow-right :size="13" /></span>
          </a>
          <a class="interest reveal" style="--d: 180ms" @click="enterConsole">
            <span class="in-ic orange"><icon-safe :size="22" /></span>
            <b>治理与安全</b>
            <p>观测、权限、安全与运营后台一体化治理。</p>
            <span class="go">进入控制台 <icon-arrow-right :size="13" /></span>
          </a>
        </div>
      </div>
    </section>

    <!-- ============ 页脚 ============ -->
    <footer class="pfooter">
      <div class="wrap">
        <div class="fcols">
          <div class="fbrand">
            <div class="brand">
              <img v-if="settings.data.logo" class="mk mk-img" :src="settings.data.logo" alt="平台 LOGO" />
              <span v-else class="mk">{{ settings.logoChar }}</span>
              <b>{{ settings.data.platformName }} {{ settings.data.platformSubtitle }}</b>
            </div>
            <p>面向企业与开发者的智能体研发应用管理平台，让智能能力像水电一样即取即用。</p>
          </div>
          <div>
            <h4>产品服务</h4>
            <ul>
              <li><a @click="scrollTo('mall')">智能体超市</a></li>
              <li><a @click="goModule('/create/workflows')">工作流编排</a></li>
              <li><a @click="goModule('/developer/components')">组件中心</a></li>
              <li><a @click="goModule('/create/knowledge')">知识库中心</a></li>
            </ul>
          </div>
          <div>
            <h4>开发者</h4>
            <ul>
              <li><a @click="goModule('/docs/api')">API 接入文档</a></li>
              <li><a @click="goModule('/docs/toolchain')">镜像与工具链</a></li>
              <li><a @click="goModule('/developer/mcp')">MCP 服务网关</a></li>
              <li><a @click="goModule('/docs/sla')">服务等级协议</a></li>
            </ul>
          </div>
          <div>
            <h4>支持与合规</h4>
            <ul>
              <!-- 等保三级测评暂未开放线上入口，先保留文字占位 -->
              <li><span class="nolink">等保三级测评</span></li>
              <li><a @click="goModule('/docs/security')">数据安全承诺</a></li>
              <li><a @click="goModule('/docs/terms')">服务条款</a></li>
              <li><a @click="goModule('/docs/invoice')">发票与合同流程</a></li>
            </ul>
          </div>
        </div>
        <div class="fcopy">
          <span>{{ settings.copyright }}</span>
          <span v-if="settings.data.beianNo">{{ settings.data.beianNo }}</span>
          <span>运行数据实时同步 · 全流程留痕</span>
        </div>
      </div>
    </footer>

    <!-- ============ 智能体详情弹层 ============ -->
    <div v-if="detail" class="p-mask" @click.self="detail = null">
      <div class="p-dialog">
        <div class="dlg-head">
          <span class="av lg" :style="{ background: detailGradient }">{{ detail.name.slice(0, 1) }}</span>
          <div>
            <h3>{{ detail.name }}</h3>
            <span>{{ detail.group }} · {{ detail.form }}</span>
          </div>
          <button class="dlg-close" @click="detail = null"><icon-close :size="16" /></button>
        </div>
        <p class="dlg-desc">{{ detail.description }}</p>
        <div class="dlist">
          <div class="kv"><span>分类</span><b>{{ isPro(detail) ? '专业智能体 · 按量开通' : '通用智能体 · 即点即用' }}</b></div>
          <div class="kv"><span>业务域</span><b>{{ detail.domain }}</b></div>
          <div class="kv"><span>成功率</span><b>{{ detail.successRate }}%</b></div>
          <div class="kv"><span>累计调用</span><b>{{ formatCalls(detail.calls) }} 次</b></div>
          <div class="kv"><span>责任人</span><b>{{ detail.owner }}</b></div>
          <div class="kv"><span>能力标签</span><b>{{ detail.capabilities.slice(0, 3).join(' / ') }}</b></div>
          <div class="kv"><span>人工确认</span><b>{{ detail.hitl ? '强制 HITL' : '无需人工确认' }}</b></div>
        </div>
        <div class="dlg-foot">
          <button class="pbtn ghost" @click="detail = null">取消</button>
          <button class="pbtn primary" @click="useAgent(detail)">
            {{ isPro(detail) ? '按用量开通' : '立即使用' }}
            <icon-arrow-right :size="14" />
          </button>
        </div>
      </div>
    </div>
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
import {
  IconApps, IconArrowRight, IconBarChart, IconBook, IconBranch, IconCheck,
  IconClose, IconCommand, IconDown, IconExport, IconRobot, IconSafe, IconSearch,
  IconThunderbolt
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import { useSettingsStore } from '@/stores/settings'
import type { Agent } from '@/types'

const router = useRouter()
const user = useUserStore()
const settings = useSettingsStore()

/* ============ 静态内容 ============ */
const NAV_LINKS = [
  { id: 'top', label: '首页' },
  { id: 'cap', label: '平台能力' },
  { id: 'mall', label: '智能体超市' },
  { id: 'about', label: '关于平台' }
]

const PARTNERS = ['企业微信', '钉钉', '飞书', '金蝶', '用友', '华为云', '阿里云', '腾讯云', '麒麟软件', '统信 UOS']

const CAPABILITIES = [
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

const BAR_HEIGHTS = [34, 52, 44, 68, 58, 82, 72]

/* ============ 状态 ============ */
const agents = ref<Agent[]>([])
const loading = ref(true)
const mallTab = ref<'pro' | 'gen'>('gen')
const scene = ref('')
const domainFilter = ref('')
const keyword = ref('')
const activeNav = ref('top')
const detail = ref<Agent | null>(null)
const mallSearchRef = ref<HTMLInputElement | null>(null)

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

function avatarGradient(i: number) {
  const palettes = [
    'linear-gradient(135deg,#165dff,#7b61ff)',
    'linear-gradient(135deg,#00b42a,#165dff)',
    'linear-gradient(135deg,#ff7d00,#f53f3f)',
    'linear-gradient(135deg,#7b61ff,#ff7ac6)',
    'linear-gradient(135deg,#13c2c2,#165dff)'
  ]
  return palettes[i % palettes.length]
}

function formatCalls(n: number) {
  return n >= 10000 ? `${(n / 10000).toFixed(1)} 万` : String(n)
}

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

function focusMallSearch() {
  scrollTo('mall')
  window.setTimeout(() => mallSearchRef.value?.focus(), 420)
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
function useAgent(a?: Agent | null) {
  const target = a || detail.value
  detail.value = null
  if (!target) { enterConsole(); return }
  const path = `/portal/agent/${encodeURIComponent(target.id)}`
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

<style scoped>
/* ================= 设计变量：浅色明亮口径 ================= */
.portal {
  --p-bg: #f5f7fb;
  --p-card: #ffffff;
  --p-line: #e5e6eb;
  --p-line-soft: #f2f3f5;
  --p-ink: #1d2129;
  --p-sub: #4e5969;
  --p-dim: #86909c;
  --p-blue: #165dff;
  --p-purple: #7b61ff;
  --p-blue-soft: #e8f0ff;
  --p-purple-soft: #f3e8ff;
  --p-orange-soft: #fff3e8;
  --p-blue-line: #d6e2ff;
  --p-nav-bg: rgba(255, 255, 255, 0.86);
  --p-grad: linear-gradient(135deg, #165dff, #7b61ff);
  --p-shadow: 0 2px 10px rgba(29, 33, 41, 0.06);
  --p-shadow-lg: 0 14px 40px rgba(29, 33, 41, 0.14);
  --p-radius: 16px;

  min-height: 100vh;
  background: var(--p-bg);
  color: var(--p-ink);
  overflow-x: hidden;
  font-family: 'PingFang SC', 'Microsoft YaHei', 'Helvetica Neue', Arial, sans-serif;
}

.wrap {
  width: 100%;
  max-width: 1220px;
  margin: 0 auto;
  padding: 0 24px;
}

/* ================= 导航 ================= */
.pnav {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 100;
  background: var(--p-nav-bg);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--p-line);
}

/* 深色主题：门户复用控制台主题，避免从控制台返回门户时出现亮色跳变 */
html[data-theme='dark'] .portal {
  --p-bg: var(--color-bg-1);
  --p-card: var(--color-bg-2);
  --p-line: var(--color-border-2);
  --p-line-soft: var(--color-fill-2);
  --p-ink: var(--color-text-1);
  --p-sub: var(--color-text-2);
  --p-dim: var(--color-text-3);
  --p-blue-soft: rgba(22, 93, 255, 0.18);
  --p-purple-soft: rgba(123, 97, 255, 0.18);
  --p-orange-soft: rgba(255, 125, 0, 0.16);
  --p-blue-line: rgba(22, 93, 255, 0.45);
  --p-nav-bg: rgba(23, 23, 26, 0.86);
  --p-shadow: 0 2px 10px rgba(0, 0, 0, 0.35);
  --p-shadow-lg: 0 14px 40px rgba(0, 0, 0, 0.5);
}
html[data-theme='dark'] .portal .hero {
  background:
    radial-gradient(900px 420px at 6% -10%, rgba(22, 93, 255, 0.16) 0%, transparent 60%),
    radial-gradient(760px 420px at 96% 0%, rgba(123, 97, 255, 0.14) 0%, transparent 55%),
    linear-gradient(180deg, #191b22 0%, var(--color-bg-1) 100%);
}
html[data-theme='dark'] .portal .pic {
  background:
    radial-gradient(360px 200px at 20% 15%, rgba(22, 93, 255, 0.16), transparent 70%),
    radial-gradient(360px 220px at 82% 82%, rgba(123, 97, 255, 0.14), transparent 70%),
    var(--color-bg-2);
  border-color: var(--color-border-2);
}
.pnav-inner {
  max-width: 1220px;
  margin: 0 auto;
  height: 64px;
  padding: 0 24px;
  display: flex;
  align-items: center;
  gap: 26px;
}
.logo {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  flex: 0 0 auto;
}
.mk {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: var(--p-grad);
  color: #fff;
  font-size: 16px;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(22, 93, 255, 0.28);
}
/* 自定义 LOGO 图片：占满品牌位并保持比例 */
.mk-img {
  object-fit: contain;
}
.logo-txt {
  display: flex;
  flex-direction: column;
  line-height: 1.2;
}
.logo-txt b {
  font-size: 16.5px;
  letter-spacing: 0.4px;
}
.logo-txt small {
  font-size: 9.5px;
  color: var(--p-dim);
  letter-spacing: 1.2px;
}
.pnav-links {
  display: flex;
  align-items: center;
  gap: 4px;
}
.pnav-links a {
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 14px;
  color: var(--p-sub);
  cursor: pointer;
  transition: 0.18s;
  white-space: nowrap;
}
.pnav-links a:hover {
  color: var(--p-blue);
  background: var(--p-blue-soft);
}
.pnav-links a.on {
  color: var(--p-blue);
  font-weight: 600;
  background: var(--p-blue-soft);
}
.pnav-right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 10px;
}
.pnav-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  width: 230px;
  padding: 0 14px;
  border-radius: 999px;
  background: var(--p-line-soft);
  border: 1px solid transparent;
  color: var(--p-dim);
  transition: 0.18s;
}
.pnav-search:focus-within {
  background: var(--panel-bg);
  border-color: var(--p-blue);
  box-shadow: 0 0 0 3px #e8f0ff;
}
.pnav-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--p-ink);
  font-size: 13px;
}
.pnav-search input::placeholder {
  color: var(--p-dim);
}

/* ================= 按钮 ================= */
.pbtn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  height: 38px;
  padding: 0 18px;
  border: none;
  border-radius: 999px;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  transition: 0.18s;
  white-space: nowrap;
  font-family: inherit;
}
.pbtn.primary {
  background: var(--p-grad);
  color: #fff;
  box-shadow: 0 6px 16px rgba(22, 93, 255, 0.26);
}
.pbtn.primary:hover {
  transform: translateY(-1px);
  filter: brightness(1.06);
  box-shadow: 0 10px 24px rgba(22, 93, 255, 0.34);
}
.pbtn.ghost {
  background: transparent;
  color: var(--p-sub);
}
/* 登录态用户信息条：头像 + 姓名 + 下拉指示 */
.user-chip {
  gap: 8px;
}
.user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
}
.user-avatar-fallback {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--p-grad);
  color: #fff;
  font-size: 12.5px;
  font-weight: 700;
}
.user-name {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.pbtn.ghost:hover {
  color: var(--p-ink);
  background: var(--p-line-soft);
}
.pbtn.outline {
  background: var(--panel-bg);
  color: var(--p-ink);
  border: 1px solid var(--p-line);
}
.pbtn.outline:hover {
  border-color: var(--p-blue-line);
  color: var(--p-blue);
}
.pbtn.sm {
  height: 32px;
  padding: 0 14px;
  font-size: 12.5px;
  border-radius: 8px;
}
.pbtn.lg {
  height: 46px;
  padding: 0 26px;
  font-size: 15px;
  border-radius: 10px;
}

/* ================= Hero ================= */
.hero {
  position: relative;
  padding: 136px 0 88px;
  overflow: hidden;
  background:
    radial-gradient(900px 420px at 6% -10%, #dce7ff 0%, rgba(220, 231, 255, 0) 60%),
    radial-gradient(760px 420px at 96% 0%, #ece2ff 0%, rgba(236, 226, 255, 0) 55%),
    linear-gradient(180deg, #f3f6ff 0%, #f5f7fb 100%);
}
.hero-bg {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(70px);
  opacity: 0.5;
  animation: drift 18s ease-in-out infinite alternate;
}
.orb-blue {
  width: 480px;
  height: 480px;
  top: -200px;
  left: -120px;
  background: radial-gradient(circle, rgba(120, 160, 255, 0.5), transparent 68%);
}
.orb-purple {
  width: 460px;
  height: 460px;
  top: -160px;
  right: -120px;
  background: radial-gradient(circle, rgba(168, 130, 255, 0.42), transparent 70%);
  animation-delay: -6s;
}
.dot-mask {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(rgba(22, 93, 255, 0.12) 1px, transparent 1px);
  background-size: 22px 22px;
  mask-image: radial-gradient(ellipse 72% 62% at 50% 28%, #000 18%, transparent 78%);
  -webkit-mask-image: radial-gradient(ellipse 72% 62% at 50% 28%, #000 18%, transparent 78%);
  opacity: 0.6;
}
.hero-grid {
  position: relative;
  z-index: 2;
  display: grid;
  grid-template-columns: 1.12fr 0.88fr;
  gap: 52px;
  align-items: center;
}
.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--danger);
  box-shadow: 0 0 0 0 rgba(245, 63, 63, 0.45);
  animation: ping 1.8s ease-out infinite;
}
.hero h1 {
  font-size: clamp(34px, 3.5vw, 50px);
  line-height: 1.2;
  font-weight: 800;
  letter-spacing: -0.8px;
  margin: 0 0 16px;
}
.hero h1 em {
  font-style: normal;
  background: var(--p-grad);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.hero .lead {
  font-size: 16px;
  line-height: 1.75;
  color: var(--p-sub);
  max-width: 560px;
}
.cta {
  display: flex;
  gap: 12px;
  margin-top: 28px;
  flex-wrap: wrap;
}
.hero-meta {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 32px;
  color: var(--p-dim);
  font-size: 12.5px;
}
.hero-meta b {
  color: var(--p-ink);
  font-size: 15px;
  font-variant-numeric: tabular-nums;
}
.hero-meta i {
  width: 1px;
  height: 14px;
  background: var(--p-line);
}

/* Hero 右侧实时卡片 */
.hero-right {
  position: relative;
}
.live-card {
  position: relative;
  border-radius: 20px;
  padding: 24px;
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow-lg);
  animation: floaty 7s ease-in-out infinite;
}
.live-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
}
.live-flag {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.6px;
  color: #00a05a;
  background: var(--success-bg);
  border: 1px solid rgba(0, 180, 42, 0.35);
  padding: 5px 11px;
  border-radius: 999px;
}
.live-flag .live-dot {
  background: var(--success);
  box-shadow: 0 0 0 0 rgba(0, 180, 42, 0.45);
}
.live-caption {
  font-size: 11px;
  color: var(--p-dim);
}
.live-title {
  display: flex;
  align-items: center;
  gap: 13px;
  margin-bottom: 16px;
}
.live-ic {
  width: 46px;
  height: 46px;
  flex: 0 0 46px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--p-blue);
  background: linear-gradient(135deg, var(--p-blue-soft), var(--p-purple-soft));
}
/* 机器人图标轻微浮动，避免首屏图标过于静态 */
.live-ic :deep(svg) {
  animation: botFloat 3.2s ease-in-out infinite;
}
.live-title b {
  display: block;
  font-size: 16px;
}
/* 只作用于标题文案区，避免命中同级的 .live-ic 图标容器 */
.live-title > div > span {
  display: block;
  font-size: 11.5px;
  color: var(--p-dim);
  margin-top: 3px;
}
.live-bars {
  display: flex;
  align-items: flex-end;
  gap: 7px;
  height: 64px;
  padding: 10px 12px;
  border-radius: 11px;
  background: var(--p-blue-soft);
  border: 1px solid var(--p-blue-line);
  margin-bottom: 16px;
}
.live-bars i {
  flex: 1;
  border-radius: 4px 4px 2px 2px;
  background: linear-gradient(180deg, #5b8cff, #c9d9ff);
  transform-origin: bottom;
  animation: barPulse 3.2s ease-in-out infinite;
}
.live-metrics {
  display: flex;
  flex-direction: column;
}
.lv-kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 10px 0;
  border-bottom: 1px dashed var(--p-line);
}
.lv-kv:last-child {
  border-bottom: none;
}
.lv-kv > span {
  font-size: 12.5px;
  color: var(--p-sub);
}
.lv-kv b {
  font-size: 19px;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.2px;
}
.lv-kv b i {
  font-style: normal;
  font-size: 11px;
  color: #00b42a;
  margin-left: 4px;
}

/* ================= 跑马灯 ================= */
.marquee {
  border-top: 1px solid var(--p-line);
  border-bottom: 1px solid var(--p-line);
  background: var(--panel-bg);
  overflow: hidden;
  padding: 15px 0;
  mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
  -webkit-mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
}
.marquee-track {
  display: flex;
  gap: 52px;
  width: max-content;
  animation: marquee 28s linear infinite;
}
.marquee-track span {
  font-size: 13px;
  letter-spacing: 2px;
  color: #a9aeb8;
  white-space: nowrap;
}

/* ================= 通用 section ================= */
.sec {
  position: relative;
  padding: 84px 0;
  scroll-margin-top: 76px;
}
.sec.alt {
  background: var(--panel-bg);
  border-top: 1px solid var(--p-line);
  border-bottom: 1px solid var(--p-line);
}
.sec-head {
  max-width: 720px;
  margin: 0 auto 42px;
  text-align: center;
}
.eyebrow {
  display: inline-block;
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 1.6px;
  color: var(--p-blue);
  background: var(--p-blue-soft);
  margin-bottom: 14px;
}
.sec-head h2,
.about-txt h2 {
  font-size: clamp(26px, 2.5vw, 32px);
  font-weight: 800;
  letter-spacing: -0.5px;
  margin: 0 0 10px;
}
.sec-head p {
  color: var(--p-dim);
  font-size: 15px;
  line-height: 1.7;
}

/* ================= 核心能力 ================= */
.cap-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 18px;
}
.cap {
  position: relative;
  padding: 24px 22px;
  border-radius: var(--p-radius);
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
  cursor: pointer;
  overflow: hidden;
  transition: transform 0.25s, border-color 0.25s, box-shadow 0.25s;
}
.cap::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: var(--p-grad);
  opacity: 0;
  transition: 0.25s;
}
.cap:hover {
  transform: translateY(-5px);
  border-color: var(--p-blue-line);
  box-shadow: var(--p-shadow-lg);
}
.cap:hover::before {
  opacity: 1;
}
.cap-ic {
  width: 46px;
  height: 46px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16px;
}
.cap b {
  display: block;
  font-size: 16px;
  margin-bottom: 7px;
}
.cap-desc {
  display: block;
  font-size: 13px;
  line-height: 1.65;
  color: var(--p-dim);
  min-height: 42px;
}
.cap-go {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 16px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--p-blue);
}

/* ================= 智能体超市 ================= */
.mall-sec {
  padding-top: 88px;
}
.mall-head {
  display: flex;
  align-items: flex-end;
  gap: 28px;
  flex-wrap: wrap;
  margin-bottom: 24px;
}
.mall-head .txt {
  flex: 1;
  min-width: 300px;
}
.crumb {
  font-size: 12px;
  color: var(--p-dim);
  margin-bottom: 11px;
}
.crumb a {
  cursor: pointer;
}
.crumb a:hover {
  color: var(--p-blue);
}
.mall-head h2 {
  font-size: clamp(26px, 2.5vw, 32px);
  font-weight: 800;
  letter-spacing: -0.5px;
  margin: 0 0 9px;
}
.mall-head p {
  color: var(--p-dim);
  font-size: 14px;
  line-height: 1.7;
  max-width: 640px;
}
.mall-head p b {
  color: var(--p-ink);
}
.mall-search {
  display: flex;
  gap: 10px;
}
.mall-search .inp {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 44px;
  width: 280px;
  padding: 0 14px;
  border-radius: 10px;
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  color: var(--p-dim);
  transition: 0.18s;
}
.mall-search .inp:focus-within {
  border-color: var(--p-blue);
  box-shadow: 0 0 0 3px #e8f0ff;
}
.mall-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--p-ink);
  font-size: 13.5px;
}
.mall-search input::placeholder {
  color: var(--p-dim);
}
.grad-btn {
  display: flex;
  align-items: center;
  gap: 7px;
  height: 44px;
  padding: 0 20px;
  border: none;
  border-radius: 10px;
  background: var(--p-grad);
  color: #fff;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  box-shadow: 0 6px 16px rgba(22, 93, 255, 0.24);
  transition: 0.18s;
  font-family: inherit;
  white-space: nowrap;
}
.grad-btn:hover {
  filter: brightness(1.06);
  transform: translateY(-1px);
}
.tabs {
  display: flex;
  gap: 10px;
  margin-bottom: 20px;
}
.tabs button {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  padding: 0 18px;
  border-radius: 999px;
  border: 1px solid var(--p-line);
  background: var(--panel-bg);
  color: var(--p-sub);
  font-size: 13.5px;
  cursor: pointer;
  transition: 0.18s;
  font-family: inherit;
}
.tabs button em {
  font-style: normal;
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--p-line-soft);
  color: var(--p-dim);
}
.tabs button:hover {
  color: var(--p-ink);
  border-color: var(--p-blue-line);
}
.tabs button.on {
  color: #fff;
  border-color: transparent;
  background: var(--p-grad);
  box-shadow: 0 6px 14px rgba(22, 93, 255, 0.24);
}
.tabs button.on em {
  background: rgba(255, 255, 255, 0.22);
  color: #fff;
}

.mall-body {
  display: grid;
  grid-template-columns: 246px minmax(0, 1fr);
  gap: 22px;
  align-items: start;
}
.filter {
  position: sticky;
  top: 84px;
  padding: 17px;
  border-radius: var(--p-radius);
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
}
.filter .ft {
  font-size: 12px;
  font-weight: 700;
  color: var(--p-sub);
  letter-spacing: 0.6px;
  margin-bottom: 9px;
}
.filter .opt {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 9px;
  border-radius: 7px;
  font-size: 13px;
  color: var(--p-sub);
  cursor: pointer;
  transition: 0.15s;
}
.filter .opt:hover {
  background: var(--p-line-soft);
  color: var(--p-ink);
}
.filter .opt .rd {
  width: 13px;
  height: 13px;
  flex: 0 0 13px;
  border-radius: 50%;
  border: 1.5px solid var(--p-dim);
}
.filter .opt.on {
  color: var(--p-blue);
  background: var(--p-blue-soft);
  font-weight: 600;
}
.filter .opt.on .rd {
  border-color: var(--p-blue);
  background: radial-gradient(circle, var(--p-blue) 0 3px, transparent 3px);
}
.fsep {
  height: 1px;
  background: var(--p-line-soft);
  margin: 13px 0;
}
.fselect {
  width: 100%;
  height: 36px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid var(--p-line);
  background: var(--panel-bg);
  color: var(--p-ink);
  font-size: 12.5px;
  outline: none;
}
.fselect:focus {
  border-color: var(--p-blue);
}
.tip-card {
  margin-top: 16px;
  padding: 14px;
  border-radius: 11px;
  background: linear-gradient(135deg, var(--warning-bg), var(--danger-bg));
  border: 1px solid rgba(255, 125, 0, 0.35);
}
.tip-card b {
  display: block;
  font-size: 13px;
  margin-bottom: 6px;
}
.tip-card p {
  font-size: 12px;
  line-height: 1.6;
  color: var(--p-sub);
  margin-bottom: 11px;
}
.tip-card .pbtn {
  width: 100%;
  border-radius: 8px;
}

.agent-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
}
.acard {
  display: flex;
  flex-direction: column;
  padding: 18px;
  border-radius: 14px;
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
  cursor: pointer;
  transition: transform 0.22s, border-color 0.22s, box-shadow 0.22s;
  animation: fadeUp 0.5s both;
}
.acard:hover {
  transform: translateY(-4px);
  border-color: var(--p-blue-line);
  box-shadow: var(--p-shadow-lg);
}
.ah {
  display: flex;
  align-items: center;
  gap: 11px;
  margin-bottom: 12px;
}
.av {
  width: 44px;
  height: 44px;
  flex: 0 0 44px;
  border-radius: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-size: 16px;
  font-weight: 700;
}
.av.lg {
  width: 52px;
  height: 52px;
  flex: 0 0 52px;
  border-radius: 13px;
  font-size: 19px;
}
.ah-t {
  min-width: 0;
  flex: 1;
}
.ah-t b {
  display: block;
  font-size: 14.5px;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ah-t span {
  display: block;
  font-size: 11px;
  color: var(--p-dim);
  margin-top: 3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ah-badge {
  flex: 0 0 auto;
  font-size: 10px;
  padding: 2px 8px;
  border-radius: 999px;
}
.ah-badge.pro {
  color: #7b61ff;
  background: var(--p-purple-soft);
}
.ah-badge.gen {
  color: #00a05a;
  background: var(--success-bg);
}
.ad {
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--p-sub);
  flex: 1;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin: 0 0 11px;
}
.tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 13px;
}
.tags span {
  font-size: 10.5px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--p-line-soft);
  color: var(--p-dim);
}
.tags span.g {
  color: #00a05a;
  background: var(--success-bg);
}
.tags span.w {
  color: #ff7d00;
  background: var(--p-orange-soft);
}
.afoot {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: auto;
}
.calls {
  font-size: 11.5px;
  color: var(--p-dim);
}
.calls b {
  font-size: 15px;
  color: var(--p-ink);
  font-variant-numeric: tabular-nums;
}
.afoot .pbtn {
  margin-left: auto;
}
.empty {
  padding: 60px 0;
  text-align: center;
  color: var(--p-dim);
  font-size: 13.5px;
  border: 1px dashed var(--p-line);
  border-radius: 14px;
  background: var(--panel-bg);
}
.empty a {
  color: var(--p-blue);
  cursor: pointer;
  text-decoration: underline;
}
.skeleton {
  pointer-events: none;
}
.sk-av {
  width: 44px;
  height: 44px;
  border-radius: 11px;
  background: var(--p-line-soft);
  margin-bottom: 14px;
}
.sk-line {
  display: block;
  height: 10px;
  border-radius: 6px;
  background: var(--p-line-soft);
  margin-bottom: 9px;
}
.sk-line.w60 {
  width: 60%;
}
.sk-line.w80 {
  width: 80%;
}

.compare {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  margin-top: 22px;
}
.cmp {
  padding: 20px;
  border-radius: 14px;
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
}
.cmp.pro {
  background: linear-gradient(135deg, var(--p-blue-soft), var(--p-purple-soft));
  border-color: var(--p-blue-line);
}
.ct {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
}
.cmp-ic {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.cmp-ic.pro {
  color: #7b61ff;
  background: var(--p-purple-soft);
}
.cmp-ic.gen {
  color: #00a05a;
  background: var(--success-bg);
}
.ct b {
  font-size: 14px;
}
.cmp p {
  font-size: 12.5px;
  color: var(--p-sub);
  margin: 0 0 10px;
}
.cmp ul {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cmp li {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  color: var(--p-sub);
}
.cmp li :deep(svg) {
  color: var(--p-blue);
  flex: 0 0 auto;
}

/* ================= 关于平台 ================= */
.about {
  display: grid;
  grid-template-columns: 0.95fr 1.05fr;
  gap: 52px;
  align-items: center;
}
.pic {
  position: relative;
  height: 340px;
  border-radius: 20px;
  background:
    radial-gradient(360px 200px at 20% 15%, #dce7ff, transparent 70%),
    radial-gradient(360px 220px at 82% 82%, #e7defb, transparent 70%),
    linear-gradient(135deg, #eef3ff, #f5f0ff);
  border: 1px solid var(--p-line);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}
.orbit {
  position: relative;
  width: 250px;
  height: 250px;
}
.ring {
  position: absolute;
  border-radius: 50%;
  border: 1px dashed rgba(122, 140, 255, 0.45);
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
}
.r1 {
  width: 120px;
  height: 120px;
  animation: spin 18s linear infinite;
}
.r2 {
  width: 182px;
  height: 182px;
  animation: spin 30s linear infinite reverse;
}
.r3 {
  width: 244px;
  height: 244px;
  border-color: rgba(123, 97, 255, 0.3);
  animation: spin 44s linear infinite;
}
.core {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  width: 84px;
  height: 84px;
  border-radius: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: var(--p-grad);
  box-shadow: 0 16px 38px rgba(90, 110, 255, 0.35);
  animation: floaty 6s ease-in-out infinite;
}
.node {
  position: absolute;
  width: 12px;
  height: 12px;
  border-radius: 50%;
}
.n1 {
  top: 2px;
  left: 50%;
  margin-left: -6px;
  background: #165dff;
  box-shadow: 0 0 14px rgba(22, 93, 255, 0.55);
}
.n2 {
  bottom: 26px;
  left: 12px;
  background: var(--success);
  box-shadow: 0 0 14px rgba(0, 180, 42, 0.5);
}
.n3 {
  right: 4px;
  bottom: 58px;
  background: #ff7d00;
  box-shadow: 0 0 14px rgba(255, 125, 0, 0.5);
}
.n4 {
  top: 52px;
  right: 22px;
  background: #7b61ff;
  box-shadow: 0 0 14px rgba(123, 97, 255, 0.5);
}
.about-txt p {
  color: var(--p-sub);
  font-size: 14px;
  line-height: 1.8;
  margin: 0 0 12px;
}
.nums {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  margin-top: 24px;
}
.num {
  padding: 16px 12px;
  text-align: center;
  border-radius: 12px;
  background: var(--p-bg);
  border: 1px solid var(--p-line);
}
.num b {
  display: block;
  font-size: 26px;
  font-variant-numeric: tabular-nums;
  color: var(--p-blue);
}
.num span {
  display: block;
  font-size: 11.5px;
  color: var(--p-dim);
  margin-top: 4px;
}

/* ================= 感兴趣 ================= */
.interest-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 18px;
}
.interest {
  display: block;
  padding: 24px;
  border-radius: var(--p-radius);
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
  cursor: pointer;
  transition: 0.24s;
}
.interest:hover {
  transform: translateY(-4px);
  box-shadow: var(--p-shadow-lg);
  border-color: var(--p-blue-line);
}
.in-ic {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 15px;
}
.in-ic.blue {
  color: #165dff;
  background: var(--p-blue-soft);
}
.in-ic.green {
  color: #00b42a;
  background: var(--success-bg);
}
.in-ic.orange {
  color: #ff7d00;
  background: var(--p-orange-soft);
}
.interest b {
  font-size: 16px;
}
.interest p {
  font-size: 12.5px;
  color: var(--p-dim);
  margin: 8px 0 13px;
  line-height: 1.6;
}
.interest .go {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--p-blue);
}

/* ================= 页脚（沿用门户深色页脚，形成首尾层次） ================= */
.pfooter {
  padding: 48px 0 24px;
  background: #0b1020;
  color: var(--ink-3);
}
.fcols {
  display: grid;
  grid-template-columns: 1.5fr 1fr 1fr 1fr;
  gap: 32px;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 13px;
}
.brand .mk {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  font-size: 14px;
}
.brand b {
  font-size: 15.5px;
  color: #fff;
}
.fbrand p {
  font-size: 13px;
  line-height: 1.7;
  margin: 0 0 8px;
  max-width: 320px;
}
/* 暂无线上入口的页脚项：保留文字但不表现可点击态 */
.fcols li .nolink {
  font-size: 12.5px;
  color: #5c6b82;
  cursor: default;
}
.fcols h4 {
  font-size: 13.5px;
  color: #fff;
  margin: 4px 0 13px;
}
.fcols ul {
  list-style: none;
  padding: 0;
  margin: 0;
}
.fcols li {
  margin-bottom: 8px;
}
.fcols li a {
  font-size: 12.5px;
  color: var(--ink-3);
  cursor: pointer;
  transition: 0.18s;
}
.fcols li a:hover {
  color: #fff;
}
.fcopy {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 32px;
  padding-top: 18px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  font-size: 11.5px;
  color: #5c6b82;
}

/* ================= 详情弹层 ================= */
.p-mask {
  position: fixed;
  inset: 0;
  z-index: 200;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(15, 20, 35, 0.5);
  backdrop-filter: blur(3px);
  animation: fadeIn 0.18s ease;
}
.p-dialog {
  width: min(540px, 100%);
  max-height: 88vh;
  overflow-y: auto;
  padding: 26px;
  border-radius: 16px;
  background: var(--panel-bg);
  box-shadow: var(--p-shadow-lg);
  animation: pop 0.22s ease;
}
.dlg-head {
  display: flex;
  align-items: center;
  gap: 14px;
  position: relative;
}
.dlg-head h3 {
  font-size: 18px;
  margin: 0 0 4px;
}
.dlg-head span {
  font-size: 12px;
  color: var(--p-dim);
}
.dlg-close {
  position: absolute;
  top: -4px;
  right: -4px;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  border: none;
  background: var(--p-line-soft);
  color: var(--p-sub);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}
.dlg-close:hover {
  color: var(--p-ink);
  background: var(--p-line);
}
.dlg-desc {
  margin: 15px 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--p-sub);
}
.dlist {
  border-top: 1px solid var(--p-line-soft);
}
.dlist .kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 20px;
  padding: 11px 0;
  border-bottom: 1px dashed var(--p-line);
  font-size: 13px;
}
.dlist .kv span {
  color: var(--p-dim);
  flex: 0 0 auto;
}
.dlist .kv b {
  text-align: right;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.dlg-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 22px;
}
.dlg-foot .pbtn.ghost {
  border: 1px solid var(--p-line);
}

/* ================= 动效 ================= */
.reveal {
  opacity: 0;
  transform: translateY(22px);
  transition: opacity 0.7s cubic-bezier(0.2, 0.7, 0.2, 1), transform 0.7s cubic-bezier(0.2, 0.7, 0.2, 1);
  transition-delay: var(--d, 0ms);
}
.reveal.in {
  opacity: 1;
  transform: none;
}

@keyframes botFloat {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-3px);
  }
}
@keyframes floaty {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-9px);
  }
}
@keyframes spin {
  to {
    transform: translate(-50%, -50%) rotate(360deg);
  }
}
@keyframes marquee {
  to {
    transform: translateX(-50%);
  }
}
@keyframes ping {
  0% {
    box-shadow: 0 0 0 0 rgba(245, 63, 63, 0.4);
  }
  70% {
    box-shadow: 0 0 0 7px rgba(245, 63, 63, 0);
  }
  100% {
    box-shadow: 0 0 0 0 rgba(245, 63, 63, 0);
  }
}
@keyframes barPulse {
  0%,
  100% {
    transform: scaleY(0.74);
    opacity: 0.8;
  }
  50% {
    transform: scaleY(1);
    opacity: 1;
  }
}
@keyframes drift {
  to {
    transform: translate3d(24px, 20px, 0) scale(1.06);
  }
}
@keyframes fadeUp {
  from {
    opacity: 0;
    transform: translateY(12px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}
@keyframes fadeIn {
  from {
    opacity: 0;
  }
}
@keyframes pop {
  from {
    opacity: 0;
    transform: scale(0.96);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

/* ================= 响应式 ================= */
@media (max-width: 1120px) {
  .pnav-links {
    display: none;
  }
  .hero-grid {
    grid-template-columns: 1fr;
    gap: 42px;
  }
  .cap-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .agent-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .about {
    grid-template-columns: 1fr;
    gap: 34px;
  }
}
@media (max-width: 860px) {
  .pnav-search {
    display: none;
  }
  .hero {
    padding: 116px 0 68px;
  }
  .mall-body {
    grid-template-columns: 1fr;
  }
  .filter {
    position: static;
  }
  .compare {
    grid-template-columns: 1fr;
  }
  .interest-grid {
    grid-template-columns: 1fr;
  }
  .fcols {
    grid-template-columns: 1fr 1fr;
  }
}
@media (max-width: 620px) {
  .wrap {
    padding: 0 18px;
  }
  .pnav-inner {
    padding: 0 18px;
    gap: 12px;
  }
  .logo-txt small {
    display: none;
  }
  .pbtn.ghost {
    display: none;
  }
  .cap-grid,
  .agent-grid {
    grid-template-columns: 1fr;
  }
  .mall-search {
    width: 100%;
  }
  .mall-search .inp {
    flex: 1;
    width: auto;
  }
  .fcols {
    grid-template-columns: 1fr;
  }
  .nums {
    grid-template-columns: 1fr;
  }
  .hero-meta {
    flex-wrap: wrap;
    gap: 10px;
  }
  .hero-meta i {
    display: none;
  }
}
@media (prefers-reduced-motion: reduce) {
  .portal *,
  .portal *::before,
  .portal *::after {
    animation-duration: 0.001ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.001ms !important;
  }
  .reveal {
    opacity: 1;
    transform: none;
  }
}
</style>
