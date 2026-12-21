<template>
  <div class="channel-page">
    <div class="page-head">
      <div>
        <h1>发布渠道</h1>
        <p class="sub">把智能体以网页组件或接口形式发布到官网、帮助中心与第三方系统，鉴权复用所属应用 AppKey</p>
      </div>
      <div class="row gap8">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建渠道
        </a-button>
      </div>
    </div>

    <div class="stats">
      <div class="stat-card">
        <div class="k">渠道总数</div>
        <div class="v">{{ channels.length }}<small>个</small></div>
        <div class="d">已配置的发布渠道</div>
      </div>
      <div class="stat-card">
        <div class="k">启用中</div>
        <div class="v">{{ enabledCount }}<small>个</small></div>
        <div class="d">对外可访问的渠道</div>
      </div>
      <div class="stat-card">
        <div class="k">嵌入形态</div>
        <div class="v">{{ embedCount }}<small>个</small></div>
        <div class="d">其余为悬浮挂件</div>
      </div>
      <div class="stat-card">
        <div class="k">累计调用</div>
        <div class="v">{{ totalCalls.toLocaleString() }}<small>次</small></div>
        <div class="d">计入所属应用计量账单</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>渠道清单</b>
          <span class="chip">{{ channels.length }} 个</span>
          <span class="chip success">{{ enabledCount }} 个启用</span>
        </div>
        <a-input
          v-model="keyword"
          placeholder="搜索渠道名称 / 应用"
          allow-clear
          style="width: 240px"
        />
      </div>

      <a-table :data="filtered" :pagination="false" row-key="id" :loading="loading">
        <template #columns>
          <a-table-column title="渠道" :width="220">
            <template #cell="{ record }">
              <b>{{ record.name }}</b>
              <div class="small muted mono">{{ record.id }}</div>
            </template>
          </a-table-column>
          <a-table-column title="所属应用" :width="160">
            <template #cell="{ record }">
              <span>{{ record.appName || record.appId }}</span>
              <div class="small muted mono">{{ record.appId }}</div>
            </template>
          </a-table-column>
          <a-table-column title="形态" :width="110">
            <template #cell="{ record }">
              <span class="chip" :class="record.mode === 'widget' ? 'cyan' : 'primary'">
                {{ record.mode === 'widget' ? '悬浮挂件' : '内嵌面板' }}
              </span>
            </template>
          </a-table-column>
          <a-table-column title="智能体" :width="160">
            <template #cell="{ record }">
              <span v-if="record.agentId" class="mono small">{{ record.agentId }}</span>
              <span v-else class="small muted">未绑定</span>
            </template>
          </a-table-column>
          <a-table-column title="域名白名单" :width="200">
            <template #cell="{ record }">
              <span v-if="!record.allowedDomains.length" class="small muted">不限制</span>
              <div v-else class="domains">
                <span v-for="d in record.allowedDomains.slice(0, 3)" :key="d" class="chip">{{ d }}</span>
                <span v-if="record.allowedDomains.length > 3" class="small muted">
                  +{{ record.allowedDomains.length - 3 }}
                </span>
              </div>
            </template>
          </a-table-column>
          <a-table-column title="调用" :width="90">
            <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
          </a-table-column>
          <a-table-column title="状态" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="record.status === '启用' ? 'success' : 'warning'">{{ record.status }}</span>
            </template>
          </a-table-column>
          <a-table-column title="更新时间" data-index="updatedAt" :width="150" />
          <a-table-column title="操作" :width="300" fixed="right">
            <template #cell="{ record }">
              <a-button size="mini" type="primary" @click="openCode(record)">嵌入代码</a-button>
              <a-button size="mini" style="margin-left: 6px" @click="openEdit(record)">编辑</a-button>
              <a-button
                size="mini"
                style="margin-left: 6px"
                :status="record.status === '启用' ? 'warning' : 'success'"
                @click="toggleStatus(record)"
              >
                {{ record.status === '启用' ? '停用' : '启用' }}
              </a-button>
              <a-button size="mini" status="danger" style="margin-left: 6px" @click="remove(record)">删除</a-button>
            </template>
          </a-table-column>
        </template>
      </a-table>
      <a-empty v-if="!loading && !channels.length" description="暂无渠道，点击「新建渠道」开始发布" />
    </div>

    <!-- 新建 / 编辑 -->
    <a-modal
      v-model:visible="formVisible"
      :title="editingId ? '编辑渠道' : '新建渠道'"
      :width="620"
      :mask-closable="false"
      @ok="submit"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="所属应用 / 智能体" required>
          <a-row :gutter="8">
            <a-col :span="12">
              <a-select
                v-model="form.appId"
                placeholder="选择应用"
                :disabled="!!editingId"
              >
                <a-option v-for="app in apps" :key="app.id" :value="app.id">{{ app.name }}</a-option>
              </a-select>
            </a-col>
            <a-col :span="12">
              <a-select v-model="form.agentId" placeholder="选择智能体（必选）" allow-clear>
                <a-option v-for="agent in agents" :key="agent.id" :value="agent.id">{{ agent.name }}</a-option>
              </a-select>
            </a-col>
          </a-row>
          <div class="small muted mt6">渠道只能使用所属应用创建的 AppKey，智能体决定回答内容</div>
        </a-form-item>
        <a-form-item label="渠道名称" required>
          <a-input v-model="form.name" placeholder="例如：官网在线助手" :max-length="120" show-word-limit />
        </a-form-item>
        <a-form-item label="嵌入形态">
          <a-radio-group v-model="form.mode">
            <a-radio value="embed">内嵌面板</a-radio>
            <a-radio value="widget">悬浮挂件</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="面板标题">
          <a-input v-model="form.title" placeholder="默认使用渠道名称" :max-length="120" />
        </a-form-item>
        <a-form-item label="欢迎语">
          <a-textarea v-model="form.greeting" placeholder="访客打开面板时展示的第一句话" :max-length="500" :auto-size="{ minRows: 2 }" />
        </a-form-item>
        <a-form-item label="域名白名单">
          <a-select
            v-model="form.allowedDomains"
            mode="tags"
            placeholder="输入域名后回车，例如 www.example.com"
            allow-clear
            allow-create
          />
          <div class="small muted mt6">留空表示不限制来源；填写 example.com 时自动放行其子域，不要带协议与端口</div>
        </a-form-item>
        <a-form-item label="主题色">
          <a-input v-model="form.themeColor" placeholder="#165DFF" style="width: 160px" />
          <span class="color-dot" :style="{ background: form.themeColor }" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 嵌入代码 -->
    <a-drawer v-model:visible="codeVisible" :width="640" title="嵌入代码" unmount-on-close>
      <template v-if="activeChannel">
        <div class="small muted mb12">
          渠道 <b class="mono">{{ activeChannel.id }}</b> · 状态 {{ activeChannel.status }}；
          AppKey 请在「开发者中心 → 应用与密钥」中为所属应用创建后填入
        </div>
        <div class="code-block">
          <div class="code-h">
            <b>内嵌面板（iframe）</b>
            <a-button size="mini" @click="copy(activeChannel.embedHtml)">复制</a-button>
          </div>
          <pre>{{ activeChannel.embedHtml }}</pre>
        </div>
        <div class="code-block mt12">
          <div class="code-h">
            <b>悬浮挂件（JS SDK）</b>
            <a-button size="mini" @click="copy(withKey(activeChannel.sdkScript))">复制</a-button>
          </div>
          <pre>{{ withKey(activeChannel.sdkScript) }}</pre>
        </div>
        <div class="code-block mt12">
          <div class="code-h">
            <b>接口直接对接</b>
            <a-button size="mini" @click="copy(askSample(activeChannel))">复制</a-button>
          </div>
          <pre>{{ askSample(activeChannel) }}</pre>
        </div>
      </template>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 发布渠道（T-M11-05）
 * - 渠道不新建密钥与计量体系：鉴权复用所属应用 AppKey，计量计入应用账单；
 * - 页面负责渠道配置、启停、嵌入代码生成与复制，代码文本全部来自后端，前端只做展示；
 * - 匿名侧接口为 /api/v1/public/channel/{id}/config 与 /ask，由 iframe 外壳与 SDK 调用。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  api, channelApi, type DevAppView, type DevChannelPayload, type DevChannelView
} from '@/api'
import type { Agent } from '@/types'

