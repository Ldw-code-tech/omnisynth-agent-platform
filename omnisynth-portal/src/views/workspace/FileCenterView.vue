<template>
  <div class="file-center">
    <div class="page-head">
      <div>
        <h1>文件中心</h1>
        <div class="sub muted small" v-if="space">
          空间：{{ space.name }} · 存储：{{ space.storageBackend }}
          <a-tag v-if="space.degraded" color="orange" size="small">已降级本地</a-tag>
          <span class="mono">已用 {{ space.usedMb }}MB / {{ space.quotaMb }}MB · {{ space.fileCount }} 个文件</span>
        </div>
      </div>
      <div class="acts">
        <a-input-search
          v-model="keyword"
          placeholder="搜索文件名"
          style="width: 220px"
          allow-clear
          @search="doSearch"
          @clear="clearSearch"
        />
        <a-select v-model="extFilter" placeholder="类型" style="width: 120px" allow-clear @change="doSearch">
          <a-option value="docx">Word</a-option>
          <a-option value="pdf">PDF</a-option>
          <a-option value="xlsx">Excel</a-option>
          <a-option value="png">图片</a-option>
          <a-option value="md">Markdown</a-option>
        </a-select>
        <a-button-group>
          <a-button :type="viewMode === 'list' ? 'primary' : 'outline'" size="small" @click="viewMode = 'list'">
            列表
          </a-button>
          <a-button :type="viewMode === 'grid' ? 'primary' : 'outline'" size="small" @click="viewMode = 'grid'">
            网格
          </a-button>
        </a-button-group>
        <a-button @click="openMkdir"><template #icon><icon-plus /></template>新建目录</a-button>
        <a-button type="primary" :loading="uploading" @click="pickFiles">
          <template #icon><icon-upload /></template>上传文件
        </a-button>
      </div>
    </div>

    <!-- 面包屑导航：根目录 / 一级目录 / ... -->
    <a-breadcrumb class="crumbs">
      <a-breadcrumb-item v-for="c in crumbs" :key="c.path">
        <a @click="go(c.path)">{{ c.name }}</a>
      </a-breadcrumb-item>
    </a-breadcrumb>

    <!-- 隐藏的文件选择器：多选，选中后立即上传 -->
    <input
      ref="fileInput"
      type="file"
      multiple
      style="display: none"
      @change="onFilesPicked"
    />

    <!-- 上传进度条（多文件按批次整体展示） -->
    <a-alert v-if="uploading && uploadPercent > 0" class="upload-tip" type="info">
      正在上传 {{ uploadingNames }}… {{ uploadPercent }}%
      <a-progress :percent="uploadPercent / 100" size="small" />
    </a-alert>

    <!-- 列表视图 -->
    <div class="panel" v-if="viewMode === 'list'">
      <a-table :data="entries" :loading="loading" :pagination="false" row-key="id">
        <template #columns>
          <a-table-column title="名称">
            <template #cell="{ record }">
              <a-link @click="openEntry(record)">
                <icon-file v-if="record.entryType === 'FILE'" />
                <icon-folder v-else />
                {{ record.name }}
              </a-link>
              <a-tag v-if="record.source === 'TASK_OUTPUT'" color="arcoblue" size="small">产物</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="类型" :width="110">
            <template #cell="{ record }">{{ typeLabel(record) }}</template>
          </a-table-column>
          <a-table-column title="大小" :width="110">
            <template #cell="{ record }">
              <span class="mono">{{ record.entryType === 'DIR' ? '-' : formatSize(record.sizeBytes) }}</span>
            </template>
          </a-table-column>
          <a-table-column title="更新时间" :width="170">
            <template #cell="{ record }"><span class="small muted">{{ formatTime(record.updatedAt) }}</span></template>
          </a-table-column>
          <a-table-column title="操作" :width="230" fixed="right">
            <template #cell="{ record }">
              <template v-if="record.entryType === 'FILE'">
                <a-link @click="previewFile = record">预览</a-link>
                <a-divider direction="vertical" />
                <a-link @click="download(record)">下载</a-link>
                <a-divider direction="vertical" />
                <a-link @click="openIngest(record)">入库</a-link>
                <a-divider direction="vertical" />
              </template>
              <a-link @click="openRename(record)">重命名</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openMove(record)">移动</a-link>
              <a-divider direction="vertical" />
              <a-link status="danger" @click="confirmDelete(record)">删除</a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
      <a-empty v-if="!loading && !entries.length" description="目录为空，可上传文件或新建目录" />
    </div>

    <!-- 网格视图：图标卡片 -->
    <div class="grid" v-else>
      <div v-for="item in entries" :key="item.id" class="card" @dblclick="openEntry(item)">
        <div class="card-icon">
          <icon-folder v-if="item.entryType === 'DIR'" style="font-size: 34px; color: #f7ba1e" />
          <icon-file-image v-else-if="item.previewKind === 'IMAGE'" style="font-size: 34px; color: #00b42a" />
          <icon-file-pdf v-else-if="item.previewKind === 'PDF'" style="font-size: 34px; color: #f53f3f" />
          <icon-file v-else style="font-size: 34px; color: #4e5969" />
        </div>
        <div class="card-name" :title="item.name">{{ item.name }}</div>
        <div class="card-meta small muted">{{ item.entryType === 'DIR' ? '目录' : formatSize(item.sizeBytes) }}</div>
        <div class="card-acts">
          <a-button size="mini" type="text" v-if="item.entryType === 'FILE'" @click="previewFile = item">预览</a-button>
          <a-button size="mini" type="text" v-if="item.entryType === 'FILE'" @click="openIngest(item)">入库</a-button>
          <a-button size="mini" type="text" @click="confirmDelete(item)">删除</a-button>
        </div>
      </div>
      <a-empty v-if="!loading && !entries.length" description="目录为空" />
    </div>

    <!-- 新建目录 -->
    <a-modal v-model:visible="mkdirVisible" title="新建目录" :width="420" @before-ok="submitMkdir">
      <a-form :model="{ name: mkdirName }" layout="vertical">
        <a-form-item label="父目录">
          <a-input :model-value="currentPath" disabled />
        </a-form-item>
        <a-form-item label="目录名称" required>
          <a-input v-model="mkdirName" placeholder="如：会议纪要" allow-clear />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 重命名 -->
    <a-modal v-model:visible="renameVisible" title="重命名" :width="420" @before-ok="submitRename">
      <a-input v-model="renameName" allow-clear />
    </a-modal>

    <!-- 移动 -->
    <a-modal v-model:visible="moveVisible" title="移动到" :width="440" @before-ok="submitMove">
      <a-form :model="{ target: moveTargetPath }" layout="vertical">
        <a-form-item label="目标目录（留空表示根目录）">
          <a-input v-model="moveTargetPath" placeholder="/会议纪要/2026" allow-clear />
        </a-form-item>
        <div class="small muted">提示：不能移动到自身或其子目录中。</div>
      </a-form>
    </a-modal>

    <!-- 入库到知识库（T-M1-15）：复用 M17 解析管线，不另建解析器 -->
    <a-modal
      v-model:visible="ingestVisible"
      title="入库到知识库"
      :width="460"
      :ok-loading="ingesting"
      ok-text="确认入库"
      @before-ok="submitIngest"
    >
      <a-form :model="{ kb: ingestKbId }" layout="vertical">
        <a-form-item label="文件">
          <a-input :model-value="ingestTarget?.path" disabled />
        </a-form-item>
        <a-form-item label="目标知识库" required>
          <a-select
            v-model="ingestKbId"
            placeholder="请选择知识库"
            :loading="kbLoading"
            allow-clear
          >
            <a-option v-for="kb in kbList" :key="kb.id" :value="kb.id">{{ kb.name }}</a-option>
          </a-select>
          <div class="small muted" v-if="!kbLoading && !kbList.length">
            暂无知识库，请先在「知识库」页面创建。
          </div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 文件预览（T-M1-12）：按 previewKind 分支渲染 -->
    <a-modal v-model:visible="previewVisible" :title="previewFile?.name" :width="760" :footer="false">
      <div class="preview-box">
        <template v-if="previewFile">
          <img
            v-if="previewFile.previewKind === 'IMAGE'"
            :src="previewSrc"
            class="preview-image"
            alt="预览"
          />
          <iframe
            v-else-if="previewFile.previewKind === 'PDF'"
            :src="previewSrc"
            class="preview-frame"
          ></iframe>
          <pre v-else-if="previewFile.previewKind === 'TEXT'" class="preview-text">{{ previewText }}</pre>
          <div v-else-if="previewFile.previewKind === 'MARKDOWN'" class="preview-md">
            <pre>{{ previewText }}</pre>
          </div>
          <a-empty v-else description="该类型暂不支持在线预览，请下载查看" />
        </template>
      </div>
      <div class="preview-foot small muted" v-if="previewFile">
        {{ formatSize(previewFile.sizeBytes) }} · {{ previewFile.mimeType || '未知类型' }}
        <a-link @click="download(previewFile)">下载原文件</a-link>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 文件中心页面（M1 / T-M1-09 + T-M1-12）
 * ------------------------------------------------------------------
 * 1. 目录浏览：面包屑 + 列表 / 网格双视图切换；
 * 2. 文件操作：多文件上传（带进度）、新建目录、重命名、移动、
 *    删除（二次确认）、搜索（关键字 + 类型过滤）；
 * 3. 文件预览：图片 / PDF / 文本 / Markdown 内联预览，其余类型提示下载；
 * 4. 删除一律走 a-modal 二次确认，避免误删。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import {
  getDefaultWorkspace, getWorkspace, listFiles, uploadFiles, mkdir, rename, move,
  deleteFile, searchFiles, contentUrl,
  type WorkspaceView, type FileView, type DirectoryView
} from '@/api/workspace'
import { runtime } from '@/api/runtime'
import type { KnowledgeBase } from '@/types'

