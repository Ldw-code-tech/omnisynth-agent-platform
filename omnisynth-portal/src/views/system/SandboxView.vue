<script setup lang="ts">
/**
 * 沙箱运行态（M1）
 * ------------------------------------------------------------------
 * 1. 顶部展示当前运行时是否降级：未启用容器运行时时后端返回 degraded=true，
 *    这里如实提示原因，不伪造「运行中」；
 * 2. 卡片列出我的活跃沙箱（状态、资源配额、已用时长）；
 * 3. 选中一个沙箱后订阅 SSE 状态流，实时刷新状态与告警信息；
 * 4. 支持分配新沙箱、心跳续期、异常恢复、手动回收；
 * 5. 分配时必须选择工作空间：一个工作空间持有一个沙箱，多个工作空间可并行多开；
 * 6. 选中运行中的沙箱可直接在容器内执行命令，验证隔离环境可用。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconRefresh } from '@arco-design/web-vue/es/icon'
import { openSandboxStream, sandboxApi, type SandboxView } from '@/api/sandbox'
import { getDefaultWorkspace, listWorkspaces, type WorkspaceView } from '@/api/workspace'

const loading = ref(false)
const items = ref<SandboxView[]>([])
const active = ref<SandboxView | null>(null)
const acting = ref('')

/** 工作空间列表：用于分配沙箱时选择挂载目录，以及把 sandbox.workspaceId 反解成名称 */
const workspaces = ref<WorkspaceView[]>([])
/** 分配弹窗状态 */
const allocVisible = ref(false)
const allocWorkspaceId = ref<string>('')

/** 命令执行面板 */
const execCommand = ref('pwd && ls -la')
const execResult = ref<{ ok: boolean; text: string; exitCode: number } | null>(null)

let closeStream: (() => void) | null = null

const degraded = computed(() => items.value.find(item => item.degraded) || null)
const streamsSupported = computed(() => Boolean(active.value))

const STATUS_CLASS: Record<string, string> = {
  运行中: 'success',
  创建中: 'warning',
  恢复中: 'warning',
  已回收: '',
  异常: 'danger'
}

function statusClass(status: string): string {
  return STATUS_CLASS[status] || ''
}

/** 秒数转「x 分 y 秒」，便于直观看出距超时的剩余量 */
function humanDuration(seconds: number): string {
  if (!seconds) return '-'
  const m = Math.floor(seconds / 60)
  const s = seconds % 60
  return m ? `${m} 分 ${s} 秒` : `${s} 秒`
}

function applyView(view: SandboxView) {
  const idx = items.value.findIndex(item => item.id === view.id)
  if (idx >= 0) items.value[idx] = view
  else items.value.unshift(view)
  if (active.value?.id === view.id) active.value = view
}

function stopStream() {
  closeStream?.()
  closeStream = null
}

/** 订阅选中沙箱的状态流；断流后降级为手动刷新，不弹错误打断操作 */
function watch(id: string) {
  stopStream()
  closeStream = openSandboxStream(id, {
    onSnapshot: applyView,
    onStatus: applyView,
    onError: () => {
      closeStream = null
    }
  })
}

async function load() {
  loading.value = true
  try {
    items.value = await sandboxApi.listMine()
    if (!active.value && items.value.length) select(items.value[0])
    else if (active.value) {
      const latest = items.value.find(item => item.id === active.value?.id)
      active.value = latest || null
    }
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '加载沙箱列表失败')
  } finally {
    loading.value = false
  }
}

function select(item: SandboxView) {
  active.value = item
  if (item.status !== '已回收') watch(item.id)
  else stopStream()
}

async function allocate() {
  acting.value = 'allocate'
  try {
    const view = await sandboxApi.allocate(allocWorkspaceId.value ? { workspaceId: allocWorkspaceId.value } : {})
    applyView(view)
    select(view)
    allocVisible.value = false
    Message.success(view.degraded ? '沙箱已登记（运行时降级，未启动真实容器）' : '沙箱已分配')
    await load()
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '分配沙箱失败')
  } finally {
    acting.value = ''
  }
}

