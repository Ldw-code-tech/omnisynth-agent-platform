<template>
  <div class="square">
    <div class="page-head">
      <div>
        <h1>智能体广场</h1>
        <div class="desc">统一门户与分类检索，找得到、用得上 · 一期已上线 {{ agents.length }} 个智能体，覆盖 9 大业务域</div>
      </div>
      <div class="acts">
        <a-radio-group v-model="viewMode" type="button" size="small">
          <a-radio value="card">卡片</a-radio>
          <a-radio value="list">列表</a-radio>
        </a-radio-group>
        <a-button v-if="user.canAccess('create')" type="primary" @click="createVisible = true">
          <template #icon><icon-plus /></template>创建智能体
        </a-button>
      </div>
    </div>

    <div class="notice info">
      <icon-info-circle />
      平台场景库共 9 大类 · 57 个应用场景；命中高风险动作（用印 / 派单 / 发布 / 资金 / 合规初筛）将强制插入「人工确认」节点。
    </div>

    <div class="square-grid">
      <!-- 分类目录：业务域 → 场景组，点击联动筛选 -->
      <div class="panel cat-panel">
        <div class="panel-h">
          <b>分类目录</b>
          <a-link v-if="filter.domain" @click="filter.domain = ''">清除</a-link>
        </div>
        <div class="panel-b tight tree">
          <div class="tree-all" :class="{ active: !filter.domain }" @click="filter.domain = ''">
            <icon-apps /> 全部业务域
            <span class="count">{{ agents.length }}</span>
          </div>
          <div v-for="d in domains" :key="d.name" class="tree-domain">
            <div class="tree-row" :class="{ active: filter.domain === d.name }" @click="filter.domain = d.name">
              <icon-down v-if="filter.domain === d.name" />
              <icon-right v-else />
              <span>{{ d.name }}</span>
              <span class="count">{{ d.count }}</span>
            </div>
            <div v-if="filter.domain === d.name" class="tree-groups">
              <div
                v-for="g in d.groups"
                :key="g"
                class="tree-group"
                :class="{ active: filter.group === g }"
                @click.stop="filter.group = filter.group === g ? '' : g"
              >
                {{ g }}
              </div>
            </div>
          </div>
        </div>
      </div>

      <div>
        <!-- 筛选区 -->
        <div class="panel">
          <div class="panel-b filter-bar">
            <a-input v-model="filter.kw" placeholder="搜索名称 / 责任人 / 场景组" allow-clear style="max-width: 280px">
              <template #prefix><icon-search /></template>
            </a-input>
            <a-select v-model="filter.form" placeholder="全部形态" allow-clear style="width: 150px">
              <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
            </a-select>
            <a-select v-model="filter.priority" placeholder="全部优先级" allow-clear style="width: 130px">
              <a-option value="P0">P0 最高</a-option>
              <a-option value="P1">P1 高</a-option>
              <a-option value="P2">P2 中</a-option>
            </a-select>
            <a-radio-group v-model="filter.scope" type="button" size="small">
              <a-radio value="all">全部</a-radio>
              <a-radio value="fav">我的订阅</a-radio>
              <a-radio value="hitl">含 HITL</a-radio>
            </a-radio-group>
            <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个结果</span>
          </div>
        </div>

        <div v-if="!filtered.length" class="panel mt16 empty-box">
          <icon-search :size="26" />
          <div class="mt8">未找到匹配的智能体，请调整筛选条件</div>
        </div>

        <!-- 卡片视图 -->
        <div v-else-if="viewMode === 'card'" class="cards mt16">
          <div v-for="a in paged" :key="a.id" class="agent-card panel" @click="goDetail(a.id)">
            <div class="card-top">
              <div class="agent-ic" :style="iconStyle(a.form)">
                <component :is="iconOf(a.form)" :size="20" />
              </div>
              <div class="flex1">
                <div class="row between">
                  <b class="name">{{ a.name }}</b>
                  <span class="chip" :class="statusClass(a.status)"><span class="dot"></span>{{ a.status }}</span>
                </div>
                <div class="meta">{{ a.domain }} · {{ a.group }} · 责任人 {{ a.owner }}</div>
              </div>
            </div>
            <p class="desc">{{ a.description }}</p>
            <div class="tags">
              <span class="chip primary">{{ a.form }}</span>
              <span class="chip" :class="a.priority === 'P0' ? 'danger' : ''">{{ a.priority }}</span>
              <span v-if="a.hitl" class="chip danger">HITL 人工确认</span>
              <span class="chip" v-if="favorites.includes(a.id)" @click.stop="toggleFav(a.id)">
                <icon-star-fill style="color:#ffb400" />已订阅
              </span>
              <span class="chip" v-else @click.stop="toggleFav(a.id)"><icon-star />订阅</span>
            </div>
            <div class="card-foot">
              <span>调用 <b class="mono">{{ a.calls.toLocaleString() }}</b></span>
              <span>成功率 <b class="mono">{{ a.successRate }}%</b></span>
              <span>满意度 <b class="mono">{{ a.satisfaction }}%</b></span>
              <a-link>详情 →</a-link>
            </div>
          </div>
        </div>

        <!-- 列表视图 -->
        <div v-else class="panel mt16">
          <a-table :data="paged" :pagination="false" row-key="id" @row-click="(r: any) => goDetail(r.id)">
            <template #columns>
              <a-table-column title="智能体" data-index="name">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted">{{ record.domain }} · {{ record.group }}</div>
                </template>
              </a-table-column>
              <a-table-column title="形态" data-index="form" :width="110" />
              <a-table-column title="优先级" data-index="priority" :width="80" />
              <a-table-column title="责任人" data-index="owner" :width="90" />
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="statusClass(record.status)">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="调用量" :width="100">
                <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
              </a-table-column>
              <a-table-column title="成功率" :width="90">
                <template #cell="{ record }">{{ record.successRate }}%</template>
              </a-table-column>
            </template>
          </a-table>
        </div>

        <div class="pager">
          <a-pagination
            v-model:current="page"
            :total="filtered.length"
            :page-size="pageSize"
            size="small"
            show-total
          />
        </div>
      </div>
    </div>

    <!-- 创建智能体：一期提供元数据录入，复杂编排跳转工作台 -->
    <a-modal v-model:visible="createVisible" title="创建智能体" :width="560" @ok="submitCreate">
      <a-form :model="form" layout="vertical">
        <a-form-item label="名称" required>
          <a-input v-model="form.name" placeholder="例如：会议通知提醒与回执催办" />
        </a-form-item>
        <div class="grid2">
          <a-form-item label="业务域">
            <a-select v-model="form.domain">
              <a-option v-for="d in domains" :key="d.name" :value="d.name">{{ d.name }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="场景组">
            <a-input v-model="form.group" placeholder="例如：会议管理" />
          </a-form-item>
          <a-form-item label="形态标签">
            <a-select v-model="form.form">
              <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="优先级">
            <a-select v-model="form.priority">
              <a-option value="P0">P0</a-option><a-option value="P1">P1</a-option><a-option value="P2">P2</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="简介">
          <a-textarea v-model="form.description" :rows="3" placeholder="一句话说明智能体解决什么问题" />
        </a-form-item>
        <a-checkbox v-model="form.hitl">包含高风险动作，强制插入人工确认节点（HITL）</a-checkbox>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体广场
 * 用户场景：业务人员按业务域/形态快速找到智能体，查看详情、订阅或试用；
 * 开发者可从广场进入创建流程。分类目录与筛选器共享同一份过滤状态。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconApps, IconDown, IconInfoCircle, IconPlus, IconRight, IconRobot,
  IconSearch, IconStar, IconStarFill
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm } from '@/types'
import { api } from '@/api'
import { SEED_AGENT_GROUPS } from '@/mock/seed'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const FORMS: AgentForm[] = ['监测预警型', '流程执行型', '内容生成型', '检索问答型', '审核校验型', '交互服务型']
const agents = ref<Agent[]>([])
const favorites = ref<string[]>([])
const viewMode = ref<'card' | 'list'>('card')
const createVisible = ref(false)