const loading = ref(false)
const keyword = ref('')
const channels = ref<DevChannelView[]>([])
const apps = ref<DevAppView[]>([])
const agents = ref<Agent[]>([])

const formVisible = ref(false)
const editingId = ref('')
const form = ref<{ appId: string; agentId: string; name: string; mode: string; title: string; greeting: string; themeColor: string; allowedDomains: string[] }>({
  appId: '', agentId: '', name: '', mode: 'embed', title: '', greeting: '', themeColor: '#165DFF', allowedDomains: []
})
const codeVisible = ref(false)
const activeChannel = ref<DevChannelView | null>(null)

const enabledCount = computed(() => channels.value.filter(c => c.status === '启用').length)
const embedCount = computed(() => channels.value.filter(c => c.mode === 'embed').length)
const totalCalls = computed(() => channels.value.reduce((sum, c) => sum + c.calls, 0))
const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return channels.value
  return channels.value.filter(c =>
    c.name.toLowerCase().includes(kw) || (c.appName || '').toLowerCase().includes(kw) || c.appId.toLowerCase().includes(kw))
})

onMounted(loadAll)

async function loadAll() {
  loading.value = true
  try {
    const [channelList, appList, agentList] = await Promise.all([
      api.listDevChannels(),
      api.listDevApps().catch(() => [] as DevAppView[]),
      api.listAgents().catch(() => [] as Agent[])
    ])
    channels.value = channelList
    apps.value = appList
    agents.value = agentList
  } catch (e) {
    Message.error((e as Error).message || '加载渠道失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = ''
  form.value = {
    appId: apps.value[0]?.id || '',
    agentId: '',
    name: '',
    mode: 'embed',
    title: '',
    greeting: '',
    themeColor: '#165DFF',
    allowedDomains: []
  }
  formVisible.value = true
}

function openEdit(channel: DevChannelView) {
  editingId.value = channel.id
  form.value = {
    appId: channel.appId,
    agentId: channel.agentId || '',
    name: channel.name,
    mode: channel.mode || 'embed',
    title: channel.title || '',
    greeting: channel.greeting || '',
    themeColor: channel.themeColor || '#165DFF',
    allowedDomains: [...channel.allowedDomains]
  }
  formVisible.value = true
}

/**
 * 提交创建或更新：把表单收敛成后端契约字段，
 * 后端对模式、主题色、域名格式做二次校验，前端只做必填提示
 */
async function submit() {
  const f = form.value
  const name = f.name.trim()
  if (!f.appId) {
    Message.warning('请选择所属应用')
    return
  }
  if (!f.agentId) {
    Message.warning('请绑定智能体')
    return
  }
  if (!name) {
    Message.warning('请填写渠道名称')
    return
  }
  const payload: DevChannelPayload = {
    agentId: f.agentId,
    name,
    mode: f.mode,
    title: f.title.trim(),
    greeting: f.greeting.trim(),
    themeColor: f.themeColor.trim(),
    allowedDomains: f.allowedDomains.map(d => d.trim()).filter(Boolean)
  }
  try {
    if (editingId.value) {
      const updated = await api.updateDevChannel(editingId.value, payload)
      const index = channels.value.findIndex(c => c.id === updated.id)
      if (index >= 0) channels.value[index] = updated
      Message.success('渠道已更新')
    } else {
      const created = await api.createDevChannel({ ...payload, appId: f.appId })
      channels.value = [created, ...channels.value]
      Message.success('渠道已创建')
    }
    formVisible.value = false
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
  }
}

/** 启停切换走同一条局部更新接口，只传 status */
async function toggleStatus(channel: DevChannelView) {
  const next = channel.status === '启用' ? '停用' : '启用'
  try {
    const updated = await api.updateDevChannel(channel.id, { status: next })
    const index = channels.value.findIndex(c => c.id === updated.id)
    if (index >= 0) channels.value[index] = updated
    Message.success(`渠道已${next}`)
  } catch (e) {
    Message.error((e as Error).message || '状态更新失败')
  }
}

function remove(channel: DevChannelView) {
  Modal.warning({
    title: '删除渠道',
    content: `确定删除渠道「${channel.name}」吗？删除后已嵌入的页面将无法继续对话。`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.deleteDevChannel(channel.id)
        channels.value = channels.value.filter(c => c.id !== channel.id)
        Message.success('渠道已删除')
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

function openCode(channel: DevChannelView) {
  activeChannel.value = channel
  codeVisible.value = true
}

/** SDK 片段补一个 data-appkey 占位，提示接入方替换为真实密钥 */
function withKey(sdk: string): string {
  return sdk.replace('data-channel=', 'data-appkey="<你的 AppKey>"\n  data-channel=')
}

function askSample(channel: DevChannelView): string {
  const origin = channel.allowedDomains[0] || 'www.example.com'
  return `curl -X POST ${location.origin}${channelApi.publicAskUrl(channel.id)} \\
  -H "Content-Type: application/json" \\
  -H "Origin: https://${origin}" \\
  -d '{"appKey":"<你的 AppKey>","question":"你好"}'`
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    Message.success('已复制')
  } catch {
    Message.warning('浏览器未授权剪贴板，请手动选中复制')
  }
}
</script>

<style scoped>
.channel-page { display: flex; flex-direction: column; gap: 16px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; }
.page-head h1 { font-size: 20px; margin: 0; }
.page-head .sub { margin: 4px 0 0; color: var(--color-text-3); font-size: 13px; }
.stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.stat-card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.stat-card .k { color: var(--color-text-3); font-size: 13px; }
.stat-card .v { font-size: 24px; font-weight: 600; margin-top: 6px; }
.stat-card .v small { font-size: 12px; color: var(--color-text-3); margin-left: 4px; font-weight: 400; }
.stat-card .d { color: var(--color-text-3); font-size: 12px; margin-top: 4px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.row { display: flex; align-items: center; }
.gap8 { gap: 8px; }
.mt6 { margin-top: 6px; }
.mt12 { margin-top: 12px; }
.mb12 { margin-bottom: 12px; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: ui-monospace, Menlo, Consolas, monospace; }
.chip { display: inline-block; padding: 0 8px; height: 20px; line-height: 20px; border-radius: 10px; font-size: 12px; background: var(--color-fill-2); margin-right: 4px; }
.chip.success { background: rgb(var(--green-1)); color: rgb(var(--green-6)); }
.chip.warning { background: rgb(var(--orange-1)); color: rgb(var(--orange-6)); }
.chip.primary { background: rgb(var(--primary-1)); color: rgb(var(--primary-6)); }
.chip.cyan { background: rgb(var(--arcoblue-1)); color: rgb(var(--arcoblue-6)); }
.domains { display: flex; flex-wrap: wrap; gap: 4px; }
.color-dot { display: inline-block; width: 18px; height: 18px; border-radius: 4px; margin-left: 8px; vertical-align: middle; border: 1px solid var(--color-border-2); }
.code-block { border: 1px solid var(--color-border-2); border-radius: 6px; overflow: hidden; }
.code-h { display: flex; justify-content: space-between; align-items: center; padding: 8px 12px; background: var(--color-fill-2); }
.code-block pre { margin: 0; padding: 12px; font-size: 12px; line-height: 1.6; white-space: pre-wrap; word-break: break-all; font-family: ui-monospace, Menlo, Consolas, monospace; background: var(--color-bg-1); }
</style>