/** 打开分配弹窗：默认选中第一个还没有沙箱的工作空间，避免误复用已有沙箱 */
async function openAllocate() {
  await loadWorkspaces()
  const busy = new Set(items.value.map(item => item.workspaceId).filter(Boolean))
  const free = workspaces.value.find(ws => !busy.has(ws.id))
  allocWorkspaceId.value = free?.id || workspaces.value[0]?.id || ''
  allocVisible.value = true
}

async function loadWorkspaces() {
  try {
    const list = await listWorkspaces()
    workspaces.value = list
    // 没有个人空间时兜底拉一次默认空间（后端不存在会自动建）
    if (!list.length) workspaces.value = [await getDefaultWorkspace()]
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '加载工作空间失败')
  }
}

/** 工作空间展示名：列表未加载时退回 ID */
function workspaceLabel(id: string | null): string {
  if (!id) return '未绑定'
  const ws = workspaces.value.find(item => item.id === id)
  return ws ? `${ws.name}（${id}）` : id
}

/** 执行命令：后端只回合并输出，这里展示退出码与拦截原因 */
async function runCommand() {
  if (!active.value || !execCommand.value.trim()) return
  acting.value = 'exec'
  execResult.value = null
  try {
    const result = await sandboxApi.exec(active.value.id, {
      command: execCommand.value,
      timeoutSeconds: 60
    })
    if (result.blocked) {
      execResult.value = { ok: false, text: `命令被拦截：${result.reason || '命中安全策略'}`, exitCode: -1 }
    } else {
      const output = [result.reason, result.stdout, result.stderr].filter(Boolean).join('\n').trim()
      execResult.value = {
        ok: result.exitCode === 0,
        text: output || '（无输出）',
        exitCode: result.exitCode
      }
    }
    await load()
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '执行失败')
  } finally {
    acting.value = ''
  }
}

async function heartbeat() {
  if (!active.value) return
  acting.value = 'heartbeat'
  try {
    await sandboxApi.heartbeat(active.value.id)
    Message.success('已续期，空闲计时重置')
    await load()
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '心跳续期失败')
  } finally {
    acting.value = ''
  }
}

async function recover() {
  if (!active.value) return
  acting.value = 'recover'
  try {
    applyView(await sandboxApi.recover(active.value.id))
    Message.success('已发起恢复，数据卷已保留')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '恢复失败')
  } finally {
    acting.value = ''
  }
}

function recycle() {
  if (!active.value) return
  const target = active.value
  Modal.warning({
    title: '回收沙箱',
    content: `将立即释放沙箱 ${target.id} 占用的资源，容器内未落盘的中间文件会丢失。`,
    hideCancel: false,
    okText: '确认回收',
    cancelText: '取消',
    onOk: async () => {
      acting.value = 'recycle'
      try {
        applyView(await sandboxApi.recycle(target.id))
        stopStream()
        Message.success('已回收')
        await load()
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '回收失败')
      } finally {
        acting.value = ''
      }
    }
  })
}

onMounted(async () => {
  await loadWorkspaces()
  await load()
})
onBeforeUnmount(stopStream)
</script>