const filter = reactive({
  kw: (route.query.kw as string) || '',
  domain: '',
  group: '',
  form: '',
  priority: '',
  scope: 'all'
})
const page = ref(1)
const pageSize = 8

const createDefault = () => ({
  name: '', domain: '会议全流程智能保障', group: '会议管理',
  form: '内容生成型' as AgentForm, priority: 'P1' as Agent['priority'],
  description: '', hitl: false
})
const form = reactive(createDefault())

watch(() => route.query.kw, (v) => { filter.kw = (v as string) || ''; page.value = 1 })

/** 分类目录：按业务域聚合数量与场景组 */
const domains = computed(() => Object.keys(SEED_AGENT_GROUPS).map(name => {
  const groups = [
    ...new Set([
      ...(SEED_AGENT_GROUPS[name] || []),
      ...agents.value.filter(a => a.domain === name).map(a => a.group)
    ])
  ]
  return {
    name,
    groups,
    count: agents.value.filter(a => a.domain === name).length
  }
}))

const filtered = computed(() => {
  const kw = filter.kw.trim()
  return agents.value.filter(a => {
    if (filter.domain && a.domain !== filter.domain) return false
    if (filter.group && a.group !== filter.group) return false
    if (filter.form && a.form !== filter.form) return false
    if (filter.priority && a.priority !== filter.priority) return false
    if (filter.scope === 'fav' && !favorites.value.includes(a.id)) return false
    if (filter.scope === 'hitl' && !a.hitl) return false
    if (kw && !(a.name + a.owner + a.group + a.description).includes(kw)) return false
    return true
  })
})
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))

