<template>
  <!-- 新建 / 编辑知识库：补齐切分策略、向量后端、数据分级与访问白名单 -->
  <a-modal
    :visible="visible"
    :title="modelValue ? '编辑知识库' : '新建知识库'"
    :width="620"
    :ok-text="modelValue ? '保存' : '创建'"
    :ok-loading="submitting"
    @ok="submit"
    @cancel="emit('close')"
  >
    <a-form :model="form" layout="vertical">
      <a-form-item label="知识库名称" required>
        <a-input v-model="form.name" placeholder="例如：2026 年度制度与流程库" allow-clear />
      </a-form-item>
      <a-form-item label="描述">
        <a-input v-model="form.description" placeholder="一句话说明该库收录范围" allow-clear />
      </a-form-item>
      <a-form-item label="归属部门">
        <a-input v-model="form.department" placeholder="例如：综合管理部" allow-clear />
      </a-form-item>

      <!-- 高级选项：检索、切分、向量后端、权限与密级等低频配置默认收起 -->
      <div class="advanced-toggle" role="button" tabindex="0" @click="advancedOpen = !advancedOpen" @keydown.enter="advancedOpen = !advancedOpen">
        <span class="arrow">{{ advancedOpen ? '▾' : '▸' }}</span>
        <span>高级选项</span>
        <span class="small muted">检索方式 / 切分策略 / 向量后端 / 权限与密级</span>
      </div>
      <div v-show="advancedOpen" class="advanced-body">
        <div class="form-grid">
          <a-form-item label="检索方式">
            <a-select v-model="form.retrieval">
              <a-option v-for="r in RETRIEVALS" :key="r" :value="r">{{ r }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="切分策略">
            <a-select v-model="form.chunkStrategy" @change="onStrategyChange">
              <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="向量后端">
            <a-select v-model="form.vectorBackend">
              <a-option value="memory">内置内存（默认，免部署）</a-option>
              <a-option value="pgvector">pgvector（万级切片以内推荐，免装 Milvus）</a-option>
              <a-option value="milvus">Milvus（需配置服务地址）</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="切片长度（字符）">
            <a-input-number v-model="form.chunkSize" :min="120" :max="4000" :step="100" />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="切片重叠（字符）">
            <a-input-number v-model="form.chunkOverlap" :min="0" :max="1000" :step="20" />
          </a-form-item>
          <a-form-item label="可见性">
            <a-select v-model="form.visibility" @change="onVisibilityChange">
              <a-option v-for="v in VISIBILITIES" :key="v" :value="v">{{ v }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="数据密级">
            <a-select v-model="form.secretLevel">
              <a-option value="普通">普通</a-option>
              <a-option value="内部">内部</a-option>
              <a-option value="机密">机密</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="父子块检索">
            <div class="row gap8">
              <a-switch v-model="form.parentChild" size="small" />
              <span class="small muted">命中子块时返回父块完整上下文（存量文档需重建索引生效）</span>
            </div>
          </a-form-item>
        </div>
        <a-form-item label="授权部门（逗号分隔，留空表示不限）">
          <a-input v-model="form.allowedDepartments" placeholder="例如：法务部,审计部" allow-clear />
        </a-form-item>
        <a-form-item label="授权角色（逗号分隔，留空表示不限）">
          <a-input v-model="form.allowedRoles" placeholder="例如：admin,auditor" allow-clear />
        </a-form-item>
        <div class="notice info">
          <icon-info-circle />
          机密库仅对授权部门 / 角色、负责人、管理员与审计员开放，命中后强制记录检索审计。
        </div>
      </div>
    </a-form>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 知识库表单弹窗
 * - 新建与编辑共用一套字段：传入 knowledge 即为编辑，字段全部回填；
 * - 提交成功后由父级刷新列表，本组件只负责字段校验与请求提交。
 */
import { reactive, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconInfoCircle } from '@arco-design/web-vue/es/icon'
import { runtime } from '@/api/runtime'
import type { ChunkStrategy, KnowledgeBase } from '@/types'
import { RETRIEVALS, STRATEGIES, VISIBILITIES } from './shared'

const props = defineProps<{
  visible: boolean
  /** 正在编辑的知识库快照，为空表示新建 */
  modelValue: KnowledgeBase | null
  /** 是否连接后端：演示模式下仅走一期 Mock 接口 */
  serverMode: boolean
}>()

const emit = defineEmits<{
  close: []
  saved: []
  /** 演示模式保存：由父级调用 Mock 接口并刷新列表 */
  'mock-save': [name: string, visibility: KnowledgeBase['visibility']]
}>()

const submitting = ref(false)
/** 高级选项折叠状态：每次打开弹窗默认收起，只展示名称、描述、部门三项 */
const advancedOpen = ref(false)

const form = reactive({
  name: '',
  description: '',
  department: '',
  retrieval: '混合检索' as KnowledgeBase['retrieval'],
  chunkStrategy: 'fixed' as ChunkStrategy,
  chunkSize: 500,
  chunkOverlap: 60,
  vectorBackend: 'memory' as 'memory' | 'milvus' | 'pgvector',
  visibility: '内部' as KnowledgeBase['visibility'],
  secretLevel: '内部' as '普通' | '内部' | '机密',
  allowedDepartments: '',
  allowedRoles: '',
  /** 父子块检索（T-KB-14） */
  parentChild: false
})

/** 每次打开弹窗按传入快照回填，未传即清空为新建默认值 */
watch(
  () => props.visible,
  shown => {
    if (!shown) return
    advancedOpen.value = false
    const kb = props.modelValue
    form.name = kb?.name ?? ''
    form.description = kb?.description ?? ''
    form.department = kb?.department ?? ''
    form.retrieval = kb?.retrieval ?? '混合检索'
    form.chunkStrategy = kb?.chunkStrategy ?? 'fixed'
    form.chunkSize = kb?.chunkSize ?? 500
    form.chunkOverlap = kb?.chunkOverlap ?? 60
    form.vectorBackend = kb?.vectorBackend ?? 'memory'
    form.visibility = kb?.visibility ?? '内部'
    form.secretLevel = kb?.secretLevel ?? '内部'
    form.allowedDepartments = kb?.allowedDepartments ?? ''
    form.allowedRoles = kb?.allowedRoles ?? ''
    form.parentChild = kb?.parentChild ?? false
  }
)

/** 切换切分策略：表格切分不适用重叠参数，自动归零避免脏配置 */
function onStrategyChange(value: unknown) {
  if (value === 'table') {
    form.chunkOverlap = 0
  }
}

/** 切换可见性：机密库默认密级同步为机密，减少漏配 */
function onVisibilityChange(value: unknown) {
  if (value === '机密') {
    form.secretLevel = '机密'
  }
}

/** 提交新建/编辑：名称必填，成功后关闭弹窗并通知父级刷新 */
async function submit() {
  const name = form.name.trim()
  if (!name) {
    Message.warning('请填写知识库名称')
    return
  }
  if (!props.serverMode) {
    emit('mock-save', name, form.visibility)
    emit('close')
    return
  }
  submitting.value = true
  try {
    const payload = {
      name,
      description: form.description.trim(),
      department: form.department.trim(),
      retrieval: form.retrieval,
      chunkStrategy: form.chunkStrategy,
      chunkSize: form.chunkSize,
      chunkOverlap: form.chunkOverlap,
      vectorBackend: form.vectorBackend,
      visibility: form.visibility,
      secretLevel: form.secretLevel,
      allowedDepartments: form.allowedDepartments.trim(),
      allowedRoles: form.allowedRoles.trim(),
      parentChild: form.parentChild
    }
    // 编辑走 PUT 全量覆盖，新建走 POST 带默认值补齐
    const editingId = props.modelValue?.id
    if (editingId) await runtime.updateKnowledgeBase(editingId, payload)
    else await runtime.createKnowledgeBase(payload)
    Message.success(`知识库「${name}」已${editingId ? '更新' : '创建'}`)
    emit('saved')
    emit('close')
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 16px;
}
.advanced-toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 0;
  margin: 4px 0 12px;
  border-top: 1px dashed var(--line-2, #e5e6eb);
  cursor: pointer;
  user-select: none;
  font-weight: 500;
}
.advanced-toggle:hover {
  color: var(--primary, #165dff);
}
.advanced-toggle .arrow {
  width: 12px;
  font-size: 12px;
}
.advanced-body {
  padding-left: 4px;
}
</style>
