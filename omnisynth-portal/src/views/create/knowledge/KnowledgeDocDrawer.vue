<template>
  <!-- 文档管理：本地上传 / 网页 / 工作空间 / 数据源四路入库与失败重试 -->
  <a-modal
    :visible="visible"
    :width="960"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="close"
  >
    <template #title>
      <span>文档管理<span class="muted small"> · {{ kb?.name || '' }}</span></span>
    </template>
    <div v-if="kb" class="test-wrap">
      <div class="notice info">
        <icon-file />
        支持 {{ fileTypes.join(' / ') || 'PDF / Office / HTML / 图片 / 文本' }}，入库后自动切分与向量化。
      </div>

      <a-tabs v-model:active-key="ingestTab" class="mt8" size="small">
        <!-- 本地上传（T-KB-16 原型还原）：自定义拖拽区 + 多选，最多 3 个并发上传，进度在右下角上传任务面板查看 -->
        <a-tab-pane key="upload" title="本地上传">
          <a-upload draggable multiple :auto-upload="false" :file-list="pendingFiles" @change="onFilePick">
            <template #upload-button>
              <div class="upload-zone">
                <icon-upload :size="22" />
                <div class="mt8"><b>点击或拖拽文件到此处上传</b></div>
                <div class="small muted mt4">支持一次选择多个文件，单个文件不超过 200 MB</div>
              </div>
            </template>
          </a-upload>
          <div class="row between mt8">
            <span class="small muted">
              支持多选 · 最多 3 个并发上传，进度与解析状态在右下角「上传任务」查看
            </span>
            <a-select v-model="ingestStrategy" size="small" style="width: 150px">
              <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
            </a-select>
            <a-button
              type="primary"
              size="small"
              :loading="uploading"
              :disabled="!pendingFiles.length"
              @click="submitFileUpload"
            >
              上传并切分{{ pendingFiles.length > 1 ? `（${pendingFiles.length}）` : '' }}
            </a-button>
          </div>
        </a-tab-pane>

        <!-- 网页抓取 -->
        <a-tab-pane key="url" title="网页抓取">
          <a-input v-model="urlForm.url" placeholder="https://example.com/policy.html" allow-clear />
          <div class="row between mt8">
            <a-input v-model="urlForm.title" placeholder="标题（可选，留空取网页标题）" allow-clear style="flex: 1" />
            <a-button type="primary" size="small" :loading="ingesting" @click="submitUrl">抓取入库</a-button>
          </div>
        </a-tab-pane>

        <!-- 工作空间接入 -->
        <a-tab-pane key="workspace" title="工作空间">
          <a-input
            v-model="workspaceForm.path"
            placeholder="工作空间文件路径，例如：/shared/policy/2026制度.pdf"
            allow-clear
          />
          <div class="row between mt8">
            <span class="small muted">直接引用工作空间内已有文件，不重复上传</span>
            <a-button type="primary" size="small" :loading="ingesting" @click="submitWorkspace">接入</a-button>
          </div>
        </a-tab-pane>

        <!-- 第三方数据源 -->
        <a-tab-pane key="datasource" title="数据源">
          <a-select v-model="dsForm.code" placeholder="选择数据源" class="mb8" @change="onSourceChange">
            <a-option v-for="s in sources" :key="s.code" :value="s.code" :disabled="!s.available">
              {{ s.name }}{{ s.available ? '' : '（未配置）' }}
            </a-option>
          </a-select>
          <div v-if="currentSource">
            <div class="small muted mb8">{{ currentSource.description }}</div>
            <div v-for="p in currentSource.params" :key="p.key" class="ds-param">
              <span class="small">{{ p.label }}<span v-if="p.required" class="req">*</span></span>
              <a-input v-model="dsForm.params[p.key]" :placeholder="p.placeholder || p.key" allow-clear size="small" />
            </div>
            <div class="row between mt8">
              <a-button size="small" :loading="dsLoading" @click="loadSourceItems">加载条目</a-button>
              <a-button
                type="primary"
                size="small"
                :loading="ingesting"
                :disabled="!dsForm.itemId"
                @click="submitDatasource"
              >
                接入选中条目
              </a-button>
            </div>
            <a-select v-model="dsForm.itemId" placeholder="选择要接入的条目" class="mt8">
              <a-option v-for="it in sourceItems" :key="it.id" :value="it.uri">{{ it.title }}</a-option>
            </a-select>
          </div>
        </a-tab-pane>

        <!-- 切分预览 -->
        <a-tab-pane key="preview" title="切分预览">
          <a-textarea
            v-model="previewForm.content"
            placeholder="粘贴一段正文，预览切分效果（不落库）"
            :rows="5"
            allow-clear
          />
          <div class="row between mt8">
            <a-select v-model="previewForm.strategy" size="small" style="width: 150px">
              <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
            </a-select>
            <a-button size="small" :loading="previewLoading" @click="runPreview">预览切分</a-button>
          </div>
          <div v-if="previewResult" class="mt8">
            <div class="small muted mb8">
              策略 {{ strategyLabel(previewResult.strategy) }} · 共 {{ previewResult.total }} 片 · 展示前
              {{ previewResult.items.length }} 片
            </div>
            <div v-for="c in previewResult.items" :key="c.seq" class="cite-item">
              <div class="row between">
                <b>#{{ c.seq }}</b>
                <span class="small muted">{{ c.chars }} 字</span>
              </div>
              <p class="preview-text">{{ c.content }}</p>
              <div v-if="c.headingPath" class="small muted">标题路径：{{ c.headingPath }}</div>
            </div>
          </div>
        </a-tab-pane>
      </a-tabs>

      <a-divider />
      <div class="doc-layout">
        <!-- 文件夹树（T-KB-06）：支持三级层级，点击按文件夹过滤文档 -->
        <div class="folder-pane">
          <div class="folder-item" :class="{ active: !activeFolderId }" @click="selectFolder('')">
            全部文档
          </div>
          <div
            class="folder-item"
            :class="{ active: activeFolderId === 'root' }"
            @click="selectFolder('root')"
          >
            根目录
          </div>
          <div
            v-for="f in folders"
            :key="f.id"
            class="folder-item"
            :class="{ active: activeFolderId === f.id }"
            :style="{ paddingLeft: `${8 + folderDepth(f) * 12}px` }"
            @click="selectFolder(f.id)"
          >
            {{ f.name }}<span class="small muted"> {{ f.docCount }}</span>
          </div>
          <div v-if="folderAdding" class="mt8">
            <a-input
              v-model="folderName"
              size="small"
              placeholder="文件夹名称"
              @press-enter="createFolder"
            />
            <div class="row between mt8">
              <a-link class="small" @click="folderAdding = false">取消</a-link>
              <a-link class="small" @click="createFolder">创建</a-link>
            </div>
          </div>
          <template v-else>
            <a-link class="folder-act" @click="folderAdding = true">+ 新建文件夹</a-link>
            <a-link
              v-if="activeFolderId && activeFolderId !== 'root'"
              class="folder-act"
              status="danger"
              @click="removeFolder"
            >
              删除当前文件夹
            </a-link>
          </template>
        </div>

        <div class="doc-pane">
          <div class="row between mb8">
            <span class="small muted">
              已有文档 {{ docList.length }} 篇<span v-if="selectedIds.length">
                ，已选 {{ selectedIds.length }} 篇</span
              >
            </span>
            <div class="row gap8">
              <a-select
                v-model="activeTagId"
                size="small"
                placeholder="标签筛选"
                allow-clear
                style="width: 130px"
                @change="loadDocs()"
              >
                <a-option v-for="t in tags" :key="t.id" :value="t.id">
                  {{ t.name }}（{{ t.docCount }}）
                </a-option>
              </a-select>
              <a-button
                size="mini"
                :loading="reparsing"
                :disabled="!docList.length"
                @click="batchReparse(selectedIds)"
              >
                {{ selectedIds.length ? `重新解析选中（${selectedIds.length}）` : '重新解析全部' }}
              </a-button>
              <a-button
                size="mini"
                :loading="downloading"
                :disabled="!docList.length"
                @click="batchDownload(selectedIds)"
              >
                {{ selectedIds.length ? `下载选中 ZIP（${selectedIds.length}）` : '下载全部 ZIP' }}
              </a-button>
              <a-link v-if="serverMode" @click="loadDocs()">刷新状态</a-link>
            </div>
          </div>
          <div v-if="selectedIds.length" class="row gap8 mb8">
            <a-button size="mini" @click="openBatchTag">批量打标签</a-button>
            <a-button size="mini" @click="openBatchMove">批量移动</a-button>
            <a-link class="small" @click="selectedIds = []">清空选择</a-link>
          </div>
          <div v-if="!docList.length" class="empty-box">
            <icon-file :size="24" />
            <div class="mt8">
              {{ serverMode ? '暂无文档，先上传一篇试试' : '演示环境未接入文档管理，请连接后端服务' }}
            </div>
          </div>
          <div v-for="d in docList" :key="d.id" class="cite-item">
            <div class="row between">
              <b class="row gap8">
                <a-checkbox
                  :model-value="selectedIds.includes(d.id)"
                  @change="checked => toggleSelect(d.id, Boolean(checked))"
                />
                {{ d.fileName }}
              </b>
              <span v-if="d.stalled" class="chip danger">疑似卡住</span>
              <span v-else class="chip" :class="docStatusClass(d.status)">{{ d.status }}</span>
            </div>
            <span class="small muted">
              {{ d.fileType }} · {{ formatBytes(d.sizeBytes) }} · {{ d.chunks }} 段 ·
              {{ sourceTypeLabel(d.sourceType) }} · v{{ d.versionNo ?? 1 }} · {{ formatShortTime(d.uploadedAt) }}
            </span>
            <div v-if="d.stalled" class="small warn-text mt4">
              已 {{ d.stalledMinutes ?? 0 }} 分钟无进展 · 停在「{{ stageLabel(d.currentStage) }}」阶段
            </div>
            <div v-if="d.tags?.length" class="tag-row mt8">
              <span v-for="t in d.tags" :key="t.id" class="chip">{{ t.name }}</span>
            </div>
            <div v-if="metaEntries(d).length" class="small muted mt8 meta-row">
              <span v-for="[key, value] in metaEntries(d)" :key="key" class="meta-chip">
                {{ key }}：{{ value }}
              </span>
            </div>
            <div
              v-if="d.status === '处理中' || ((d.progress ?? 0) > 0 && d.status !== '已完成')"
              class="bar thin mt8"
              :class="{ warn: d.stalled }"
            >
              <i :style="{ width: `${Math.min(100, d.progress ?? 0)}%` }"></i>
            </div>
            <div v-if="d.errorMessage" class="small error-text">失败原因：{{ d.errorMessage }}</div>
            <div class="doc-acts">
              <a-link @click="openTimeline(d)">解析详情</a-link>
              <a-link v-if="d.status === '失败'" @click="retryDoc(d)">重试解析</a-link>
              <a-link
                v-if="d.status === '待处理' || d.status === '处理中'"
                status="danger"
                @click="stopDoc(d)"
              >
                停止解析
              </a-link>
              <a-link v-if="d.status === '已完成'" @click="openChunks(d)">分块编辑</a-link>
              <a-link @click="openDocTag(d)">标签</a-link>
              <a-link @click="openMetadata(d)">元数据</a-link>
              <a-link v-if="d.sourceUri" @click="openUri(d.sourceUri)">查看来源</a-link>
              <a-link @click="batchDownload([d.id])">下载原始文件</a-link>
              <a-link v-if="d.status === '已完成'" @click="exportDocs([d.id])">回写工作空间</a-link>
              <a-link status="danger" @click="removeDoc(d)">删除</a-link>
            </div>
          </div>
          <div v-if="exportableCount > 0" class="row between mt8">
            <span class="small muted">已完成的文档可一键回写到工作空间，供任务直接引用</span>
            <a-button size="small" :loading="exporting" @click="exportDocs([])">
              全部回写（{{ exportableCount }}）
            </a-button>
          </div>
        </div>
      </div>

      <!-- 标签设置：覆盖式保存，留空表示清空 -->
      <a-modal
        v-model:visible="tagModalVisible"
        title="设置文档标签"
        :on-before-ok="saveTags"
        ok-text="保存"
        cancel-text="取消"
      >
        <div v-if="!tags.length" class="small muted">暂无标签，可在下方直接新建</div>
        <a-checkbox-group v-model="tagDraft">
          <a-checkbox v-for="t in tags" :key="t.id" :value="t.id">{{ t.name }}</a-checkbox>
        </a-checkbox-group>
        <a-divider />
        <div class="row gap8">
          <a-input v-model="newTagName" size="small" placeholder="新标签名称" style="width: 160px" />
          <a-button size="small" :loading="tagCreating" @click="createTag">新建标签</a-button>
        </div>
      </a-modal>

      <!-- 批量移动：不选表示移到根目录 -->
      <a-modal
        v-model:visible="moveModalVisible"
        title="移动到文件夹"
        :on-before-ok="saveMove"
        ok-text="移动"
        cancel-text="取消"
      >
        <a-select
          v-model="moveFolderId"
          placeholder="根目录（不选表示根目录）"
          allow-clear
          style="width: 100%"
        >
          <a-option v-for="f in folders" :key="f.id" :value="f.id">{{ f.path }}</a-option>
        </a-select>
      </a-modal>

      <!-- 自定义元数据：整体覆盖，最多 20 项 -->
      <a-modal
        v-model:visible="metaModalVisible"
        title="自定义元数据"
        :on-before-ok="saveMetadata"
        ok-text="保存"
        cancel-text="取消"
      >
        <div class="small muted mb8">最多 20 项，例如 部门 / 密级 / 版本号 / 生效日期</div>
        <div v-for="(item, idx) in metaDraft" :key="idx" class="row gap8 mb8">
          <a-input v-model="item.key" placeholder="字段名" size="small" style="width: 150px" />
          <a-input v-model="item.value" placeholder="值" size="small" style="flex: 1" />
          <a-link class="small" status="danger" @click="metaDraft.splice(idx, 1)">删除</a-link>
        </div>
        <a-link class="small" @click="metaDraft.push({ key: '', value: '' })">+ 添加字段</a-link>
      </a-modal>

      <!-- 分块编辑：切片编辑、历史版本与回滚 -->
      <KnowledgeChunkDrawer
        :visible="chunkVisible"
        :kb="kb"
        :doc="chunkDoc"
        :server-mode="serverMode"
        @close="chunkVisible = false"
      />

      <!-- 解析详情（T-KB-15）：阶段时间线、失败原因、疑似卡住与停止 / 重试 -->
      <ParseTimelineModal
        :visible="timelineVisible"
        :kb-id="kb?.id || ''"
        :doc-id="timelineDoc?.id || ''"
        :file-name="timelineDoc?.fileName"
        @close="timelineVisible = false"
        @changed="loadDocs()"
      />
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 文档管理抽屉
 * - 四路入库：本地上传（multipart）、网页抓取、工作空间引用、第三方数据源；
 * - 切分预览不落库，用于上传前验证策略效果；
 * - 入库为异步任务，提交后刷新一次并延时补刷，保证能看到最终切片数与状态。
 */
