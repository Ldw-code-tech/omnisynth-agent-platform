<template>
  <div class="skill-import">
    <div class="page-head">
      <div>
        <h1>技能导入</h1>
        <div class="small muted mt6">
          从公开仓库批量导入 SKILL.md：扫描仓库 → 勾选技能 → 逐个入库，导入后出现在「MCP 服务」清单的组件来源里
        </div>
      </div>
      <div class="acts">
        <a-button @click="router.push('/developer')">
          <template #icon><icon-link /></template>前往 MCP 服务
        </a-button>
      </div>
    </div>

    <!-- 第一步：粘贴仓库链接 -->
    <div class="panel">
      <div class="panel-h">
        <b>扫描仓库</b>
        <span class="small muted">支持 GitHub / Gitee / GitLab 公开仓库 · 扫描全部 SKILL.md</span>
      </div>
      <div class="row gap8 stretch">
        <a-input
          v-model="repoUrl"
          placeholder="例如：https://github.com/morluto/rea"
          allow-clear
          :disabled="scanning"
          @press-enter="startScan"
        />
        <a-button type="primary" :loading="scanning" :disabled="!repoUrl.trim()" @click="startScan">
          <template #icon><icon-search /></template>{{ scanning ? '扫描中…' : '扫描技能' }}
        </a-button>
      </div>
      <div class="notice mt8">
        <icon-info-circle />
        技能是自带完整说明的 Markdown 文件，无需大模型推断，因此比工具导入快得多。
        与「工具导入」的区别：这里导入的是 SKILL.md 技能描述，不是可调用的 MCP 工具。
        扫描会按目录逐层查找 SKILL.md；若遇到 GitHub 限流提示，请稍后重试或联系管理员配置访问令牌。
      </div>
    </div>

    <!-- 第二步：扫描结果 -->
    <div v-if="result" class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>扫描结果</b>
          <span class="chip">{{ result.skills.length }} 个 SKILL.md</span>
          <span class="chip success">{{ selectedCount }} 个已选</span>
        </div>
        <div class="row gap6">
          <a-button size="small" :disabled="importing" @click="toggleAll(true)">全选</a-button>
          <a-button size="small" :disabled="importing" @click="toggleAll(false)">全不选</a-button>
        </div>
      </div>
      <div class="row gap6 wrap mb12">
        <span class="chip">{{ repoTypeLabel(result.repoType) }}</span>
        <span class="chip mono">{{ result.owner }}/{{ result.repo }}</span>
        <span v-if="result.branch" class="chip">{{ result.branch }}</span>
        <a-link v-if="result.repoUrl" :href="result.repoUrl" target="_blank">查看仓库</a-link>
      </div>

      <div class="skill-list">
        <div v-for="(s, i) in skills" :key="i" class="skill-card" :class="{ off: !s.selected }">
          <div class="row between gap8">
            <a-checkbox v-model="s.selected" :disabled="importing">
              <span class="mono">{{ s.path }}</span>
            </a-checkbox>
            <span class="chip" :class="statusClass(s)">{{ statusLabel(s) }}</span>
          </div>
          <div class="skill-name mt8">
            <b>{{ s.name || '（未能识别技能名）' }}</b>
            <span v-if="s.alias" class="chip small mono ml6">{{ s.alias }}</span>
          </div>
          <div class="small muted mt6">{{ s.description || '该文件未包含 description 字段' }}</div>
        </div>
      </div>

      <div class="notice warn mt16">
        <icon-exclamation-circle />
        同名技能已存在时会被判为冲突并跳过；如需覆盖更新，请在「组件管理」里对已有技能重新导入。
      </div>
      <div class="row gap8 mt12">
        <a-button
          type="primary"
          :loading="importing"
          :disabled="selectedCount === 0"
          @click="startImport"
        >
          导入 {{ selectedCount }} 个技能
        </a-button>
        <a-button :disabled="importing" @click="resetAll">重新扫描</a-button>
      </div>

      <!-- 导入结果明细 -->
      <div v-if="imported.length" class="result-box mt16">
        <div class="panel-h"><b>导入结果</b></div>
        <div v-for="(r, i) in imported" :key="i" class="result-row">
          <icon-check-circle v-if="r.ok" class="ic ok" />
          <icon-close-circle v-else class="ic fail" />
          <span class="mono">{{ r.path }}</span>
          <span class="small" :class="r.ok ? 'muted' : 'danger-txt'">{{ r.message }}</span>
        </div>
      </div>
    </div>

    <!-- 扫描中的阻塞遮罩：避免用户以为页面卡死 -->
    <a-modal
      :visible="scanning"
      :footer="false"
      :closable="false"
      :mask-closable="false"
      :width="420"
      title="正在扫描仓库"
    >
      <div class="progress-box">
        <a-spin size="32" />
        <div class="progress-step">{{ scanStep }}</div>
        <div class="small muted">扫描只抓取 SKILL.md 原文，不做模型推断；大仓库通常需要 20~60 秒</div>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 开发者中心 / 技能导入
 * 页面职责：扫描公开仓库中的全部 SKILL.md → 用户勾选 → 逐个提交 /v1/skills/import 入库。
 * 与工具导入的分工：工具导入产出可调用的 MCP 工具（走 /v1/mcp/import）；
 *                   技能导入产出 SKILL.md 描述的技能（走 /v1/skills/import）。
 * 关键设计：技能自带完整说明，不需要大模型推断，因此扫描阶段不消耗模型调用。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconCheckCircle,
  IconCloseCircle,
  IconExclamationCircle,
  IconInfoCircle,
  IconLink,
  IconSearch,
} from '@arco-design/web-vue/es/icon'
import { importRepoSkills, scanRepoSkills, type RepoSkillsResult } from '@/api/mcpImport'