/** 当前工作空间（默认空间，登录即有） */
const space = ref<WorkspaceView | null>(null)
const route = useRoute()
/** 当前目录路径（根目录为 /） */
const currentPath = ref('/')
/** 目录内容 */
const dir = ref<DirectoryView | null>(null)
const entries = ref<FileView[]>([])
const loading = ref(false)

/** 视图模式：列表 / 网格 */
const viewMode = ref<'list' | 'grid'>('list')
/** 搜索条件 */
const keyword = ref('')
const extFilter = ref('')

/** 上传状态 */
const uploading = ref(false)
const uploadPercent = ref(0)
const uploadingNames = ref('')
const fileInput = ref<HTMLInputElement | null>(null)

/** 弹窗状态 */
const mkdirVisible = ref(false)
const mkdirName = ref('')
const renameVisible = ref(false)
const renameName = ref('')
const renameTarget = ref<FileView | null>(null)
const moveVisible = ref(false)
const moveTarget = ref<FileView | null>(null)
const moveTargetPath = ref('/')
/** 预览状态 */
const previewFile = ref<FileView | null>(null)
const previewText = ref('')
/** 入库到知识库状态（T-M1-15） */
const ingestVisible = ref(false)
const ingestTarget = ref<FileView | null>(null)
const ingestKbId = ref<string | undefined>(undefined)
const kbList = ref<KnowledgeBase[]>([])
const kbLoading = ref(false)
const ingesting = ref(false)
/** 预览弹窗可见性：关闭时同步清空预览文件 */
const previewVisible = computed({
  get: () => previewFile.value !== null,
  set: (val: boolean) => {
    if (!val) previewFile.value = null
  },
})