import { computed, reactive, ref, watch } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import type { FileItem } from '@arco-design/web-vue'
import { IconFile, IconUpload } from '@arco-design/web-vue/es/icon'
import { runtime } from '@/api/runtime'
import type {
  ChunkPreviewResult,
  ChunkStrategy,
  KnowledgeBase,
  KnowledgeDocView,
  KnowledgeFolderView,
  KnowledgeSource,
  KnowledgeSourceItem,
  KnowledgeTagView
} from '@/types'
import {
  STRATEGIES,
  docStatusClass,
  formatBytes,
  formatShortTime,
  sourceTypeLabel,
  stageLabel,
  strategyLabel
} from './shared'
import KnowledgeChunkDrawer from './KnowledgeChunkDrawer.vue'
import ParseTimelineModal from './ParseTimelineModal.vue'
import { useUploadTasks } from './uploadTasks'

const props = defineProps<{
  visible: boolean
  kb: KnowledgeBase | null
  serverMode: boolean
  /** 后端解析器注册表返回的可见扩展名，用于上传提示 */
  fileTypes: string[]
}>()

const emit = defineEmits<{
  close: []
  /** 文档增删后通知父级刷新知识库列表（文档数 / 切片数会变） */
  changed: []
}>()

const docList = ref<KnowledgeDocView[]>([])
/** 入库方式页签：upload / url / workspace / datasource / preview */
const ingestTab = ref('upload')
const pendingFiles = ref<FileItem[]>([])
const uploading = ref(false)
/** 其他入库方式请求中标记 */
const ingesting = ref(false)
/** 本次入库使用的切分策略，默认跟随知识库配置 */
const ingestStrategy = ref<ChunkStrategy>('fixed')
const urlForm = reactive({ url: '', title: '' })
const workspaceForm = reactive({ path: '' })
const sources = ref<KnowledgeSource[]>([])
const sourceItems = ref<KnowledgeSourceItem[]>([])
const dsForm = reactive({ code: '', params: {} as Record<string, string>, itemId: '' })
const dsLoading = ref(false)
const previewForm = reactive({ content: '', strategy: 'fixed' as ChunkStrategy })
const previewResult = ref<ChunkPreviewResult | null>(null)
const previewLoading = ref(false)

