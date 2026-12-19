<template>
  <!--
    广场评分与评论面板（T-M12-02）
    页面职责：在智能体/工作流详情内展示评分汇总、打星评价与两级评论，开发者可官方回复与隐藏评论。
    用户场景：使用者查看口碑后打分留言；资产责任人针对反馈做官方答复。
    数据来源：runtime.getRating / listComments / rateSubject / addComment / replyComment / hideComment。
    权限与路由：随详情页展示，无需额外路由；回复/隐藏由后端按资产责任人校验。
  -->
  <div class="rc-panel">
    <div class="rc-head">
      <b>用户评价</b>
      <span class="small muted">{{ summary.count }} 人评分 · {{ page.total }} 条评论</span>
    </div>

    <!-- 评分汇总 + 打分区：同一行左右分栏，窄屏自动折行 -->
    <div class="rc-rate">
      <div class="rc-score">
        <div class="rc-avg mono">{{ summary.average.toFixed(1) }}</div>
        <a-rate :model-value="summary.average" readonly allow-half :count="5" />
        <div class="small muted mt4">{{ summary.count ? `共 ${summary.count} 人评价` : '暂无评分' }}</div>
      </div>
      <div class="rc-mine">
        <div class="small muted mb8">{{ summary.myScore ? '你的评分（可重新提交）' : '给这个资产打个分' }}</div>
        <div class="row gap8 wrap">
          <a-rate v-model="myScore" :count="5" />
          <a-input v-model="myTags" placeholder="标签，逗号分隔，如：专业,高效" style="max-width: 260px" allow-clear />
          <a-button type="primary" size="small" :loading="saving" @click="submitRating">提交评分</a-button>
        </div>
        <div v-if="summary.topTags.length" class="tags mt8">
          <span v-for="t in summary.topTags" :key="t" class="chip primary">{{ t }}</span>
        </div>
      </div>
    </div>

    <!-- 发表评论 -->
    <div class="rc-editor">
      <a-textarea v-model="draft" :rows="3" :max-length="2000" show-word-limit
                  :placeholder="replyTarget ? `回复 ${replyTarget.owner}：` : '说说使用体验，帮助他人判断是否适用'" />
      <div class="row gap8 mt8" style="justify-content: flex-end">
        <a-button v-if="replyTarget" size="small" @click="replyTarget = null">取消回复</a-button>
        <a-button type="primary" size="small" :loading="posting" @click="submitComment">发表评论</a-button>
      </div>
    </div>

    <!-- 评论列表：两级树，每条支持回复；资产责任人可官方回复与隐藏 -->
    <div v-if="!page.items.length" class="small muted rc-empty">还没有评论，来做第一个评价的人</div>
    <div v-for="c in page.items" :key="c.id" class="rc-item">
      <div class="rc-item-head">
        <b>{{ c.owner }}</b>
        <span class="chip" :class="c.role === '开发者' ? 'primary' : ''">{{ c.role }}</span>
        <span class="small muted">{{ c.createdAt }}</span>
      </div>
      <p class="rc-content">{{ c.content }}</p>
      <div class="rc-ops">
        <a-link @click="startReply(c)">回复</a-link>
        <template v-if="isOwner">
          <a-link @click="startDeveloperReply(c)">官方回复</a-link>
          <a-link status="danger" @click="hide(c)">隐藏</a-link>
        </template>
      </div>
      <div v-for="r in c.replies" :key="r.id" class="rc-reply">
        <div class="rc-item-head">
          <b>{{ r.owner }}</b>
          <span class="chip" :class="r.role === '开发者' ? 'primary' : ''">{{ r.role }}</span>
          <span v-if="r.replyTo" class="small muted">回复 {{ r.replyTo }}</span>
          <span class="small muted">{{ r.createdAt }}</span>
        </div>
        <p class="rc-content">{{ r.content }}</p>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 评分与评论面板：详情页内嵌，统一走 /api/v1/square 系列接口。
 * 评分与评论均以 subjectType + subjectId 定位，智能体与工作流共用同一套组件。
 */