<template>
  <div class="sandbox-page">
    <div class="page-head">
      <div>
        <h1>沙箱运行态</h1>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="load">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" :loading="acting === 'allocate'" @click="openAllocate">分配沙箱</a-button>
      </div>
    </div>

    <a-alert v-if="degraded" type="warning" class="mb16">
      <template #title>沙箱运行时降级</template>
      {{ degraded.degradedReason || '未配置容器运行时，命令与文件操作在受限本地进程内执行' }}
    </a-alert>

    <div class="grid">
      <div class="panel list">
        <div class="panel-h"><b>我的沙箱</b><span class="chip">{{ items.length }} 个</span></div>
        <div v-if="!items.length && !loading" class="empty-box">暂无沙箱，点击右上角「分配沙箱」创建</div>
        <div
          v-for="item in items"
          :key="item.id"
          class="sandbox-row"
          :class="{ active: active?.id === item.id }"
          @click="select(item)"
        >
          <div class="row-main">
            <b class="mono">{{ item.id }}</b>
            <span class="chip" :class="statusClass(item.status)">
              <span class="dot"></span>{{ item.status }}
            </span>
            <span v-if="item.degraded" class="chip warning">降级</span>
          </div>
          <div class="row-sub small muted">
            运行时 {{ item.runtime }} · 镜像 {{ item.image || '未指定' }}
            · {{ item.cpuMilli }}m CPU / {{ item.memoryMb }}MB 内存
          </div>
          <div class="row-sub small muted">
            工作空间 {{ workspaceLabel(item.workspaceId) }}
          </div>
          <div class="row-sub small muted">
            空闲计时 {{ humanDuration(item.usedSeconds) }} / 上限 {{ item.maxMinutes }} 分钟
            · 最近活跃 {{ item.lastActiveAt || '-' }}
          </div>
        </div>
      </div>

      <div class="panel detail">
        <div class="panel-h"><b>详情</b></div>
        <div v-if="!active" class="empty-box">左侧选择一个沙箱查看详情</div>
        <template v-else>
          <div class="kv"><span>沙箱 ID</span><b class="mono">{{ active.id }}</b></div>
          <div class="kv"><span>状态</span>
            <span class="chip" :class="statusClass(active.status)">{{ active.status }}</span>
          </div>
          <div class="kv"><span>运行实例</span><span class="mono">{{ active.podName || '未启动' }}</span></div>
          <div class="kv"><span>工作空间</span><span class="mono">{{ workspaceLabel(active.workspaceId) }}</span></div>
          <div class="kv"><span>执行 ID</span><span class="mono">{{ active.executionId || '未绑定' }}</span></div>
          <div class="kv"><span>磁盘配额</span><span>{{ active.diskMb }} MB</span></div>
          <div class="kv"><span>创建时间</span><span>{{ active.createdAt || '-' }}</span></div>
          <div class="kv"><span>事件流</span>
            <span class="small muted">{{ streamsSupported && active.status !== '已回收' ? '已订阅状态变更' : '未订阅（已回收）' }}</span>
          </div>
          <a-alert v-if="active.statusMessage" type="info" class="mt16">{{ active.statusMessage }}</a-alert>
          <a-alert v-if="active.degradedReason" type="warning" class="mt16">{{ active.degradedReason }}</a-alert>
          <div class="ops">
            <a-button :loading="acting === 'heartbeat'" :disabled="active.status === '已回收'" @click="heartbeat">心跳续期</a-button>
            <a-button :loading="acting === 'recover'" :disabled="active.status === '已回收'" @click="recover">异常恢复</a-button>
            <a-button status="danger" :loading="acting === 'recycle'" :disabled="active.status === '已回收'" @click="recycle">回收</a-button>
          </div>

          <div class="exec">
            <div class="panel-h"><b>在沙箱内执行</b>
              <span class="small muted">危险命令由后端拦截；工作目录 /workspace，即所选工作空间</span>
            </div>
            <div class="exec-body">
              <a-textarea
                v-model="execCommand"
                :auto-size="{ minRows: 3, maxRows: 8 }"
                placeholder="例如：python3 -c &quot;print(1+1)&quot;"
                :disabled="active.status === '已回收'"
              />
              <div class="exec-acts">
                <a-button
                  type="primary"
                  :loading="acting === 'exec'"
                  :disabled="active.status === '已回收' || !execCommand.trim()"
                  @click="runCommand"
                >执行</a-button>
                <span v-if="execResult" class="chip" :class="execResult.ok ? 'success' : 'danger'">
                  退出码 {{ execResult.exitCode }}
                </span>
              </div>
              <pre v-if="execResult" class="exec-out" :class="{ bad: !execResult.ok }">{{ execResult.text }}</pre>
            </div>
          </div>
        </template>
      </div>
    </div>

    <a-modal v-model:visible="allocVisible" title="分配沙箱" :width="520" @ok="allocate">
      <a-form :model="{ allocWorkspaceId }" layout="vertical">
        <a-form-item label="工作空间" required>
          <a-select v-model="allocWorkspaceId" placeholder="选择要挂载的工作空间" allow-clear>
            <a-option v-for="ws in workspaces" :key="ws.id" :value="ws.id">
              {{ ws.name }}（{{ ws.id }}）
            </a-option>
          </a-select>
        </a-form-item>
      </a-form>
      <div class="small muted">
        每个工作空间各持有一个沙箱：同一工作空间重复分配会复用，不同工作空间可同时开多个。
        不选择则挂载到个人默认空间。
      </div>
      <template #okText>分配</template>
    </a-modal>
  </div>