/** 面包屑：由后端 DirectoryView 返回，根目录兜底 */
const crumbs = computed(() => {
  const list = dir.value?.breadcrumbs?.length
    ? dir.value.breadcrumbs
    : [{ name: '全部文件', path: '/' }]
  return list
})

/** 预览地址（带 Token，鉴权开启时也可访问） */
const previewSrc = computed(() => {
  if (!space.value || !previewFile.value) return ''
  return contentUrl(space.value.id, previewFile.value.path)
})

onMounted(async () => {
  // 工作空间页跳转过来时带 ?ws=<id>，直接打开该空间；否则落到默认空间
  const target = typeof route.query.ws === 'string' ? route.query.ws : ''
  space.value = target ? await getWorkspace(target) : await getDefaultWorkspace()
  await refresh()
})

/** 刷新当前目录 */
async function refresh() {
  if (!space.value) return
  loading.value = true
  try {
    dir.value = await listFiles(space.value.id, currentPath.value)
    entries.value = dir.value.entries
  } finally {
    loading.value = false
  }
}

/** 进入目录 / 打开文件 */
function openEntry(item: FileView) {
  if (item.entryType === 'DIR') {
    currentPath.value = item.path
    refresh()
  } else {
    previewFile.value = item
  }
}

/** 面包屑跳转 */
function go(path: string) {
  currentPath.value = path
  refresh()
}

