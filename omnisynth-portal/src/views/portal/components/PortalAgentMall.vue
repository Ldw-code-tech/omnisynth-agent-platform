<template>
  <!-- 智能体超市：筛选侧栏 + 分类标签 + 卡片列表 + 通用/专业对比 -->
  <section id="mall" class="sec mall-sec">
    <div class="wrap">
      <div class="mall-head reveal">
        <div class="txt">
          <div class="crumb"><a @click="emit('scroll-to', 'top')">首页</a> / 智能体超市</div>
          <h2>智能体超市</h2>
          <p>
            已上架多款企业级智能体，按「通用智能体」与「专业智能体」分类：
            通用即点即用、自动跳转；专业按用量计费、支持规模生产。
          </p>
        </div>
        <div class="mall-search">
          <div class="inp">
            <icon-search :size="15" />
            <input
              ref="searchRef"
              :value="keyword"
              placeholder="搜索应用名称或场景"
              @input="emit('update:keyword', ($event.target as HTMLInputElement).value)"
            />
          </div>
          <button class="grad-btn" @click="focusSearch">
            <icon-command :size="15" />
            按场景筛选应用
          </button>
        </div>
      </div>

      <div class="tabs reveal">
        <button :class="{ on: tab === 'gen' }" @click="emit('update:tab', 'gen')">
          通用智能体
          <em>{{ genCount }}</em>
        </button>
        <button :class="{ on: tab === 'pro' }" @click="emit('update:tab', 'pro')">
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
            @click="emit('update:scene', s === '全部场景' ? '' : s)"
          >
            <span class="rd" />{{ s }}
          </div>
          <div class="fsep" />
          <div class="ft">业务域</div>
          <select
            class="fselect"
            :value="domain"
            @change="emit('update:domain', ($event.target as HTMLSelectElement).value)"
          >
            <option value="">全部业务域</option>
            <option v-for="d in domainOptions" :key="d" :value="d">{{ d }}</option>
          </select>
          <div class="tip-card">
            <b>找不到合适应用？</b>
            <p>提交定制需求，我们将在 15 个工作日内完成定制智能体交付。</p>
            <button class="pbtn primary sm" @click="emit('console')">提交定制需求</button>
          </div>
        </aside>

        <div class="mall-main">
          <div v-if="loading" class="agent-grid">
            <div v-for="n in 6" :key="n" class="acard skeleton">
              <span class="sk-av" /><span class="sk-line w60" /><span class="sk-line" /><span class="sk-line w80" />
            </div>
          </div>

          <div v-else-if="agents.length" class="agent-grid">
            <article
              v-for="(a, i) in agents"
              :key="a.id"
              class="acard"
              :style="{ animationDelay: Math.min(i, 8) * 55 + 'ms' }"
              @click="emit('open', a)"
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
                <span v-if="a.hitl" class="w">人工确认</span>
                <span>{{ a.successRate }}% 成功率</span>
              </div>
              <div class="afoot">
                <span class="calls"><b>{{ formatCalls(a.calls) }}</b> 次调用</span>
                <button class="pbtn primary sm" @click.stop="emit('use', a)">
                  {{ isPro(a) ? '按用量开通' : '立即使用' }}
                </button>
              </div>
            </article>
          </div>

          <div v-else class="empty">
            未找到匹配的智能体，试试调整筛选或
            <a @click="emit('console')">提交定制需求</a>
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
</template>

<script setup lang="ts">
/**
 * 智能体超市
 * - 纯展示 + 事件上抛：筛选条件与关键词均由父级持有，保证顶部导航搜索与超市内搜索同源；
 * - 列表数据只接收已上线智能体，分类判定以落库的业务分类为准。
 */
import { ref } from 'vue'
import { IconApps, IconCheck, IconCommand, IconSearch } from '@arco-design/web-vue/es/icon'
import type { Agent } from '@/types'
import { avatarGradient, formatCalls } from './constants'

defineProps<{
  /** 已筛选后的智能体列表 */
  agents: Agent[]
  loading: boolean
  tab: 'pro' | 'gen'
  scene: string
  domain: string
  keyword: string
  sceneOptions: string[]
  domainOptions: string[]
  genCount: number
  proCount: number
}>()

const emit = defineEmits<{
  'update:tab': [value: 'pro' | 'gen']
  'update:scene': [value: string]
  'update:domain': [value: string]
  'update:keyword': [value: string]
  'scroll-to': [id: string]
  console: []
  open: [agent: Agent]
  use: [agent: Agent]
}>()

const searchRef = ref<HTMLInputElement | null>(null)

/** 分类以落库的业务分类为准，而不是按形态临时推断：职能类为通用，细分行业领域为专业 */
function isPro(a: Agent) {
  return a.agentType === '专业智能体'
}

/** 「按场景筛选应用」：聚焦超市搜索框，便于直接输入关键词 */
function focusSearch() {
  searchRef.value?.focus()
}
</script>

<style scoped>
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

@media (max-width: 1120px) {
  .agent-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
@media (max-width: 860px) {
  .mall-body {
    grid-template-columns: 1fr;
  }
  .filter {
    position: static;
  }
  .compare {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 620px) {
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
}
</style>