/** 当前选中的数据源定义：用于渲染动态参数表单 */
const currentSource = computed(() => sources.value.find(s => s.code === dsForm.code) ?? null)

/* ---- T-KB-06 文件夹 / 标签 / 自定义元数据 ---- */

const folders = ref<KnowledgeFolderView[]>([])
const tags = ref<KnowledgeTagView[]>([])
/** 当前文件夹过滤：空表示全部，root 表示根目录 */
const activeFolderId = ref('')
const activeTagId = ref('')
/** 选中的文档：批量移动与批量打标签 */
const selectedIds = ref<string[]>([])
const folderAdding = ref(false)
const folderName = ref('')
/** 标签弹窗 */
const tagModalVisible = ref(false)
const tagDraft = ref<string[]>([])
const newTagName = ref('')
const tagCreating = ref(false)
/** 移动弹窗 */
const moveModalVisible = ref(false)
const moveFolderId = ref('')
/** 元数据弹窗 */
const metaModalVisible = ref(false)
const metaDraft = ref<{ key: string; value: string }[]>([])
const metaDocId = ref('')
/** 分块编辑抽屉（T-KB-07） */
const chunkVisible = ref(false)
const chunkDoc = ref<KnowledgeDocView | null>(null)
/** 解析详情弹窗（T-KB-15） */
const timelineVisible = ref(false)
const timelineDoc = ref<KnowledgeDocView | null>(null)
/** 批量重新解析 / 批量下载（第四批追加） */
const reparsing = ref(false)
const downloading = ref(false)
/** 上传任务队列（T-KB-16）：入队后由右下角面板统一展示进度 */
const { state: uploadState, enqueue } = useUploadTasks()

