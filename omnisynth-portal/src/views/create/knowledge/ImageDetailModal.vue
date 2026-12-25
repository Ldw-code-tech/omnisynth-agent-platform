<template>
  <!-- 图片详情弹窗（T-KB-17）：查看原图、校对图片描述与 OCR 文本并同步到检索切片 -->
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
        {{ item.docName }}
        <template v-if="item.page"> · 第 {{ item.page }} 页</template>
        · 切片 #{{ item.seq }} · v{{ item.versionNo ?? 1 }}
      </div>

      <template v-if="editable">
        <div class="field mt12">
          <div class="field-label">图片描述 <span class="small muted">（参与检索召回）</span></div>
          <a-textarea
            v-model="desc"
            placeholder="描述这张图片的内容，文字提问会按描述与 OCR 召回图片"
            :auto-size="{ minRows: 2, maxRows: 5 }"
            allow-clear
          />
        </div>
        <div class="field mt12">
          <div class="field-label">OCR 文字</div>
          <a-textarea
            v-model="ocr"
            placeholder="图片中识别到的文字，可人工校对"
            :auto-size="{ minRows: 2, maxRows: 5 }"
            allow-clear
          />
        </div>
        <div class="row between mt12">
          <span class="small muted">保存后会重算向量并写入切片版本历史</span>
          <div class="row gap8">
            <a-button size="small" @click="emit('close')">取消</a-button>
            <a-button size="small" type="primary" :loading="saving" @click="save">保存校对</a-button>
          </div>
        </div>
      </template>

      <template v-else>
        <div class="field mt12">
          <div class="field-label">图片描述</div>
          <div class="readonly-box">{{ item.imageDesc || '暂无描述' }}</div>
        </div>
        <div class="field mt12">
          <div class="field-label">OCR 文字</div>
          <div class="readonly-box">{{ item.ocrText || '暂无 OCR 文字' }}</div>
        </div>
        <div class="row between mt12">
          <span class="small muted">当前账号无编辑权限，仅可查看</span>
          <a-button size="small" @click="emit('close')">关闭</a-button>
        </div>
      </template>
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 图片详情弹窗（T-KB-17）
 * - 有管理权限的账号可校对图片描述与 OCR 文本；
 * - 保存携带 expectedVersion 乐观锁，冲突（409）时提示刷新并通知父级重新加载；
 * - 保存成功提示「已同步到检索切片」，父级刷新画廊与版本号。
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
const saving = ref(false)

const imageUrl = computed(() =>
  props.kbId && props.item ? runtime.knowledgeImageUrl(props.kbId, props.item.chunkId) : '')

watch(
  () => [props.visible, props.item?.chunkId] as const,
  ([shown]) => {
    if (!shown || !props.item) return
    desc.value = props.item.imageDesc || ''
    ocr.value = props.item.ocrText || ''
  },
  { immediate: true }
)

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
    Message.success('已保存并同步到检索切片')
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