/* ---------------- 上传 ---------------- */

function pickFiles() {
  fileInput.value?.click()
}

async function onFilesPicked(e: Event) {
  const input = e.target as HTMLInputElement
  const files = Array.from(input.files || [])
  if (!files.length || !space.value) return
  uploading.value = true
  uploadPercent.value = 0
  uploadingNames.value = files.map(f => f.name).join('、')
  try {
    const results = await uploadFiles(space.value.id, currentPath.value, files, p => {
      uploadPercent.value = p.percent
    })
    const failed = results.filter(r => !r.success)
    if (failed.length) {
      Message.warning(`部分上传失败：${failed.map(f => `${f.name}（${f.message}）`).join('；')}`)
    } else {
      Message.success(`成功上传 ${results.length} 个文件`)
    }
    await refresh()
  } catch (err) {
    Message.error((err as Error).message)
  } finally {
    uploading.value = false
    input.value = ''
  }
}

/* ---------------- 目录与文件操作 ---------------- */

function openMkdir() {
  mkdirName.value = ''
  mkdirVisible.value = true
}

async function submitMkdir() {
  if (!space.value || !mkdirName.value.trim()) {
    Message.warning('请输入目录名称')
    return false
  }
  try {
    await mkdir(space.value.id, currentPath.value, mkdirName.value.trim())
    Message.success('目录已创建')
    await refresh()
    return true
  } catch (err) {
    Message.error((err as Error).message)
    return false
  }
}

function openRename(item: FileView) {
  renameTarget.value = item
  renameName.value = item.name
  renameVisible.value = true
}

async function submitRename() {
  if (!space.value || !renameTarget.value || !renameName.value.trim()) return false
  try {
    await rename(space.value.id, renameTarget.value.path, renameName.value.trim())
    Message.success('重命名成功')
    await refresh()
    return true
  } catch (err) {
    Message.error((err as Error).message)
    return false
  }
}

function openMove(item: FileView) {
  moveTarget.value = item
  moveTargetPath.value = '/'
  moveVisible.value = true
}

async function submitMove() {
  if (!space.value || !moveTarget.value) return false
  try {
    await move(space.value.id, moveTarget.value.path, moveTargetPath.value.trim() || '/')
    Message.success('移动成功')
    await refresh()
    return true
  } catch (err) {
    Message.error((err as Error).message)
    return false
  }
}

/* ---------------- 入库到知识库（T-M1-15） ---------------- */

/** 打开入库弹窗：懒加载知识库列表，避免每次进页面都请求 */
async function openIngest(item: FileView) {
  ingestTarget.value = item
  ingestKbId.value = undefined
  ingestVisible.value = true
  if (kbList.value.length) return
  kbLoading.value = true
  try {
    kbList.value = await runtime.listKnowledgeBases()
  } catch (err) {
    Message.error((err as Error).message)
  } finally {
    kbLoading.value = false
  }
}

/** 提交入库：后端走工作空间来源适配器，复用 M17 解析管线 */
async function submitIngest() {
  if (!ingestTarget.value) return false
  if (!ingestKbId.value) {
    Message.warning('请选择目标知识库')
    return false
  }
  ingesting.value = true
  try {
    await runtime.uploadKnowledgeWorkspace(ingestKbId.value, { path: ingestTarget.value.path })
    Message.success('已提交入库，正在解析入库队列')
    return true
  } catch (err) {
    Message.error((err as Error).message)
    return false
  } finally {
    ingesting.value = false
  }
}