/** 上传任务完成 / 失败 / 取消后自动刷新文档列表（T-KB-16） */
watch(
  () => uploadState.revision,
  () => {
    if (props.visible) {
      loadDocs()
    }
  }
)

/** 每次打开重置表单与列表，并拉取最新文档与数据源清单 */
watch(
  () => props.visible,
  async shown => {
    if (!shown) return
    const kb = props.kb
    docList.value = []
    pendingFiles.value = []
    sourceItems.value = []
    previewResult.value = null
    ingestTab.value = 'upload'
    ingestStrategy.value = kb?.chunkStrategy ?? 'fixed'
    urlForm.url = ''
    urlForm.title = ''
    workspaceForm.path = ''
    dsForm.code = ''
    dsForm.params = {}
    dsForm.itemId = ''
    activeFolderId.value = ''
    activeTagId.value = ''
    selectedIds.value = []
    folderAdding.value = false
    folderName.value = ''
    if (props.serverMode) {
      try {
        docList.value = await runtime.listKnowledgeDocs(kb?.id ?? '')
        sources.value = await runtime.listKnowledgeSources()
        await loadGovernance()
      } catch (e) {
        Message.error((e as Error).message || '文档列表加载失败')
      }
    }
  }
)

function close() {
  emit('close')
}

/** 刷新文档状态：带文件夹与标签过滤，入库完成后可看到切片数与最终状态 */
async function loadDocs() {
  const kb = props.kb
  if (!kb) return
  try {
    docList.value = await runtime.listKnowledgeDocs(kb.id, {
      folderId: activeFolderId.value || undefined,
      tagId: activeTagId.value || undefined
    })
    emit('changed')
  } catch (e) {
    Message.error((e as Error).message || '文档列表刷新失败')
  }
}

