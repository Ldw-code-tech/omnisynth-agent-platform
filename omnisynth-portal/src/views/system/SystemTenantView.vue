<template>
  <!--
    系统管理 · 租户管理
    页面职责：维护组织租户的套餐、席位、到期时间与启停状态，并提供租户维度概览。
    用户场景：超级管理员为新组织开通租户、调整套餐/席位、对到期租户续期或停用。
    数据来源：src/api 的 api.listTenants / api.listUsers（读），api.addTenant / api.updateTenant / api.toggleTenant（写）。
    权限与路由：路由 /system/tenants，meta.module = 'system'；仅超级管理员（admin）可通过路由守卫进入。
    一期边界：租户数据来自后端租户接口；不包含计费、发票与席位结算。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>租户管理</h1>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建租户
        </a-button>
      </div>
    </div>

    <!-- 概览指标：按状态聚合租户数量，口径与下方列表完全一致 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">租户总数</div>
        <div class="v">{{ tenants.length }}</div>
        <div class="d">覆盖试点与事业部</div>
      </div>
      <div class="stat-card">
        <div class="k">正常租户</div>
        <div class="v">{{ countOf('正常') }}</div>
        <div class="d">服务中</div>
      </div>
      <div class="stat-card">
        <div class="k">即将到期</div>
        <div class="v">{{ countOf('即将到期') }}</div>
        <div class="d">{{ countOf('即将到期') ? '请及时续费' : '暂无' }}</div>
      </div>
      <div class="stat-card">
        <div class="k">已停用</div>
        <div class="v">{{ countOf('已停用') }}</div>
        <div class="d">{{ countOf('已停用') ? '数据保留 90 天' : '暂无' }}</div>
      </div>
    </div>

    <!-- 筛选区：关键词按名称包含匹配，套餐与状态为精确匹配，条件为空表示不限 -->
    <div class="panel mt16">
      <div class="panel-h">
        <b>租户列表</b>
        <div class="row gap8">
          <a-input v-model="keyword" placeholder="搜索租户名称" allow-clear style="width: 200px">
            <template #prefix><icon-search /></template>
          </a-input>
          <a-select v-model="planFilter" placeholder="全部套餐" allow-clear style="width: 130px">
            <a-option v-for="p in PLAN_OPTIONS" :key="p" :value="p">{{ p }}</a-option>
          </a-select>
          <a-select v-model="statusFilter" placeholder="全部状态" allow-clear style="width: 130px">
            <a-option v-for="s in STATUS_OPTIONS" :key="s" :value="s">{{ s }}</a-option>
          </a-select>
        </div>
      </div>
      <!-- 列表区：席位占用进度、成员数与调用量由前端基于 tenants/users 聚合 -->
      <div class="panel-b">
        <a-table :data="filtered" :loading="loading" row-key="id" :pagination="{ pageSize: 8 }">
          <template #columns>
            <a-table-column title="租户" data-index="name" :width="220">
              <template #cell="{ record }">
                <b>{{ record.name }}</b>
                <div class="small muted">{{ record.id }}</div>
              </template>
            </a-table-column>
            <a-table-column title="套餐" data-index="plan" :width="110">
              <template #cell="{ record }">
                <span class="chip" :class="record.plan === '旗舰版' ? 'purple' : record.plan === '专业版' ? 'primary' : ''">
                  {{ record.plan }}
                </span>
              </template>
            </a-table-column>
            <a-table-column title="席位使用" :width="180">
              <template #cell="{ record }">
                <div class="seat-line">
                  <span>{{ record.usedSeats }} / {{ record.seats }}</span>
                  <span class="small muted">{{ seatPercent(record) }}%</span>
                </div>
                <div class="seat-bar">
                  <i :style="{ width: seatPercent(record) + '%' }" />
                </div>
              </template>
            </a-table-column>
            <a-table-column title="成员数" :width="100">
              <template #cell="{ record }">{{ userCount(record.id) }} 人</template>
            </a-table-column>
            <a-table-column title="本月调用" :width="120">
              <template #cell="{ record }">{{ formatCalls(record.calls) }}</template>
            </a-table-column>
            <a-table-column title="到期时间" data-index="expireAt" :width="120" />
            <a-table-column title="状态" :width="110">
              <template #cell="{ record }">
                <span class="chip" :class="statusClass(record.status)">{{ record.status }}</span>
              </template>
            </a-table-column>
            <!-- 操作列：编辑复用弹窗；启停需二次确认，停用后该租户成员无法登录 -->
            <a-table-column title="操作" :width="220" fixed="right">
              <template #cell="{ record }">
                <a-link @click="openQuota(record)">配额</a-link>
                <a-divider direction="vertical" />
                <a-link @click="openEdit(record)">编辑</a-link>
                <a-divider direction="vertical" />
                <a-link :status="record.status === '已停用' ? 'success' : 'danger'" @click="toggle(record)">
                  {{ record.status === '已停用' ? '启用' : '停用' }}
                </a-link>
              </template>
            </a-table-column>
          </template>
        </a-table>
      </div>
    </div>

    <!-- 配额与到期：展示席位/调用使用率，并允许调整调用配额 -->
    <a-modal v-model:visible="quotaVisible" title="租户配额" :width="520" :footer="false">
      <template v-if="quotaUsage">
        <div class="quota-grid">
          <div class="quota-item"><span>席位</span><b>{{ quotaUsage.usedSeats }} / {{ quotaUsage.seats }}</b><em>{{ quotaUsage.seatRate }}%</em></div>
          <div class="quota-item"><span>调用量</span><b>{{ quotaUsage.calls }} / {{ quotaUsage.callQuota }}</b><em>{{ quotaUsage.callRate }}%</em></div>
          <div class="quota-item"><span>到期时间</span><b>{{ quotaUsage.expireAt || '未设置' }}</b><em>{{ quotaUsage.daysLeft >= 0 ? `剩余 ${quotaUsage.daysLeft} 天` : '已到期' }}</em></div>
        </div>
        <div class="row gap8 mt12">
          <a-input-number v-model="quotaInput" :min="0" :step="10000" style="flex: 1" />
          <a-button type="primary" :loading="quotaSaving" @click="saveQuota">保存配额</a-button>
        </div>
        <div class="small muted mt8">填 0 表示按席位自动估算（席位 × 10000）。</div>
      </template>
    </a-modal>

    <!-- 新建/编辑弹窗：同一表单复用，editing 为空即新建，保存前由 submit 做必填与日期校验 -->
    <a-modal
      v-model:visible="visible"
      :title="editing ? '编辑租户' : '新建租户'"
      :width="520"
      :on-before-ok="submit"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="租户名称" required>
          <a-input v-model="form.name" placeholder="请输入组织/租户名称" :max-length="40" show-word-limit />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="套餐" required>
            <a-select v-model="form.plan">
              <a-option v-for="p in PLAN_OPTIONS" :key="p" :value="p">{{ p }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="席位数" required>
            <a-input-number v-model="form.seats" :min="1" :max="10000" style="width: 100%" />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="到期时间" required>
            <a-input v-model="form.expireAt" placeholder="YYYY-MM-DD" />
          </a-form-item>
          <a-form-item label="状态">
            <a-select v-model="form.status">
              <a-option v-for="s in STATUS_OPTIONS" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
        </div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 租户管理
 * 场景：超级管理员为新组织开通租户、调整套餐与席位、停用到期租户。
 * 逻辑：列表与统计来自 api.listTenants()；新增/编辑/启停均写审计日志。
 * 说明：页面数据全部走 api，组件仅做展示与聚合，不直接改写接口返回值。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconPlus, IconSearch
} from '@arco-design/web-vue/es/icon'
import { api, type TenantUsageView } from '@/api'
import type { Tenant, User } from '@/types'

