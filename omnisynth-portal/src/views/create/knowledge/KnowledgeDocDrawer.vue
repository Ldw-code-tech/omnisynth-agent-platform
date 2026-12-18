<template>
  <!-- 文档管理：本地上传 / 网页 / 工作空间 / 数据源四路入库与失败重试 -->
  <a-drawer :visible="visible" :width="680" :footer="false" @cancel="close">
    <template #title>
      <span>文档管理<span class="muted small"> · {{ kb?.name || '' }}</span></span>
    </template>
    <div v-if="kb" class="test-wrap">
      <div class="notice info">
        <icon-file />
        支持 {{ fileTypes.join(' / ') || 'PDF / Office / HTML / 图片 / 文本' }}，入库后自动切分与向量化。
      </div>

      <a-tabs v-model:active-key="ingestTab" class="mt8" size="small">
        <!-- 本地上传 -->
        <a-tab-pane key="upload" title="本地上传">
          <a-upload draggable :auto-upload="false" :limit="1" :file-list="pendingFiles" @change="onFilePick" />
          <div class="row between mt8">
            <span class="small muted">切分策略</span>
            <a-select v-model="ingestStrategy" size="small" style="width: 150px">
              <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
            </a-select>
            <a-button type="primary" size="small" :loading="uploading" @click="submitFileUpload">
              上传并切分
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
      <div class="row between mb8">
        <span class="small muted">已有文档 {{ docList.length }} 篇</span>
        <a-link v-if="serverMode" @click="loadDocs()">刷新状态</a-link>
      </div>
      <div v-if="!docList.length" class="empty-box">
        <icon-file :size="24" />
        <div class="mt8">
          {{ serverMode ? '暂无文档，先上传一篇试试' : '演示环境未接入文档管理，请连接后端服务' }}
        </div>
      </div>
      <div v-for="d in docList" :key="d.id" class="cite-item">
        <div class="row between">
          <b>{{ d.fileName }}</b>
          <span class="chip" :class="docStatusClass(d.status)">{{ d.status }}</span>
        </div>
        <span class="small muted">
          {{ d.fileType }} · {{ d.sizeBytes }} B · {{ d.chunks }} 段 · {{ sourceTypeLabel(d.sourceType) }} · v{{
            d.versionNo ?? 1
          }}
          · {{ d.uploadedAt }}
        </span>
        <div v-if="d.status === '处理中' || ((d.progress ?? 0) > 0 && d.status !== '已完成')" class="bar thin mt8">
          <i :style="{ width: `${Math.min(100, d.progress ?? 0)}%` }"></i>
        </div>
        <div v-if="d.errorMessage" class="small error-text">失败原因：{{ d.errorMessage }}</div>
        <div class="doc-acts">
          <a-link v-if="d.status === '失败'" @click="retryDoc(d)">重试解析</a-link>
          <a-link v-if="d.sourceUri" @click="openUri(d.sourceUri)">查看来源</a-link>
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
  </a-drawer>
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
import { IconFile } from '@arco-design/web-vue/es/icon'
import { runtime } from '@/api/runtime'
import type {
  ChunkPreviewResult,
  ChunkStrategy,
  KnowledgeBase,
  KnowledgeDocView,
  KnowledgeSource,
  KnowledgeSourceItem
} from '@/types'
import { STRATEGIES, docStatusClass, sourceTypeLabel, strategyLabel } from './shared'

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
    if (props.serverMode) {
      try {
        docList.value = await runtime.listKnowledgeDocs(kb?.id ?? '')
        sources.value = await runtime.listKnowledgeSources()
      } catch (e) {
        Message.error((e as Error).message || '文档列表加载失败')
      }
    }
  }
)

function close() {
  emit('close')
}

/** 刷新文档状态：异步入库完成后可看到切片数与最终状态 */
async function loadDocs() {
  const kb = props.kb
  if (!kb) return
  try {
    docList.value = await runtime.listKnowledgeDocs(kb.id)
    emit('changed')
  } catch (e) {
    Message.error((e as Error).message || '文档列表刷新失败')
  }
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

/** 选择文件：a-upload 受控模式，仅保留最新一个 */
function onFilePick(_fileList: FileItem[], fileItem: FileItem) {
  pendingFiles.value = fileItem ? [fileItem] : []
}

/** 本地上传：multipart 提交，服务端按扩展名路由解析器 */
async function submitFileUpload() {
  const kb = props.kb
  if (!kb) return
  if (!props.serverMode) {
    Message.warning('演示环境未接入文档管理，请连接后端服务后操作')
    return
  }
  const file = pendingFiles.value[0]?.file
  if (!file) {
    Message.warning('请先选择要上传的文件')
    return
  }
  uploading.value = true
  try {
    await runtime.uploadKnowledgeFile(kb.id, file, { chunkStrategy: ingestStrategy.value })
    pendingFiles.value = []
    afterIngest(file.name)
  } catch (e) {
    Message.error((e as Error).message || '上传失败')
  } finally {
    uploading.value = false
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
.bar.thin {
  height: 4px;
}
</style>