/** 加载文件夹与标签：文档增删、移动或打标签后需要刷新计数 */
async function loadGovernance() {
  const kb = props.kb
  if (!kb) return
  try {
    folders.value = await runtime.listKnowledgeFolders(kb.id)
    tags.value = await runtime.listKnowledgeTags()
  } catch {
    folders.value = []
    tags.value = []
  }
}

/** 切换文件夹过滤 */
function selectFolder(folderId: string) {
  activeFolderId.value = folderId
  loadDocs()
}

/** 文件夹层级：按路径段数估算缩进，最多两级缩进避免撑破窄栏 */
function folderDepth(folder: KnowledgeFolderView): number {
  return Math.min(2, Math.max(0, folder.path.split('/').filter(Boolean).length - 1))
}

/** 新建文件夹：当前选中普通文件夹时作为父级，选中全部/根目录时建在根目录 */
async function createFolder() {
  const kb = props.kb
  if (!kb) return
  const name = folderName.value.trim()
  if (!name) {
    Message.warning('请填写文件夹名称')
    return
  }
  try {
    const parentId = activeFolderId.value && activeFolderId.value !== 'root'
      ? activeFolderId.value
      : undefined
    await runtime.createKnowledgeFolder(kb.id, { name, parentId })
    folderName.value = ''
    folderAdding.value = false
    Message.success(`文件夹「${name}」已创建`)
    await loadGovernance()
  } catch (e) {
    Message.error((e as Error).message || '文件夹创建失败')
  }
}