const router = useRouter()

const repoUrl = ref('')
const scanning = ref(false)
const importing = ref(false)
const result = ref<RepoSkillsResult | null>(null)

/** 单个技能的导入状态 */
interface SkillRow {
  path: string
  content: string
  name: string
  alias: string
  description: string
  selected: boolean
  status: '待导入' | '已导入' | '跳过' | '失败'
  message: string
}
const skills = ref<SkillRow[]>([])

const selectedCount = computed(() => skills.value.filter((s) => s.selected && s.status === '待导入').length)

/** 扫描阶段文案：后端一次性返回，前端按时间推进提示，让等待有反馈 */
const scanStep = ref('正在读取仓库文件列表…')
let scanTimer: ReturnType<typeof setInterval> | null = null
const SCAN_STEPS = [
  '正在读取仓库文件列表…',
  '正在筛选 SKILL.md 文件…',
  '正在并行抓取技能原文…',
  '即将完成，正在整理结果…',
]

function startScanProgress() {
  let index = 0
  scanStep.value = SCAN_STEPS[0]
  // 大仓库（数千文件）扫描约 20~60 秒，按阶段推进提示让等待可见
  scanTimer = setInterval(() => {
    index = Math.min(index + 1, SCAN_STEPS.length - 1)
    scanStep.value = SCAN_STEPS[index]
  }, 5000)
}

function stopScanProgress() {
  if (scanTimer) {
    clearInterval(scanTimer)
    scanTimer = null
  }
}

onUnmounted(stopScanProgress)

/**
 * 从 SKILL.md 原文里读 frontmatter 的 name / description / alias，
 * 仅用于列表预览；真正的校验与解析仍由后端完成。
 */