/** 套餐可选值：与 Tenant 类型保持一致，筛选区与表单共用同一份常量 */
const PLAN_OPTIONS: Tenant['plan'][] = ['标准版', '专业版', '旗舰版']
/** 租户状态可选值：筛选与表单共用，避免两处枚举不一致 */
const STATUS_OPTIONS: Tenant['status'][] = ['正常', '即将到期', '已停用']

/** 租户全量数据：表格与顶部统计的唯一数据源，写操作后由接口返回最新列表覆盖 */
const tenants = ref<Tenant[]>([])
/** 用户全量数据：仅用于按租户统计成员数，不参与租户筛选 */
const users = ref<User[]>([])
/** 表格加载态：首次进入与数据刷新时切换 */
const loading = ref(false)
/** 筛选条件：关键词按名称包含匹配，套餐/状态为空表示不限 */
const keyword = ref('')
const planFilter = ref('')
const statusFilter = ref('')

/** 弹窗可见性；与 editing 配合区分新建与编辑 */
const visible = ref(false)
/** 当前编辑的租户；为 null 表示新建 */
const editing = ref<Tenant | null>(null)
/** 表单草稿：新建时重置为默认值，编辑时由 openEdit 回填 */
const form = reactive({
  name: '',
  plan: '专业版' as Tenant['plan'],
  seats: 50,
  expireAt: '',
  status: '正常' as Tenant['status']
})

/* ================= 配额与到期 ================= */
const quotaVisible = ref(false)
const quotaUsage = ref<TenantUsageView | null>(null)
const quotaInput = ref(0)
const quotaSaving = ref(false)
const quotaTenantId = ref('')

async function openQuota(tenant: Tenant) {
  quotaTenantId.value = tenant.id
  try {
    const usage = await api.tenantUsage(tenant.id)
    quotaUsage.value = usage
    quotaInput.value = usage.callQuota
    quotaVisible.value = true
  } catch (e) {
    Message.error((e as Error).message || '配额加载失败')
  }
}

async function saveQuota() {
  quotaSaving.value = true
  try {
    quotaUsage.value = await api.updateTenantQuota(quotaTenantId.value, quotaInput.value)
    Message.success('配额已更新')
  } catch (e) {
    Message.error((e as Error).message || '配额更新失败')
  } finally {
    quotaSaving.value = false
  }
}