/** 删除当前文件夹：非空文件夹后端会拒绝，前端先提示 */
function removeFolder() {
  const kb = props.kb
  if (!kb || !activeFolderId.value || activeFolderId.value === 'root') return
  const folderId = activeFolderId.value
  const folder = folders.value.find(f => f.id === folderId)
  Modal.confirm({
    title: '删除文件夹',
    content: `确认删除文件夹「${folder?.name || ''}」？仅空文件夹可删除。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      await runtime.deleteKnowledgeFolder(kb.id, folderId)
      activeFolderId.value = ''
      Message.success('文件夹已删除')
      await loadGovernance()
      await loadDocs()
    }
  })
}

/** 勾选文档：批量操作的范围 */
function toggleSelect(docId: string, checked: boolean) {
  const next = new Set(selectedIds.value)
  if (checked) next.add(docId)
  else next.delete(docId)
  selectedIds.value = Array.from(next)
}

/** 文档元数据键值对：模板中按 [key, value] 渲染 */
function metaEntries(doc: KnowledgeDocView): [string, string][] {
  return Object.entries(doc.metadata ?? {})
}

/** 打开单文档标签弹窗：回填当前标签 */
function openDocTag(doc: KnowledgeDocView) {
  selectedIds.value = [doc.id]
  tagDraft.value = (doc.tags ?? []).map(t => t.id)
  tagModalVisible.value = true
}

/** 打开批量打标签：以已选文档为范围 */
function openBatchTag() {
  tagDraft.value = []
  tagModalVisible.value = true
}

/** 保存标签：覆盖式设置 */
async function saveTags() {
  const kb = props.kb
  if (!kb || !selectedIds.value.length) return true
  try {
    await runtime.tagKnowledgeDocs(kb.id, selectedIds.value, tagDraft.value)
    Message.success('标签已更新')
    tagModalVisible.value = false
    await loadGovernance()
    await loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '标签保存失败')
  }
  return true
}

/** 弹窗内新建标签：创建后自动勾选，省去二次选择 */
async function createTag() {
  const name = newTagName.value.trim()
  if (!name) {
    Message.warning('请填写标签名称')
    return
  }
  tagCreating.value = true
  try {
    const created = await runtime.createKnowledgeTag({ name })
    tags.value = await runtime.listKnowledgeTags()
    tagDraft.value = [...tagDraft.value, created.id]
    newTagName.value = ''
    Message.success(`标签「${name}」已创建`)
  } catch (e) {
    Message.error((e as Error).message || '标签创建失败')
  } finally {
    tagCreating.value = false
  }
}

/** 打开批量移动 */
function openBatchMove() {
  moveFolderId.value = ''
  moveModalVisible.value = true
}

/** 保存移动：不选文件夹表示移到根目录 */
async function saveMove() {
  const kb = props.kb
  if (!kb || !selectedIds.value.length) return true
  try {
    await runtime.moveKnowledgeDocs(kb.id, selectedIds.value, moveFolderId.value || undefined)
    Message.success('文档已移动')
    moveModalVisible.value = false
    selectedIds.value = []
    await loadGovernance()
    await loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '移动失败')
  }
  return true
}

/** 打开元数据编辑：回填现有键值对 */
function openMetadata(doc: KnowledgeDocView) {
  metaDocId.value = doc.id
  metaDraft.value = Object.entries(doc.metadata ?? {}).map(([key, value]) => ({ key, value }))
  if (!metaDraft.value.length) metaDraft.value = [{ key: '', value: '' }]
  metaModalVisible.value = true
}

/** 保存元数据：整体覆盖，空字段名忽略 */
async function saveMetadata() {
  const kb = props.kb
  if (!kb || !metaDocId.value) return true
  const metadata: Record<string, string> = {}
  for (const item of metaDraft.value) {
    const key = item.key.trim()
    if (key) metadata[key] = item.value.trim()
  }
  try {
    await runtime.updateKnowledgeDocMetadata(kb.id, metaDocId.value, metadata)
    Message.success('元数据已保存')
    metaModalVisible.value = false
    await loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '元数据保存失败')
  }
  return true
}

/** 打开分块编辑（T-KB-07） */
function openChunks(doc: KnowledgeDocView) {
  chunkDoc.value = doc
  chunkVisible.value = true
}

/** 入库成功统一后处理：刷新文档与知识库列表，并延时补刷一次以看到异步入库最终状态 */
function afterIngest(name: string) {
  Message.success(`「${name}」已提交，后台正在解析与向量化`)
  loadDocs()
  // 异步入库通常在数秒内完成，延时补刷一次让用户看到最终状态
  setTimeout(() => {
    loadDocs()
  }, 1800)
}

/** 选择文件（T-KB-16）：受控模式保留多选结果，交给上传队列并发上传 */
function onFilePick(fileList: FileItem[]) {
  pendingFiles.value = fileList.filter(item => item.file)
}

/** 本地上传（T-KB-16）：多文件入队，XHR 进度与解析状态在右下角上传任务面板展示 */
function submitFileUpload() {
  const kb = props.kb
  if (!kb) return
  if (!props.serverMode) {
    Message.warning('演示环境未接入文档管理，请连接后端服务后操作')
    return
  }
  const files = pendingFiles.value
    .map(item => item.file)
    .filter((file): file is File => Boolean(file))
  if (!files.length) {
    Message.warning('请先选择要上传的文件')
    return
  }
  enqueue(kb, files, ingestStrategy.value)
  pendingFiles.value = []
  Message.success(`已加入上传队列（${files.length} 个文件），进度见右下角上传任务`)
}

/** 打开解析详情弹窗（T-KB-15） */
function openTimeline(doc: KnowledgeDocView) {
  timelineDoc.value = doc
  timelineVisible.value = true
}

/** 停止解析（T-KB-15）：终止任务并置失败可重试，不破坏既有切片 */
async function stopDoc(doc: KnowledgeDocView) {
  const kb = props.kb
  if (!kb) return
  try {
    await runtime.stopKnowledgeParse(kb.id, doc.id)
    Message.success('已停止解析，可重新提交重试')
    loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '停止解析失败')
  }
}

/** 批量重新解析（第四批追加）：不选表示整库，按原始来源重解析 / 不可回溯时重建索引 */
async function batchReparse(docIds: string[]) {
  const kb = props.kb
  if (!kb) return
  reparsing.value = true
  try {
    const res = await runtime.batchReparseKnowledgeDocs(kb.id, docIds)
    const summary = `共 ${res.total} 篇：提交 ${res.queued} 篇，跳过 ${res.skipped} 篇，失败 ${res.failed} 篇`
    if (res.failed > 0) {
      const reasons = res.items
        .filter(item => item.status === 'failed')
        .slice(0, 3)
        .map(item => `${item.fileName}：${item.message || '提交失败'}`)
        .join('；')
      Message.warning(`批量重新解析完成（${summary}）${reasons ? ` · ${reasons}` : ''}`)
    } else {
      Message.success(`批量重新解析已提交（${summary}）`)
    }
    loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '批量重新解析失败')
  } finally {
    reparsing.value = false
  }
}

/** 批量下载原始文件（第四批追加）：不选表示整库，浏览器直接下载 ZIP */
async function batchDownload(docIds: string[]) {
  const kb = props.kb
  if (!kb) return
  downloading.value = true
  try {
    const fileName = await runtime.downloadKnowledgeDocsZip(kb.id, docIds)
    Message.success(`已开始下载：${fileName}`)
  } catch (e) {
    Message.error((e as Error).message || '批量下载失败')
  } finally {
    downloading.value = false
  }
}

/** 网页抓取入库：后端同步抓取、解析并切分 */
async function submitUrl() {
  const kb = props.kb
  if (!kb) return
  if (!urlForm.url.trim()) {
    Message.warning('请填写网页地址')
    return
  }
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeUrl(kb.id, {
      url: urlForm.url.trim(),
      title: urlForm.title.trim() || undefined,
      chunkStrategy: ingestStrategy.value
    })
    urlForm.url = ''
    urlForm.title = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '网页抓取失败')
  } finally {
    ingesting.value = false
  }
}

/** 工作空间接入：直接引用工作空间已有文件，避免重复上传 */
async function submitWorkspace() {
  const kb = props.kb
  if (!kb) return
  if (!workspaceForm.path.trim()) {
    Message.warning('请填写工作空间文件路径')
    return
  }
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeWorkspace(kb.id, {
      path: workspaceForm.path.trim(),
      chunkStrategy: ingestStrategy.value
    })
    workspaceForm.path = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '工作空间接入失败')
  } finally {
    ingesting.value = false
  }
}

/** 切换数据源：清空条目与参数，并按默认值初始化必填参数 */
function onSourceChange(code: unknown) {
  sourceItems.value = []
  dsForm.itemId = ''
  dsForm.params = {}
  const src = sources.value.find(s => s.code === code)
  if (src) {
    src.params.forEach(p => {
      dsForm.params[p.key] = p.defaultValue ?? ''
    })
  }
}

/** 加载数据源条目：参数齐全后由适配器返回可选条目 */
async function loadSourceItems() {
  if (!dsForm.code) {
    Message.warning('请先选择数据源')
    return
  }
  const missing = (currentSource.value?.params ?? []).filter(p => p.required && !dsForm.params[p.key]?.trim())
  if (missing.length) {
    Message.warning(`请填写参数：${missing.map(p => p.label).join('、')}`)
    return
  }
  dsLoading.value = true
  try {
    sourceItems.value = await runtime.listKnowledgeSourceItems(dsForm.code, dsForm.params)
    if (!sourceItems.value.length) {
      Message.warning('该数据源下没有可接入的条目')
    }
  } catch (e) {
    Message.error((e as Error).message || '条目加载失败')
  } finally {
    dsLoading.value = false
  }
}

/** 接入数据源选中条目 */
async function submitDatasource() {
  const kb = props.kb
  if (!kb || !dsForm.itemId) return
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeDatasource(kb.id, {
      sourceCode: dsForm.code,
      // itemId 存放条目 uri，后端按 uri 精确定位要接入的对象
      itemUri: dsForm.itemId,
      params: dsForm.params,
      chunkStrategy: ingestStrategy.value
    })
    dsForm.itemId = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '数据源接入失败')
  } finally {
    ingesting.value = false
  }
}

/** 切分预览：不落库，仅返回切片结果，便于上传前验证策略 */
async function runPreview() {
  if (!previewForm.content.trim()) {
    Message.warning('请粘贴需要预览的正文')
    return
  }
  previewLoading.value = true
  try {
    previewResult.value = await runtime.previewKnowledgeChunks({
      content: previewForm.content,
      strategy: previewForm.strategy,
      limit: 20
    })
  } catch (e) {
    Message.error((e as Error).message || '切分预览失败')
  } finally {
    previewLoading.value = false
  }
}

/** 重试解析：仅失败文档可重试，后端按来源重新抓取原始内容 */
async function retryDoc(doc: KnowledgeDocView) {
  const kb = props.kb
  if (!kb) return
  try {
    await runtime.retryKnowledgeDoc(kb.id, doc.id)
    Message.success('已重新提交解析')
    loadDocs()
  } catch (e) {
    Message.error((e as Error).message || '重试失败')
  }
}

/** 删除文档：先删向量再删切片，需二次确认 */
function removeDoc(doc: KnowledgeDocView) {
  const kb = props.kb
  if (!kb) return
  const kbId = kb.id
  Modal.confirm({
    title: '删除文档',
    content: `确认删除「${doc.fileName}」？其切片与向量将一并清理。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      await runtime.deleteKnowledgeDoc(kbId, doc.id)
      Message.success('文档已删除')
      loadDocs()
    }
  })
}