function parseFrontmatter(content: string): { name: string; alias: string; description: string } {
  const match = content.match(/^---\r?\n([\s\S]*?)\r?\n---/)
  const meta: Record<string, string> = {}
  if (match) {
    for (const line of match[1].split(/\r?\n/)) {
      const kv = line.match(/^([A-Za-z_][\w-]*)\s*:\s*(.*)$/)
      if (kv) meta[kv[1]] = kv[2].trim().replace(/^['"]|['"]$/g, '')
    }
  }
  return {
    name: meta.name || '',
    alias: meta.alias || '',
    description: meta.description || '',
  }
}

async function startScan() {
  const url = repoUrl.value.trim()
  if (!url) {
    Message.warning('请输入仓库链接')
    return
  }
  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    Message.warning('仓库链接必须是 http:// 或 https:// 地址')
    return
  }
  scanning.value = true
  result.value = null
  skills.value = []
  imported.value = []
  startScanProgress()
  try {
    const res = await scanRepoSkills(url)
    result.value = res
    skills.value = res.skills.map((s) => {
      const fm = parseFrontmatter(s.content)
      return {
        path: s.path,
        content: s.content,
        name: fm.name,
        alias: fm.alias,
        description: fm.description,
        selected: true,
        status: '待导入' as const,
        message: '',
      }
    })
    Message.success(`扫描完成，找到 ${res.skills.length} 个 SKILL.md`)
  } catch (e) {
    // 后端会把 GitHub 限流、目录为空等原因放在 message 里，直接透出便于用户判断下一步
    Message.error((e as Error).message || '仓库扫描失败')
  } finally {
    stopScanProgress()
    scanning.value = false
  }
}

function toggleAll(value: boolean) {
  skills.value.forEach((s) => {
    if (s.status === '待导入') s.selected = value
  })
}

function resetAll() {
  result.value = null
  skills.value = []
  imported.value = []
  repoUrl.value = ''
}

function repoTypeLabel(type: string): string {
  const map: Record<string, string> = { github: 'GitHub', gitee: 'Gitee', gitlab: 'GitLab' }
  return map[type] || type
}

function statusLabel(s: SkillRow): string {
  return s.status
}

function statusClass(s: SkillRow): string {
  if (s.status === '已导入') return 'success'
  if (s.status === '失败') return 'danger'
  if (s.status === '跳过') return 'warning'
  return ''
}

interface ImportOutcome {
  path: string
  ok: boolean
  message: string
}
const imported = ref<ImportOutcome[]>([])

/** 批量导入：一次请求提交，后端做格式适配并逐个入库 */
async function startImport() {
  const targets = skills.value.filter((s) => s.selected && s.status === '待导入')
  if (!targets.length) {
    Message.warning('请至少勾选一个技能')
    return
  }
  importing.value = true
  imported.value = []
  try {
    const res = await importRepoSkills(
      result.value?.repoUrl || repoUrl.value.trim(),
      targets.map((s) => ({ path: s.path, content: s.content })),
    )
    // 把后端结果回填到对应行，便于用户直接看到哪条成功哪条失败
    for (const item of res.items) {
      const row = skills.value.find((s) => s.path === item.path)
      if (!row) continue
      if (item.ok) {
        row.status = '已导入'
        row.message = item.alias ? `已创建技能 ${item.alias}` : '已创建技能'
      } else {
        // 别名冲突属于预期结果，单独标为跳过便于区分
        row.status = item.message.includes('已存在') ? '跳过' : '失败'
        row.message = item.message
      }
      imported.value.push({ path: item.path, ok: item.ok, message: row.message })
    }
    if (res.okCount > 0) {
      Message.success(`导入完成，成功 ${res.okCount} / ${res.items.length} 个技能`)
    } else {
      Message.warning('没有技能导入成功，请查看下方结果明细')
    }
  } catch (e) {
    Message.error((e as Error).message || '技能导入失败')
  } finally {
    importing.value = false
  }
}

onMounted(() => {
  // 支持从 MCP 服务页带 repoUrl 直接进入并自动扫描
  const preset = router.currentRoute.value.query.repoUrl
  if (typeof preset === 'string' && preset) {
    repoUrl.value = preset
    startScan()
  }
})
</script>

<style scoped>
.skill-import {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.skill-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 480px;
  overflow-y: auto;
  padding-right: 4px;
}
.skill-card {
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  padding: 12px 14px;
  background: var(--color-bg-2);
  transition: opacity 0.2s;
}
.skill-card.off {
  opacity: 0.55;
}
.skill-name {
  font-size: 14px;
}
.result-box {
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  padding: 12px 14px;
  background: var(--color-bg-2);
}
.result-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 5px 0;
  font-size: 13px;
  border-bottom: 1px dashed var(--color-border-1);
}
.result-row:last-child {
  border-bottom: none;
}
.result-row .ic {
  font-size: 15px;
  flex-shrink: 0;
}
.result-row .ic.ok {
  color: rgb(var(--success-6));
}
.result-row .ic.fail {
  color: rgb(var(--danger-6));
}
.danger-txt {
  color: rgb(var(--danger-6));
}
.progress-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 12px 0 20px;
  text-align: center;
}
.progress-step {
  font-size: 14px;
  font-weight: 500;
}
</style>