</template>

<style scoped>
.sandbox-page { max-width: 1280px; }
.page-head h1 { margin: 0; }
.acts { display: flex; gap: 8px; }
.mb16 { margin-bottom: 16px; }
.mt16 { margin-top: 16px; }
.grid { display: grid; grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr); gap: 16px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; }
.panel-h { display: flex; align-items: center; gap: 8px; padding: 12px 16px; border-bottom: 1px solid var(--color-border-2); }
.list .panel-h { justify-content: flex-start; }
.sandbox-row { padding: 12px 16px; border-bottom: 1px solid var(--color-border-2); cursor: pointer; display: flex; flex-direction: column; gap: 4px; }
.sandbox-row:hover { background: var(--color-fill-1); }
.sandbox-row.active { background: var(--color-fill-2); box-shadow: inset 3px 0 0 rgb(var(--arcoblue-6)); }
.row-main { display: flex; align-items: center; gap: 8px; }
.row-sub { display: flex; flex-wrap: wrap; gap: 4px; }
.detail { padding-bottom: 16px; }
.kv { display: flex; justify-content: space-between; gap: 12px; padding: 10px 16px; border-bottom: 1px dashed var(--color-border-2); font-size: 13px; }
.kv > span:first-child { color: var(--color-text-3); }
.detail .mt16 { margin: 16px; }
.ops { display: flex; gap: 8px; padding: 16px; }
.detail .empty-box, .list .empty-box { padding: 24px 16px; color: var(--color-text-3); font-size: 13px; }
.chip { display: inline-flex; align-items: center; gap: 4px; padding: 0 8px; height: 20px; border-radius: 10px; font-size: 12px; border: 1px solid var(--color-border-2); }
.chip .dot { width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.chip.success { color: rgb(var(--green-6)); border-color: rgb(var(--green-3)); }
.chip.warning { color: rgb(var(--orange-6)); border-color: rgb(var(--orange-3)); }
.chip.danger { color: rgb(var(--red-6)); border-color: rgb(var(--red-3)); }
.mono { font-family: var(--mono, monospace); }
.exec { border-top: 1px solid var(--color-border-2); }
.exec-body { padding: 12px 16px 16px; display: flex; flex-direction: column; gap: 10px; }
.exec-acts { display: flex; align-items: center; gap: 10px; }
.exec-out {
  margin: 0; padding: 10px 12px; max-height: 260px; overflow: auto;
  background: var(--color-fill-2); border-radius: 6px;
  font-family: var(--mono, monospace); font-size: 12px; line-height: 1.55; white-space: pre-wrap;
}
.exec-out.bad { color: rgb(var(--red-6)); }
@media (max-width: 960px) { .grid { grid-template-columns: 1fr; } }
</style>