watch(() => [filter.kw, filter.domain, filter.group, filter.form, filter.priority, filter.scope], () => { page.value = 1 })

function statusClass(s: string) {
  return s === '已上线' ? 'success' : s === '灰度中' ? 'warning' : s === '待审核' ? 'primary' : ''
}
function iconStyle(form: AgentForm) {
  const map: Record<string, string> = {
    '流程执行型': 'background:#e8f3ff;color:#165dff',
    '检索问答型': 'background:#e8ffea;color:#00b42a',
    '内容生成型': 'background:#fff7e8;color:#ff7d00',
    '审核校验型': 'background:#ffece8;color:#f53f3f',
    '监测预警型': 'background:#f5e8ff;color:#722ed1',
    '交互服务型': 'background:#e8fffb;color:#13c2c2'
  }
  return map[form] || 'background:#f2f3f5;color:#4e5969'
}
function iconOf(_form: AgentForm) { return IconRobot }

function goDetail(id: string) { router.push(`/square/${id}`) }

async function toggleFav(id: string) {
  favorites.value = await api.toggleFavorite(id)
  Message.success(favorites.value.includes(id) ? '已订阅，动态将推送提醒' : '已取消订阅')
}

async function submitCreate() {
  if (!form.name.trim()) { Message.warning('请填写智能体名称'); return }
  const created = await api.createAgent({ ...form, owner: user.name })
  agents.value.unshift(created)
  createVisible.value = false
  Object.assign(form, createDefault())
  Message.success('已创建草稿，前往工作台继续编排')
  router.push(`/create/workbench/${created.id}`)
}

onMounted(async () => {
  agents.value = await api.listAgents()
  favorites.value = await api.favorites()
})
</script>

<style scoped>
.square-grid { display: grid; grid-template-columns: 236px minmax(0, 1fr); gap: 16px; align-items: start; }
.cat-panel { position: sticky; top: 0; }
.tree { padding: 8px; }
.tree-all, .tree-row {
  display: flex; align-items: center; gap: 6px; padding: 7px 8px;
  border-radius: 6px; cursor: pointer; font-size: 12.5px; color: var(--ink-2);
}
.tree-all:hover, .tree-row:hover { background: #f7f8fa; }
.tree-all.active, .tree-row.active { background: var(--brand-bg); color: var(--brand); font-weight: 600; }
.tree-all { margin-bottom: 4px; }
.tree-row svg { width: 12px; height: 12px; flex: 0 0 12px; color: var(--ink-3); }
.count { margin-left: auto; font-size: 10.5px; color: var(--ink-3); }
.tree-groups { padding-left: 24px; }
.tree-group { font-size: 11.5px; color: var(--ink-3); padding: 5px 8px; border-radius: 5px; cursor: pointer; }
.tree-group:hover { background: #f7f8fa; }
.tree-group.active { color: var(--brand); background: var(--brand-bg); }
.filter-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px 14px; }
.cards { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.agent-card { padding: 15px 16px; cursor: pointer; transition: 0.18s; }
.agent-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20,32,57,.09); border-color: #b9d3ff; }
.card-top { display: flex; gap: 10px; align-items: center; }
.agent-ic { width: 40px; height: 40px; border-radius: 10px; display: flex; align-items: center; justify-content: center; flex: 0 0 40px; }
.name { font-size: 14.5px; }
.meta { font-size: 11px; color: var(--ink-3); margin-top: 3px; }
.desc { font-size: 12px; color: var(--ink-2); line-height: 1.65; margin: 10px 0; min-height: 39px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.tags { display: flex; gap: 5px; flex-wrap: wrap; }
.card-foot { display: flex; align-items: center; gap: 14px; margin-top: 11px; padding-top: 10px; border-top: 1px solid var(--line-2); font-size: 11px; color: var(--ink-3); }
.card-foot b { color: var(--ink-1); font-size: 11.5px; }
.card-foot a { margin-left: auto; font-size: 11.5px; }
.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }
@media (max-width: 1200px) { .cards { grid-template-columns: 1fr; } }
</style>
