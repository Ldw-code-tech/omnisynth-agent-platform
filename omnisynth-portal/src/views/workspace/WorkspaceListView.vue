<script setup lang="ts">
/**
 * 工作空间（运行目录）
 * ------------------------------------------------------------------
 * 1. 列出我的全部工作空间：个人默认空间 + 自建运行空间；
 * 2. 支持新建工作空间，作为任务/项目的独立运行目录；
 * 3. 每个工作空间可各挂一个沙箱并行运行，这里直接提供「分配沙箱」入口，
 *    分配成功后跳转沙箱运行态页查看容器与执行命令。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import { IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import { createMySpace, deleteWorkspace, listWorkspaces, type WorkspaceView } from '@/api/workspace'
import { sandboxApi, type SandboxView } from '@/api/sandbox'

const router = useRouter()

const loading = ref(false)
const creating = ref(false)
const allocating = ref('')
const spaces = ref<WorkspaceView[]>([])
const sandboxes = ref<SandboxView[]>([])
const createVisible = ref(false)
const newName = ref('')

/** 工作空间 ID → 已挂沙箱，用于展示「运行中 / 未分配」 */
const sandboxByWorkspace = computed(() => {
  const map: Record<string, SandboxView> = {}
  sandboxes.value.forEach(item => {
    if (item.workspaceId) map[item.workspaceId] = item
  })
  return map
})

async function load() {
  loading.value = true
  try {
    const [spaceList, sandboxList] = await Promise.all([listWorkspaces(), sandboxApi.listMine()])
    spaces.value = spaceList
    sandboxes.value = sandboxList
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '加载工作空间失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  newName.value = ''
  createVisible.value = true
}

async function submitCreate() {
  const name = newName.value.trim()
  if (!name) {
    Message.warning('请填写工作空间名称')
    return
  }
  creating.value = true
  try {
    const view = await createMySpace({ name })
    spaces.value.unshift(view)
    createVisible.value = false
    Message.success('工作空间已创建')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '创建工作空间失败')
  } finally {
    creating.value = false
  }
}

/** 为该工作空间分配沙箱：同一空间幂等复用，不同空间各自独立 */
async function allocate(item: WorkspaceView) {
  allocating.value = item.id
  try {
    const view = await sandboxApi.allocate({ workspaceId: item.id })
    sandboxes.value = [
      view,
      ...sandboxes.value.filter(exist => exist.id !== view.id)
    ]
    Message.success(`沙箱已就绪：${view.id}`)
    router.push('/system/sandbox')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '分配沙箱失败')
  } finally {
    allocating.value = ''
  }
}

function openFiles(item: WorkspaceView) {
  router.push({ path: '/workspace/files', query: { ws: item.id } })
}

function confirmDelete(item: WorkspaceView) {
  if (item.isDefault) {
    Message.warning('默认工作空间不可删除')
    return
  }
  Modal.warning({
    title: '删除工作空间',
    content: `删除「${item.name}」后其下文件将无法在文件中心访问，已分配的沙箱请先在沙箱页回收。`,
    okText: '确认删除',
    cancelText: '取消',
    hideCancel: false,
    onOk: async () => {
      try {
        await deleteWorkspace(item.id)
        spaces.value = spaces.value.filter(exist => exist.id !== item.id)
        Message.success('已删除')
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除失败')
      }
    }
  })
}

onMounted(load)
</script>

<template>
  <div class="space-page">
    <div class="page-head">
      <div>
        <h1>工作空间</h1>
        <div class="sub muted small">
          每个工作空间是独立的运行目录，任务与沙箱都在此目录内读写；不同工作空间可同时各跑一个沙箱。
        </div>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="load">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建工作空间
        </a-button>
      </div>
    </div>

    <a-spin :loading="loading" style="width: 100%">
      <div v-if="!spaces.length && !loading" class="empty-box">
        暂无工作空间，点击右上角「新建工作空间」创建
      </div>
      <div class="cards">
        <div v-for="item in spaces" :key="item.id" class="card">
          <div class="card-h">
            <b>{{ item.name }}</b>
            <span v-if="item.isDefault" class="chip">默认</span>
            <span class="chip" :class="sandboxByWorkspace[item.id] ? 'success' : ''">
              {{ sandboxByWorkspace[item.id] ? '沙箱运行中' : '未分配沙箱' }}
            </span>
          </div>
          <div class="mono small muted">{{ item.id }}</div>
          <div class="small muted">
            已用 {{ item.usedMb }}MB / {{ item.quotaMb }}MB · {{ item.fileCount }} 个文件
            · 存储 {{ item.storageBackend }}
          </div>
          <div v-if="sandboxByWorkspace[item.id]" class="mono small muted">
            沙箱 {{ sandboxByWorkspace[item.id].id }} · {{ sandboxByWorkspace[item.id].status }}
          </div>
          <div class="card-acts">
            <a-button size="small" @click="openFiles(item)">文件</a-button>
            <a-button
              size="small"
              type="primary"
              :loading="allocating === item.id"
              @click="allocate(item)"
            >分配沙箱</a-button>
            <a-button size="small" status="danger" :disabled="item.isDefault" @click="confirmDelete(item)">
              删除
            </a-button>
          </div>
        </div>
      </div>
    </a-spin>

    <a-modal v-model:visible="createVisible" title="新建工作空间" :width="460" :on-before-ok="() => true">
      <a-input v-model="newName" placeholder="例如：数据分析、爬虫抓取" :max-length="40" show-word-limit allow-clear />
      <template #footer>
        <a-button @click="createVisible = false">取消</a-button>
        <a-button type="primary" :loading="creating" @click="submitCreate">创建</a-button>
      </template>
    </a-modal>
  </div>
</template>

<style scoped>
.space-page { max-width: 1280px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 0 0 4px; }
.acts { display: flex; gap: 8px; }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 12px; }
.card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; display: flex; flex-direction: column; gap: 6px; }
.card-h { display: flex; align-items: center; gap: 8px; }
.card-acts { display: flex; gap: 8px; margin-top: 8px; }
.chip { display: inline-flex; align-items: center; padding: 0 8px; height: 20px; border-radius: 10px; font-size: 12px; border: 1px solid var(--color-border-2); }
.chip.success { color: rgb(var(--green-6)); border-color: rgb(var(--green-3)); }
.mono { font-family: var(--mono, monospace); }
.empty-box { padding: 24px 16px; color: var(--color-text-3); font-size: 13px; background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; }
</style>