/** 打开来源链接：网页与数据源文档可回溯原始地址 */
function openUri(uri?: string) {
  if (!uri) return
  window.open(uri, '_blank', 'noopener')
}

/** 可回写的文档数：仅已完成的文档有完整切片，未完成的回写会得到空文件 */
const exportableCount = computed(() => docList.value.filter(d => d.status === '已完成').length)

/** 知识库 → 工作空间回写：传空数组表示该库全部已完成文档 */
const exporting = ref(false)
async function exportDocs(docIds: string[]) {
  const kb = props.kb
  if (!kb) return
  exporting.value = true
  try {
    const res = await runtime.exportKnowledgeToWorkspace(kb.id, {
      docIds: docIds.length ? docIds : undefined,
      dirPath: '/知识库回写',
      overwrite: true
    })
    const parts = [`成功 ${res.exported} 篇`]
    if (res.skipped) parts.push(`跳过 ${res.skipped} 篇`)
    if (res.failed) parts.push(`失败 ${res.failed} 篇`)
    Message.success(`已回写到工作空间 ${res.dirPath}：${parts.join('，')}`)
  } catch (e) {
    Message.error((e as Error).message || '回写失败')
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.test-wrap {
  padding-bottom: 8px;
}
.cite-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.cite-item b {
  font-size: 12.5px;
}
.cite-item p {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0;
}
.preview-text {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0 0;
  white-space: pre-wrap;
}
.doc-acts {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 6px;
  font-size: 12px;
}
.ds-param {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.ds-param > span {
  width: 120px;
  flex: none;
}
.req {
  color: #f53f3f;
  margin-left: 2px;
}
.error-text {
  color: #f53f3f;
  font-size: 11.5px;
}
.warn-text {
  color: #ff7d00;
  font-size: 11.5px;
}
.bar.thin {
  height: 4px;
}
.bar.thin.warn i {
  background: #ff7d00;
}
/* 上传拖拽区（原型视图②）：自定义图标与容量提示 */
.upload-zone {
  padding: 22px 12px;
  text-align: center;
  color: var(--ink-2, #4e5969);
  border: 1px dashed var(--line-2, #e5e6eb);
  border-radius: 8px;
  background: var(--fill-1, #f7f8fa);
  transition: border-color 0.15s ease;
}
.upload-zone:hover {
  border-color: var(--primary-6, #165dff);
}
/* 文档区左右分栏：左侧文件夹树，右侧文档列表 */
.doc-layout {
  display: flex;
  gap: 12px;
}
.folder-pane {
  width: 150px;
  flex: none;
  border-right: 1px dashed var(--line-2);
  padding-right: 10px;
}
.folder-item {
  font-size: 12.5px;
  padding: 6px 8px;
  border-radius: 6px;
  cursor: pointer;
  color: var(--ink-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.folder-item:hover {
  background: var(--fill-1);
}
.folder-item.active {
  background: var(--fill-2, var(--fill-1));
  color: var(--primary-6, #165dff);
  font-weight: 600;
}
.folder-act {
  display: block;
  font-size: 12px;
  margin-top: 8px;
}
.doc-pane {
  flex: 1;
  min-width: 0;
}
.tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.meta-chip {
  background: var(--fill-1);
  border-radius: 4px;
  padding: 1px 6px;
  font-size: 11.5px;
}
</style>