import { computed, onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import type { CommentPage, CommentView, RatingSummary, SquareSubjectType } from '@/types'
import { runtime } from '@/api/runtime'

const props = defineProps<{
  subjectType: SquareSubjectType
  subjectId: string
  /** 当前用户是否为资产责任人：决定是否展示官方回复与隐藏入口 */
  isOwner?: boolean
}>()

const emptySummary = (): RatingSummary => ({
  subjectType: props.subjectType, subjectId: props.subjectId,
  average: 0, count: 0, myScore: 0, topTags: []
})

const summary = ref<RatingSummary>(emptySummary())
const page = ref<CommentPage>({ items: [], total: 0 })
const myScore = ref(0)
const myTags = ref('')
const draft = ref('')
/** 回复目标：普通回复直接带 parentId；官方回复走专属接口 */
const replyTarget = ref<CommentView | null>(null)
/** 当前回复是否为官方身份：决定提交时走开发者回复接口 */
const replyAsDeveloper = ref(false)
const saving = ref(false)
const posting = ref(false)

const isOwner = computed(() => !!props.isOwner)

async function load() {
  try {
    const [s, list] = await Promise.all([
      runtime.getRating(props.subjectType, props.subjectId),
      runtime.listComments(props.subjectType, props.subjectId)
    ])
    summary.value = s
    myScore.value = s.myScore
    page.value = list
  } catch (error) {
    Message.warning((error as Error).message || '评价加载失败')
  }
}

async function submitRating() {
  if (!myScore.value) { Message.warning('请先选择星级'); return }
  saving.value = true
  try {
    summary.value = await runtime.rateSubject({
      subjectType: props.subjectType,
      subjectId: props.subjectId,
      score: myScore.value,
      tags: myTags.value.trim() || undefined
    })
    Message.success('评分已提交')
  } catch (error) {
    Message.error((error as Error).message || '评分失败')
  } finally {
    saving.value = false
  }
}

function startReply(c: CommentView) {
  replyTarget.value = c
  replyAsDeveloper.value = false
}

/** 官方回复：仅责任人可见，复用同一输入框，提交时走开发者回复接口 */
function startDeveloperReply(c: CommentView) {
  replyTarget.value = c
  replyAsDeveloper.value = true
}

function startComment() {
  replyTarget.value = null
  replyAsDeveloper.value = false
}

async function submitReply(target: CommentView, developer: boolean) {
  const content = draft.value.trim()
  if (!content) { Message.warning('请输入回复内容'); return }
  posting.value = true
  try {
    if (developer) {
      await runtime.replyComment(target.id, content)
    } else {
      await runtime.addComment({
        subjectType: props.subjectType,
        subjectId: props.subjectId,
        parentId: target.id,
        content
      })
    }
    draft.value = ''
    replyTarget.value = null
    replyAsDeveloper.value = false
    page.value = await runtime.listComments(props.subjectType, props.subjectId)
    Message.success(developer ? '已发布官方回复' : '回复成功')
  } catch (error) {
    Message.error((error as Error).message || '回复失败')
  } finally {
    posting.value = false
  }
}

async function submitComment() {
  const content = draft.value.trim()
  if (!content) { Message.warning('请输入评论内容'); return }
  if (replyTarget.value) { await submitReply(replyTarget.value, replyAsDeveloper.value); return }
  posting.value = true
  try {
    await runtime.addComment({ subjectType: props.subjectType, subjectId: props.subjectId, content })
    draft.value = ''
    page.value = await runtime.listComments(props.subjectType, props.subjectId)
    Message.success('评论已发布')
  } catch (error) {
    Message.error((error as Error).message || '评论失败')
  } finally {
    posting.value = false
  }
}

async function hide(c: CommentView) {
  try {
    await runtime.hideComment(c.id)
    page.value = await runtime.listComments(props.subjectType, props.subjectId)
    Message.success('已隐藏该评论')
  } catch (error) {
    Message.error((error as Error).message || '隐藏失败')
  }
}

onMounted(load)
</script>

<style scoped>
.rc-panel { padding-top: 4px; }
.rc-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.rc-rate { display: flex; gap: 20px; padding: 12px 14px; border: 1px solid var(--line-2); border-radius: 9px; background: var(--fill-1); }
.rc-score { text-align: center; flex: 0 0 120px; }
.rc-avg { font-size: 30px; font-weight: 700; line-height: 1.1; }
.rc-mine { flex: 1; min-width: 0; }
.rc-editor { margin-top: 14px; }
.rc-empty { padding: 20px 0; text-align: center; }
.rc-item { padding: 12px 0; border-bottom: 1px dashed var(--line-2); }
.rc-item:last-child { border-bottom: none; }
.rc-item-head { display: flex; align-items: center; gap: 8px; font-size: 12.5px; }
.rc-content { font-size: 12.5px; line-height: 1.7; color: var(--ink-1); margin: 6px 0; white-space: pre-wrap; word-break: break-word; }
.rc-ops { display: flex; gap: 14px; font-size: 12px; }
.rc-reply { margin-top: 8px; padding: 8px 12px; background: var(--fill-1); border-radius: 8px; }
@media (max-width: 900px) { .rc-rate { flex-direction: column; } .rc-score { flex: none; } }
</style>
