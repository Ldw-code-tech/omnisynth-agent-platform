<template>
  <!-- 图片详情弹窗（T-KB-17 / 原型视图③）：默认只读，点「✎ 编辑」后校对描述与 OCR 并同步到检索切片 -->
  <a-modal
    :visible="visible"
    :width="720"
    :footer="false"
    :body-style="{ maxHeight: '74vh', overflowY: 'auto' }"
    @cancel="emit('close')"
  >
    <template #title>
      <span>图片详情<span class="muted small"> · {{ item?.docName || '' }}</span></span>
    </template>
    <div v-if="item" class="img-detail">
      <div class="preview">
        <img :src="imageUrl" :alt="item.imageDesc || item.docName" />
      </div>
      <div class="small muted mt8">
        来源：{{ item.docName }}
        <template v-if="item.page"> · 第 {{ item.page }} 页</template>
        · 切片 #{{ item.seq }} · v{{ item.versionNo ?? 1 }}
      </div>

      <div class="field mt12">
        <div class="row between">
          <div class="field-label">图片描述 <span class="small muted">（参与检索召回）</span></div>
          <a-link v-if="editable && !editing" class="small" @click="startEdit">✎ 编辑</a-link>
          <span v-else-if="editable && editing" class="small muted">编辑中</span>
        </div>
        <a-textarea
          v-if="editable && editing"
          v-model="desc"
          placeholder="描述这张图片的内容，文字提问会按描述与 OCR 召回图片"
          :auto-size="{ minRows: 2, maxRows: 5 }"
          allow-clear
        />
        <div v-else class="readonly-box">{{ item.imageDesc || '暂无描述' }}</div>
      </div>
      <div class="field mt12">
        <div class="field-label">图中文字（OCR）</div>
        <a-textarea
          v-if="editable && editing"
          v-model="ocr"
          placeholder="图片中识别到的文字，可人工校对"
          :auto-size="{ minRows: 2, maxRows: 5 }"
          allow-clear
        />
        <div v-else class="readonly-box">{{ item.ocrText || '暂无 OCR 文字' }}</div>
      </div>

      <div class="small muted mt12">
        修改保存后将同步更新对应检索切片与向量（保留历史版本，可回滚）。
      </div>
      <div class="row between mt12">
        <span class="small muted">
          {{
            editable
              ? '未配置视觉模型时，人工校对后的描述会优先保留。'
              : '当前账号无编辑权限，仅可查看'
          }}
        </span>
        <div class="row gap8">
          <template v-if="editable && editing">
            <a-button size="small" @click="cancelEdit">取消</a-button>
            <a-button size="small" type="primary" :loading="saving" @click="save">保存修改</a-button>
          </template>
          <a-button v-else size="small" @click="emit('close')">关闭</a-button>
        </div>
      </div>
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 图片详情弹窗（T-KB-17 原型还原）
 * - 默认只读展示图片描述与 OCR，有权限账号点击「✎ 编辑」后才可修改；
 * - 保存携带 expectedVersion 乐观锁，冲突（409）时提示并通知父级刷新版本号；
 * - 保存成功提示「已保存并同步到检索切片」，父级刷新画廊与版本号。
 */
import { computed, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeImageItem } from '@/types'

const props = defineProps<{
  visible: boolean
  kbId: string
  item: KnowledgeImageItem | null
  editable: boolean
}>()

const emit = defineEmits<{ close: []; saved: [] }>()

const desc = ref('')
const ocr = ref('')
const editing = ref(false)
const saving = ref(false)

const imageUrl = computed(() =>
  props.kbId && props.item ? runtime.knowledgeImageUrl(props.kbId, props.item.chunkId) : '')

watch(
  () => [props.visible, props.item?.chunkId] as const,
  ([shown]) => {
    editing.value = false
    if (!shown || !props.item) return
    desc.value = props.item.imageDesc || ''
    ocr.value = props.item.ocrText || ''
  },
  { immediate: true }
)

function startEdit() {
  if (!props.item) return
  desc.value = props.item.imageDesc || ''
  ocr.value = props.item.ocrText || ''
  editing.value = true
}

function cancelEdit() {
  if (props.item) {
    desc.value = props.item.imageDesc || ''
    ocr.value = props.item.ocrText || ''
  }
  editing.value = false
}

async function save() {
  if (!props.item) return
  if (!desc.value.trim() && !ocr.value.trim()) {
    Message.warning('图片描述与 OCR 文字不能同时为空')
    return
  }
  saving.value = true
  try {
    await runtime.updateKnowledgeImageText(props.item.chunkId, {
      imageDesc: desc.value.trim(),
      ocrText: ocr.value.trim(),
      expectedVersion: props.item.versionNo ?? 1
    })
    Message.success('已保存并同步到检索切片（生成新版本，可回滚）')
    editing.value = false
    emit('saved')
    emit('close')
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    // 版本冲突等场景：通知父级刷新列表，拿到最新版本号后再改
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.preview {
  border: 1px solid var(--line-2);
  border-radius: 8px;
  background: var(--fill-1);
  display: flex;
  align-items: center;
  justify-content: center;
  max-height: 340px;
  overflow: hidden;
}
.preview img {
  max-width: 100%;
  max-height: 340px;
  object-fit: contain;
  display: block;
}
.field-label {
  font-size: 12.5px;
  font-weight: 600;
  margin-bottom: 4px;
}
.readonly-box {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 6px;
  padding: 8px 10px;
  font-size: 12.5px;
  white-space: pre-wrap;
  word-break: break-all;
  min-height: 40px;
}
</style>