/** 组合筛选结果：关键词对名称做包含匹配，套餐与状态做精确匹配 */
const filtered = computed(() => {
  const kw = keyword.value.trim()
  return tenants.value.filter(t => {
    // 任一条件不满足即排除，条件为空视为不限
    if (kw && !t.name.includes(kw)) return false
    if (planFilter.value && t.plan !== planFilter.value) return false
    if (statusFilter.value && t.status !== statusFilter.value) return false
    return true
  })
})

/** 统计指定状态的租户数量，供顶部指标卡展示 */
function countOf(status: Tenant['status']) {
  return tenants.value.filter(t => t.status === status).length
}

/** 按 tenantId 统计成员数；未绑定租户的账号不计入任何租户 */
function userCount(tenantId: string) {
  return users.value.filter(u => u.tenantId === tenantId).length
}

/** 席位占用百分比：四舍五入并封顶 100，避免超卖时进度条越界 */
function seatPercent(t: Tenant) {
  // 未配置席位时返回 0，避免除零
  if (!t.seats) return 0
  return Math.min(100, Math.round((t.usedSeats / t.seats) * 100))
}

/** 状态到标签样式的映射：正常-成功、即将到期-警告、已停用-危险 */
function statusClass(status: Tenant['status']) {
  return status === '正常' ? 'success' : status === '即将到期' ? 'warning' : 'danger'
}

/** 调用量格式化：过万折算为「万」并保留一位小数，否则原样展示 */
function formatCalls(n: number) {
  return n >= 10000 ? `${(n / 10000).toFixed(1)} 万` : String(n)
}

/** 首屏加载：依次拉取租户与用户；finally 保证异常时 loading 也能复位 */
async function load() {
  loading.value = true
  try {
    // 用户数据用于列表中的「成员数」统计
    tenants.value = await api.listTenants()
    users.value = await api.listUsers()
  } finally {
    loading.value = false
  }
}

/** 打开新建弹窗：清空 editing 并将表单重置为默认套餐/席位/状态 */
function openCreate() {
  editing.value = null
  Object.assign(form, {
    name: '',
    plan: '专业版' as Tenant['plan'],
    seats: 50,
    expireAt: '',
    status: '正常' as Tenant['status']
  })
  visible.value = true
}

/** 打开编辑弹窗：用当前行回填表单，editing 非空使提交走更新分支 */
function openEdit(t: Tenant) {
  editing.value = t
  Object.assign(form, {
    name: t.name, plan: t.plan, seats: t.seats, expireAt: t.expireAt, status: t.status
  })
  visible.value = true
}

/**
 * 保存：先校验名称必填与到期时间格式，再按 editing 分支调用新增/更新接口；
 * 接口内部会写审计日志并返回最新列表，这里直接覆盖本地数据。
 * @returns 是否保存成功，作为 Modal 的 on-before-ok 结果决定是否关闭
 */
async function submit(): Promise<boolean> {
  // 名称与日期是台账关键字段，校验不通过不发起请求
  if (!form.name.trim()) {
    Message.warning('请输入租户名称')
    return false
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(form.expireAt)) {
    Message.warning('到期时间格式应为 YYYY-MM-DD')
    return false
  }
  try {
    if (editing.value) {
      tenants.value = await api.updateTenant(editing.value.id, { ...form, name: form.name.trim() })
      Message.success('租户已更新')
    } else {
      tenants.value = await api.addTenant({ ...form, name: form.name.trim() })
      Message.success('租户已创建')
    }
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

/** 启用/停用租户：二次确认后调用接口；停用会使该租户成员无法登录，操作写入审计 */
function toggle(t: Tenant) {
  const next = t.status === '已停用' ? '启用' : '停用'
  // 二次确认，降低误操作导致整租户失联的风险
  Modal.confirm({
    title: `${next}租户`,
    content: `确认${next}「${t.name}」？停用后该租户成员将无法登录。`,
    okText: next,
    cancelText: '取消',
    onOk: async () => {
      tenants.value = await api.toggleTenant(t.id)
      Message.success(`已${next}`)
    }
  })
}

/** 进入页面即加载；路由守卫已保证仅超级管理员可见 */
onMounted(load)
</script>

<style scoped>
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
}
.quota-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; }
.quota-item { background: var(--fill-1); border-radius: 8px; padding: 10px 12px; display: flex; flex-direction: column; gap: 3px; }
.quota-item span { font-size: 11px; color: var(--ink-3); }
.quota-item b { font-size: 16px; }
.quota-item em { font-style: normal; font-size: 11px; color: var(--ink-3); }
.seat-line {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  margin-bottom: 5px;
}
.seat-bar {
  height: 5px;
  border-radius: 999px;
  background: var(--line-2);
  overflow: hidden;
}
.seat-bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #165dff, #7b61ff);
}
.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
@media (max-width: 1000px) {
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