/** 删除：二次确认，目录提示递归删除影响 */
function confirmDelete(item: FileView) {
  const isDir = item.entryType === 'DIR'
  Modal.confirm({
    title: '确认删除',
    content: isDir
      ? `目录「${item.name}」内的全部文件将一并删除（软删除，可在服务端恢复期找回）。`
      : `确认删除文件「${item.name}」吗？`,
    okText: '删除',
    cancelText: '取消',
    okButtonProps: { status: 'danger' },
    onOk: async () => {
      if (!space.value) return
      try {
        await deleteFile(space.value.id, item.path)
        Message.success('已删除')
        await refresh()
      } catch (err) {
        Message.error((err as Error).message)
      }
    }
  })
}

/* ---------------- 搜索 ---------------- */

/** 执行搜索：有关键字或类型过滤时切到搜索结果，否则回到目录浏览 */
async function doSearch() {
  if (!space.value) return
  if (!keyword.value.trim() && !extFilter.value) {
    await refresh()
    return
  }
  loading.value = true
  try {
    entries.value = await searchFiles(space.value.id, keyword.value.trim(), extFilter.value || undefined)
  } finally {
    loading.value = false
  }
}

function clearSearch() {
  extFilter.value = ''
  refresh()
}

/* ---------------- 预览与下载 ---------------- */

/** 打开预览弹窗时按需拉取文本类内容（图片 / PDF 走 iframe / img src） */
async function loadPreviewText() {
  if (!previewFile.value) return
  if (!['TEXT', 'MARKDOWN'].includes(previewFile.value.previewKind)) {
    previewText.value = ''
    return
  }
  try {
    const resp = await fetch(previewSrc.value)
    previewText.value = await resp.text()
  } catch {
    previewText.value = '（内容加载失败）'
  }
}

/** 下载：直接用浏览器跳转 content 接口（attachment 模式） */
function download(item: FileView) {
  if (!space.value) return
  window.open(contentUrl(space.value.id, item.path, true), '_blank')
}

/* ---------------- 工具函数 ---------------- */

function formatSize(bytes: number): string {
  if (!bytes) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  return `${(bytes / 1024 / 1024 / 1024).toFixed(2)} GB`
}

function formatTime(raw: string): string {
  if (!raw) return '-'
  return raw.replace('T', ' ').slice(0, 19)
}

function typeLabel(item: FileView): string {
  if (item.entryType === 'DIR') return '目录'
  return item.ext ? item.ext.toUpperCase() : '文件'
}

// 预览弹窗打开时联动拉取文本内容（图片 / PDF 走 iframe / img src，无需文本）
watch(previewFile, loadPreviewText)
</script>

<style lang="scss" scoped>
.file-center {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  flex-wrap: wrap;

  h1 {
    margin: 0 0 4px;
    font-size: 20px;
  }

  .acts {
    display: flex;
    gap: 8px;
    align-items: center;
    flex-wrap: wrap;
  }
}

.crumbs {
  padding: 4px 0;
}

.upload-tip {
  width: 100%;
}

.panel {
  background: var(--color-bg-2);
  border-radius: 8px;
  padding: 12px;
}

/* 网格视图：图标卡片流式排布 */
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 12px;
}

.card {
  background: var(--color-bg-2);
  border-radius: 8px;
  padding: 16px 12px;
  text-align: center;
  cursor: pointer;
  transition: box-shadow 0.2s;

  &:hover {
    box-shadow: 0 2px 8px rgba(0, 0, 0, 0.12);
  }

  .card-name {
    margin-top: 8px;
    font-size: 13px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .card-acts {
    margin-top: 6px;
    display: flex;
    justify-content: center;
    gap: 4px;
  }
}

.preview-box {
  min-height: 200px;
  max-height: 60vh;
  overflow: auto;

  .preview-image {
    max-width: 100%;
    display: block;
    margin: 0 auto;
  }

  .preview-frame {
    width: 100%;
    height: 60vh;
    border: none;
  }

  .preview-text,
  .preview-md pre {
    font-size: 12px;
    line-height: 1.6;
    white-space: pre-wrap;
    word-break: break-all;
  }
}

.preview-foot {
  margin-top: 8px;
  display: flex;
  gap: 12px;
  align-items: center;
}
</style>
