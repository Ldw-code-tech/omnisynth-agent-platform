<template>
  <!--
    系统管理 · 租户管理
    仅超级管理员可访问：维护租户、套餐、席位、到期状态与启停。
    生产口径：所有写操作先校验、再落库、最后写入审计日志。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>租户管理</h1>
        <div class="desc">统一维护组织租户、套餐、席位与到期状态；仅超级管理员可操作。</div>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建租户
        </a-button>
      </div>
    </div>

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
            <a-table-column title="操作" :width="150" fixed="right">
              <template #cell="{ record }">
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
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconPlus, IconSearch
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { Tenant, User } from '@/types'

const PLAN_OPTIONS: Tenant['plan'][] = ['标准版', '专业版', '旗舰版']
const STATUS_OPTIONS: Tenant['status'][] = ['正常', '即将到期', '已停用']

const tenants = ref<Tenant[]>([])
const users = ref<User[]>([])
const loading = ref(false)
const keyword = ref('')
const planFilter = ref('')
const statusFilter = ref('')

const visible = ref(false)
const editing = ref<Tenant | null>(null)
const form = reactive({
  name: '',
  plan: '专业版' as Tenant['plan'],
  seats: 50,
  expireAt: '',
  status: '正常' as Tenant['status']
})

const filtered = computed(() => {
  const kw = keyword.value.trim()
  return tenants.value.filter(t => {
    if (kw && !t.name.includes(kw)) return false
    if (planFilter.value && t.plan !== planFilter.value) return false
    if (statusFilter.value && t.status !== statusFilter.value) return false
    return true
  })
})

function countOf(status: Tenant['status']) {
  return tenants.value.filter(t => t.status === status).length
}

function userCount(tenantId: string) {
  return users.value.filter(u => u.tenantId === tenantId).length
}

function seatPercent(t: Tenant) {
  if (!t.seats) return 0
  return Math.min(100, Math.round((t.usedSeats / t.seats) * 100))
}

function statusClass(status: Tenant['status']) {
  return status === '正常' ? 'success' : status === '即将到期' ? 'warning' : 'danger'
}

function formatCalls(n: number) {
  return n >= 10000 ? `${(n / 10000).toFixed(1)} 万` : String(n)
}

async function load() {
  loading.value = true
  try {
    tenants.value = await api.listTenants()
    users.value = await api.listUsers()
  } finally {
    loading.value = false
  }
}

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

function openEdit(t: Tenant) {
  editing.value = t
  Object.assign(form, {
    name: t.name, plan: t.plan, seats: t.seats, expireAt: t.expireAt, status: t.status
  })
  visible.value = true
}

/** 保存前校验必填项与日期格式，避免脏数据进入台账 */
async function submit(): Promise<boolean> {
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

function toggle(t: Tenant) {
  const next = t.status === '已停用' ? '启用' : '停用'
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

onMounted(load)
</script>

<style scoped>
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
}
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
