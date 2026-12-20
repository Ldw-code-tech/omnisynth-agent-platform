<template>
  <!--
    系统管理 · 系统设置
    页面职责：维护平台品牌与合规类全局配置——名称、副标题、LOGO、登录欢迎语、
              版权文案、备案号与联系邮箱；保存后全站生效（控制台 / 登录页 / 门户 / 浏览器标题）。
    数据来源：src/stores/settings（内部调用 api.settings / api.updateSettings）。
    权限与路由：路由 /system/settings，meta.module = 'system'；仅超级管理员可访问。
    一期边界：LOGO 为 data URI 存储（前端压缩到 128px）；未含登录安全策略等高级配置。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>系统设置</h1>
        <div class="small muted">平台名称与 LOGO 修改后立即全站生效</div>
      </div>
      <div class="acts">
        <a-button type="primary" :loading="saving" @click="save">
          <template #icon><icon-save /></template>
          保存设置
        </a-button>
      </div>
    </div>

    <div class="set-grid">
      <!-- 品牌设置 -->
      <div class="panel">
        <div class="panel-head">
          <b>品牌设置</b>
          <span class="small muted">应用于控制台侧栏、登录页、门户导航与浏览器标题</span>
        </div>

        <div class="frow">
          <label>平台名称</label>
          <a-input v-model="form.platformName" :max-length="40" placeholder="如：万象智合" allow-clear />
        </div>
        <div class="frow">
          <label>平台副标题</label>
          <a-input v-model="form.platformSubtitle" :max-length="60" placeholder="如：OmniSynth" allow-clear />
        </div>
        <div class="frow">
          <label>平台 LOGO</label>
          <div class="logo-row">
            <div class="logo-preview">
              <img v-if="logo" :src="logo" alt="平台 LOGO" />
              <span v-else>{{ form.platformName.slice(0, 1) || '万' }}</span>
            </div>
            <div class="logo-ops">
              <div class="row gap6">
                <a-button size="small" @click="logoInput?.click()">上传图片</a-button>
                <a-button v-if="logo" size="small" status="danger" @click="removeLogo">移除</a-button>
              </div>
              <span class="small muted">PNG / JPG / SVG，自动压缩到 128px；未上传时显示名称首字</span>
            </div>
            <input
              ref="logoInput"
              type="file"
              accept="image/*"
              style="display: none"
              @change="onLogoChange"
            />
          </div>
        </div>
        <div class="frow">
          <label>登录页视觉图片</label>
          <div class="visual-row">
            <div class="visual-preview">
              <img v-if="visual" :src="visual" alt="登录页视觉图片" />
              <span v-else class="small muted">未设置，使用默认插画</span>
            </div>
            <div class="logo-ops">
              <div class="row gap6">
                <a-button size="small" @click="visualInput?.click()">{{ visual ? '更换图片' : '上传图片' }}</a-button>
                <a-button v-if="visual" size="small" status="danger" @click="visual = ''">移除</a-button>
              </div>
              <span class="small muted">应用于登录页左侧视觉区，自动压缩到最长边 1400px；未上传时显示默认插画</span>
            </div>
            <input
              ref="visualInput"
              type="file"
              accept="image/*"
              style="display: none"
              @change="onVisualChange"
            />
          </div>
        </div>
        <div class="frow">
          <label>登录欢迎语</label>
          <a-textarea
            v-model="form.loginSlogan"
            :max-length="200"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            placeholder="展示在登录页品牌介绍区的欢迎文案，留空时使用默认文案"
          />
        </div>
      </div>

      <!-- 页脚与联系 -->
      <div class="panel">
        <div class="panel-head">
          <b>页脚与联系</b>
          <span class="small muted">门户页脚版权、备案号与平台联系邮箱</span>
        </div>

        <div class="frow">
          <label>版权文案</label>
          <a-input v-model="form.footerText" :max-length="120" placeholder="留空时使用默认文案" allow-clear />
        </div>
        <div class="frow">
          <label>ICP 备案号</label>
          <a-input v-model="form.beianNo" :max-length="60" placeholder="如：京ICP备2026xxxxxx号-1" allow-clear />
        </div>
        <div class="frow">
          <label>联系邮箱</label>
          <a-input v-model="form.contactEmail" :max-length="80" placeholder="如：support@omnisynth.cn" allow-clear />
        </div>

        <!-- 实时预览：按当前表单内容渲染页脚效果，保存前即可核对 -->
        <div class="preview-box">
          <span class="small muted">页脚预览</span>
          <div class="preview-line">{{ previewCopy }}</div>
          <div v-if="form.beianNo" class="preview-line muted">{{ form.beianNo }}</div>
        </div>
      </div>

      <!-- 智能体头像：为各智能体配置专属头像，保存后广场卡片与详情页立即生效 -->
      <div class="panel avatar-panel">
        <div class="panel-head">
          <b>智能体头像</b>
          <span class="small muted">上传后立即保存并全站生效；未配置时按智能体形态显示默认图标</span>
        </div>
        <a-spin v-if="agentsLoading" class="avatar-spin" />
        <template v-else>
          <div class="avatar-grid">
            <div v-for="a in agents" :key="a.id" class="avatar-card">
              <div class="avatar-preview">
                <img v-if="a.avatar" :src="a.avatar" :alt="a.name" />
                <span v-else :style="formTint(a.form)">{{ a.name.slice(0, 1) }}</span>
              </div>
              <div class="avatar-name" :title="a.name">{{ a.name }}</div>
              <div class="row gap4 avatar-ops">
                <a-button size="mini" :loading="uploadingId === a.id" @click="pickAvatar(a)">
                  {{ a.avatar ? '更换' : '上传' }}
                </a-button>
                <a-button v-if="a.avatar" size="mini" status="danger" :loading="uploadingId === a.id" @click="clearAvatar(a)">
                  移除
                </a-button>
              </div>
            </div>
          </div>
          <div v-if="!agents.length" class="empty-box">暂无智能体，请先在创建中心新建</div>
        </template>
        <input
          ref="avatarInput"
          type="file"
          accept="image/*"
          style="display: none"
          @change="onAvatarChange"
        />
      </div>
    </div>

    <div class="panel meta-line">
      <span class="small muted">最近更新：{{ settings.data.updatedAt || '从未修改，当前为内置默认配置' }}</span>
    </div>

    <!-- 记忆系统口径：注入/抽取/遗忘的全局开关，个人记忆在「记忆系统」页维护（T-M4-06） -->
    <div class="panel harden-panel">
      <div class="panel-head">
        <b>记忆系统</b>
        <span class="small muted">记忆按「用户 + 租户」隔离，只注入当前用户自己的记忆；关闭后对话不再读写记忆</span>
      </div>
      <div v-if="memoryStats" class="harden-list">
        <div class="harden-row">
          <div class="harden-name">
            <b>记忆注入</b>
            <span class="small muted">对话时按相关度挑选记忆拼进提示词</span>
          </div>
          <div class="harden-mode">
            <a-tag :color="memoryStats.enabled ? 'green' : 'red'" size="small">
              {{ memoryStats.enabled ? '已启用' : '已关闭' }}
            </a-tag>
          </div>
          <div class="harden-detail small">
            单条记忆上限 {{ memoryStats.maxItems }} 条；当前共 {{ memoryStats.total }} 条（生效 {{ memoryStats.active }} /
            待确认 {{ memoryStats.pending }} / 可遗忘 {{ memoryStats.stale }}）
          </div>
        </div>
        <div class="harden-row">
          <div class="harden-name">
            <b>自动抽取</b>
            <span class="small muted">从对话中识别偏好、背景与长期要求</span>
          </div>
          <div class="harden-mode">
            <a-tag :color="memoryStats.autoCapture ? 'green' : 'gray'" size="small">
              {{ memoryStats.autoCapture ? '已开启' : '已关闭' }}
            </a-tag>
            <a-tag v-if="memoryStats.autoCapture && memoryStats.requireConfirm" color="orange" size="small">
              需用户确认
            </a-tag>
          </div>
          <div class="harden-detail small">
            {{ memoryStats.requireConfirm ? '抽取结果进入待确认队列，用户采纳后才参与注入' : '抽取结果直接生效' }}
          </div>
        </div>
        <div class="harden-row">
          <div class="harden-name">
            <b>记忆遗忘</b>
            <span class="small muted">长期不被命中且价值低的记忆会被标记，不做自动删除</span>
          </div>
          <div class="harden-mode">
            <a-tag color="arcoblue" size="small">衰减 {{ memoryStats.decayDays }} 天</a-tag>
          </div>
          <div class="harden-detail small">
            清理需在「记忆系统 → 可遗忘」页手动触发
          </div>
        </div>
      </div>
      <div v-else class="empty-box">暂无记忆配置数据</div>
    </div>

    <!-- 平台加固状态：四条外部依赖的当前口径与降级情况（T-M16-14） -->
    <div class="panel harden-panel">
      <div class="panel-head">
        <b>平台加固状态</b>
        <span class="small muted">外部依赖不可用时平台自动降级，业务不中断；真实凭据与密钥不在此展示</span>
      </div>
      <a-spin v-if="statusLoading" class="avatar-spin" />
      <div v-else class="harden-list">
        <div v-for="row in statusRows" :key="row.key" class="harden-row">
          <div class="harden-name">
            <b>{{ row.name }}</b>
            <span class="small muted">{{ row.desc }}</span>
          </div>
          <div class="harden-mode">
            <a-tag :color="row.degraded ? 'orange' : (row.ready ? 'green' : 'gray')" size="small">
              {{ row.mode }}
            </a-tag>
            <a-tag v-if="row.degraded" color="red" size="small">已降级</a-tag>
          </div>
          <div class="harden-detail small">{{ row.detail }}</div>
        </div>
        <div v-if="!statusRows.length" class="empty-box">暂无状态数据</div>
      </div>
    </div>

    <!-- SSO 角色映射：IdP 组 → 平台角色 -->
    <div class="panel harden-panel">
      <div class="panel-head row between">
        <div class="col">
          <b>统一身份角色映射</b>
          <span class="small muted">IdP 组命中后覆盖平台角色；未命中沿用用户已有角色，不会提权</span>
        </div>
        <a-button size="small" type="primary" @click="openMapping()">
          <template #icon><icon-plus /></template>
          新增映射
        </a-button>
      </div>

      <div v-if="ssoStatus" class="sso-hint">
        <a-tag :color="ssoStatus.enabled ? 'green' : 'gray'" size="small">
          {{ ssoStatus.enabled ? '已启用' : '未启用' }}
        </a-tag>
        <span class="small">协议 {{ ssoStatus.protocol.toUpperCase() }}</span>
        <a-tag v-if="ssoStatus.issues.length" color="orange" size="small">
          配置缺失 {{ ssoStatus.issues.length }} 项
        </a-tag>
        <span v-if="ssoStatus.issues.length" class="small muted">{{ ssoStatus.issues.join('；') }}</span>
        <span class="small muted">降级：{{ ssoStatus.fallbackLocal ? '允许回落本地登录' : '禁用（仅统一身份）' }}</span>
      </div>

      <a-table :data="mappings" :loading="mappingLoading" :pagination="false" size="small" row-key="id">
        <template #columns>
          <a-table-column title="协议" :width="90">
            <template #cell="{ record }">
              <a-tag size="small">{{ record.protocol === '*' ? '全部' : String(record.protocol).toUpperCase() }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="IdP 组" data-index="idpGroup" ellipsis />
          <a-table-column title="平台角色" :width="130">
            <template #cell="{ record }">{{ roleLabel(record.roleKey) }}</template>
          </a-table-column>
          <a-table-column title="说明" data-index="description" ellipsis />
          <a-table-column title="状态" :width="80">
            <template #cell="{ record }">
              <a-tag :color="record.enabled ? 'green' : 'gray'" size="small">
                {{ record.enabled ? '启用' : '停用' }}
              </a-tag>
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="120">
            <template #cell="{ record }">
              <a-button size="mini" type="text" @click="openMapping(record)">编辑</a-button>
              <a-popconfirm content="确认删除该映射？" @ok="removeMapping(record.id)">
                <a-button size="mini" type="text" status="danger">删除</a-button>
              </a-popconfirm>
            </template>
          </a-table-column>
        </template>
      </a-table>

      <a-modal v-model:visible="mappingVisible" :title="mappingForm.id ? '编辑角色映射' : '新增角色映射'"
               :on-before-ok="saveMapping" unmount-on-close>
        <div class="frow">
          <label>协议</label>
          <a-select v-model="mappingForm.protocol">
            <a-option value="oidc">OIDC</a-option>
            <a-option value="saml">SAML</a-option>
            <a-option value="ldap">LDAP / AD</a-option>
            <a-option value="*">全部协议</a-option>
          </a-select>
        </div>
        <div class="frow">
          <label>IdP 组名</label>
          <a-input v-model="mappingForm.idpGroup" placeholder="如：omni-dev（大小写不敏感）" allow-clear />
        </div>
        <div class="frow">
          <label>平台角色</label>
          <a-select v-model="mappingForm.roleKey" placeholder="选择命中后授予的角色">
            <a-option v-for="r in roleOptions" :key="r.roleKey" :value="r.roleKey">
              {{ r.name }}（{{ r.roleKey }}）
            </a-option>
          </a-select>
        </div>
        <div class="frow">
          <label>说明</label>
          <a-input v-model="mappingForm.description" placeholder="可选，记录该映射的用途" allow-clear />
        </div>
        <div class="frow">
          <label>启用</label>
          <a-switch v-model="mappingForm.enabled" />
        </div>
      </a-modal>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconSave, IconPlus } from '@arco-design/web-vue/es/icon'
import { useSettingsStore } from '@/stores/settings'
import { api } from '@/api'
import type {
  MemoryStats,
  PlatformStatus,
  SsoRoleMapping,
  SsoRoleOption,
  SsoStatus
} from '@/api'
import type { Agent } from '@/types'

const settings = useSettingsStore()
const saving = ref(false)
const logo = ref('')
const logoInput = ref<HTMLInputElement>()
/** 登录页左侧视觉图片（data URI），与表单一起点击「保存设置」提交 */
const visual = ref('')
const visualInput = ref<HTMLInputElement>()

const form = reactive({
  platformName: '',
  platformSubtitle: '',
  loginSlogan: '',
  footerText: '',
  beianNo: '',
  contactEmail: ''
})

/* ---------------- 智能体头像 ---------------- */
const agents = ref<Agent[]>([])
const agentsLoading = ref(false)
/** 当前正在上传/移除头像的智能体：控制按钮 loading 态 */
const uploadingId = ref('')
const avatarInput = ref<HTMLInputElement>()
/** 头像上传目标：点「上传/更换」时记录，选图后写入该智能体 */
let avatarTarget: Agent | null = null

/* ---------------- 平台加固状态（T-M16-14） ---------------- */
const statusLoading = ref(false)
const platformStatus = ref<PlatformStatus | null>(null)

/** 四行状态：统一身份 / 密钥托管 / 策略引擎 / MCP 传输 */
const statusRows = computed(() => {
  const s = platformStatus.value
  if (!s) return []
  return [
    { key: 'sso', name: '统一身份', desc: 'OIDC / SAML / LDAP', ...s.sso },
    { key: 'secret', name: '密钥托管', desc: 'Vault / 本地加密', ...s.secret },
    { key: 'authz', name: '策略引擎', desc: 'OPA / 内置 RBAC', ...s.authz },
    { key: 'mcp', name: 'MCP 传输', desc: 'HTTP / SSE / stdio', ...s.mcp }
  ]
})

async function loadPlatformStatus() {
  statusLoading.value = true
  try {
    platformStatus.value = await api.platformStatus()
  } catch {
    platformStatus.value = null
  } finally {
    statusLoading.value = false
  }
}

/* ---------------- 记忆系统口径（T-M4-06） ---------------- */
const memoryStats = ref<MemoryStats | null>(null)

/** 记忆是可选能力，接口不可用时整块隐藏而不是弹出错误 */
async function loadMemoryStats() {
  try {
    memoryStats.value = await api.memoryStats()
  } catch {
    memoryStats.value = null
  }
}

/* ---------------- SSO 角色映射 ---------------- */
const ssoStatus = ref<SsoStatus | null>(null)
const mappings = ref<SsoRoleMapping[]>([])
const roleOptions = ref<SsoRoleOption[]>([])
const mappingLoading = ref(false)
const mappingVisible = ref(false)
const mappingForm = reactive({
  id: '',
  protocol: 'oidc',
  idpGroup: '',
  roleKey: '',
  description: '',
  enabled: true
})

function roleLabel(roleKey: string) {
  return roleOptions.value.find(r => r.roleKey === roleKey)?.name || roleKey
}

async function loadSso() {
  mappingLoading.value = true
  try {
    const [status, rows, options] = await Promise.all([
      api.ssoStatus().catch(() => null),
      api.listSsoRoleMappings().catch(() => [] as SsoRoleMapping[]),
      api.listSsoRoleOptions().catch(() => [] as SsoRoleOption[])
    ])
    ssoStatus.value = status
    mappings.value = rows
    roleOptions.value = options
  } finally {
    mappingLoading.value = false
  }
}

function openMapping(record?: SsoRoleMapping) {
  mappingForm.id = record?.id || ''
  mappingForm.protocol = record?.protocol || 'oidc'
  mappingForm.idpGroup = record?.idpGroup || ''
  mappingForm.roleKey = record?.roleKey || ''
  mappingForm.description = record?.description || ''
  mappingForm.enabled = record?.enabled ?? true
  mappingVisible.value = true
}

/** 返回 false 阻止弹窗关闭，避免校验失败后用户输入丢失 */
async function saveMapping(): Promise<boolean> {
  if (!mappingForm.idpGroup.trim()) {
    Message.warning('IdP 组名不能为空')
    return false
  }
  if (!mappingForm.roleKey) {
    Message.warning('请选择平台角色')
    return false
  }
  const payload = {
    protocol: mappingForm.protocol,
    idpGroup: mappingForm.idpGroup.trim(),
    roleKey: mappingForm.roleKey,
    description: mappingForm.description.trim(),
    enabled: mappingForm.enabled
  }
  try {
    if (mappingForm.id) {
      await api.updateSsoRoleMapping(mappingForm.id, payload)
      Message.success('映射已更新')
    } else {
      await api.createSsoRoleMapping(payload)
      Message.success('映射已新增')
    }
    await loadSso()
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败，请稍后重试')
    return false
  }
}

async function removeMapping(id: string) {
  try {
    await api.deleteSsoRoleMapping(id)
    Message.success('映射已删除')
    await loadSso()
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '删除失败，请稍后重试')
  }
}

onMounted(async () => {
  // 强制拉取最新配置回填表单；后端不可用时 store 回退默认值
  await settings.load(true)
  form.platformName = settings.data.platformName
  form.platformSubtitle = settings.data.platformSubtitle
  form.loginSlogan = settings.data.loginSlogan
  form.footerText = settings.data.footerText
  form.beianNo = settings.data.beianNo
  form.contactEmail = settings.data.contactEmail
  logo.value = settings.data.logo
  visual.value = settings.data.loginVisual
  // 头像配置卡：拉取智能体列表（含已保存的 avatar）
  agentsLoading.value = true
  try {
    agents.value = await api.listAgents()
  } catch {
    agents.value = []
  } finally {
    agentsLoading.value = false
  }
  // 加固状态与 SSO 映射：失败不影响品牌设置的主流程
  loadPlatformStatus()
  loadSso()
  loadMemoryStats()
})

/** 未配置头像时的兜底底色：与广场卡片 / 详情页的形态配色保持一致 */
function formTint(form: string) {
  const map: Record<string, string> = {
    '流程执行型': 'background:var(--brand-bg);color:var(--brand)',
    '检索问答型': 'background:var(--success-bg);color:#00b42a',
    '内容生成型': 'background:var(--warning-bg);color:#ff7d00',
    '审核校验型': 'background:var(--danger-bg);color:#f53f3f',
    '监测预警型': 'background:var(--purple-bg);color:#722ed1',
    '交互服务型': 'background:var(--cyan-bg);color:#13c2c2'
  }
  return map[form] || ''
}

function pickAvatar(agent: Agent) {
  avatarTarget = agent
  avatarInput.value?.click()
}

/** 移除头像：后端以空串表示显式清除 */
async function clearAvatar(agent: Agent) {
  uploadingId.value = agent.id
  try {
    agents.value = agents.value.map(a => a.id === agent.id ? { ...a, avatar: '' } : a)
    await api.updateAgentAvatar(agent.id, '')
    Message.success(`已移除「${agent.name}」的头像`)
  } catch (e) {
    agents.value = agents.value.map(a => a.id === agent.id ? { ...a, avatar: agent.avatar } : a)
    Message.error(e instanceof Error ? e.message : '移除失败，请稍后重试')
  } finally {
    uploadingId.value = ''
  }
}

/**
 * 选图统一入口：校验类型与大小后压缩到指定最长边转 data URI。
 * callback 返回目标语义由调用方决定（平台 LOGO / 智能体头像 / 登录页视觉图片）。
 */
function readCompressedImage(e: Event, maxSize: number, onSuccess: (dataUri: string) => void) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    Message.warning('请选择图片文件')
    return
  }
  if (file.size > 8 * 1024 * 1024) {
    Message.warning('图片不能超过 8MB')
    return
  }
  const reader = new FileReader()
  reader.onload = () => {
    const img = new Image()
    img.onload = () => {
      const scale = Math.min(1, maxSize / Math.max(img.width, img.height))
      const w = Math.max(1, Math.round(img.width * scale))
      const h = Math.max(1, Math.round(img.height * scale))
      const canvas = document.createElement('canvas')
      canvas.width = w
      canvas.height = h
      const ctx = canvas.getContext('2d')
      if (!ctx) {
        Message.error('图片处理失败')
        return
      }
      ctx.drawImage(img, 0, 0, w, h)
      onSuccess(canvas.toDataURL('image/jpeg', 0.85))
    }
    img.onerror = () => Message.error('图片解析失败')
    img.src = reader.result as string
  }
  reader.readAsDataURL(file)
}

function onLogoChange(e: Event) {
  readCompressedImage(e, 128, (dataUri) => {
    logo.value = dataUri
    Message.success('LOGO 已就绪，点击右上角「保存设置」生效')
  })
}

function onVisualChange(e: Event) {
  readCompressedImage(e, 1400, (dataUri) => {
    visual.value = dataUri
    Message.success('登录页视觉图片已就绪，点击右上角「保存设置」生效')
  })
}

/** 页脚版权预览：与门户页脚的取值逻辑保持一致 */
const previewCopy = computed(() =>
  form.footerText ||
  `© 2026 ${form.platformName || '万象智合'} ${form.platformSubtitle || 'OmniSynth'} · 智能体研发应用管理平台`
)

function onAvatarChange(e: Event) {
  const target = avatarTarget
  if (!target) return
  uploadingId.value = target.id
  readCompressedImage(e, 128, async (dataUri) => {
    try {
      agents.value = agents.value.map(a => a.id === target.id ? { ...a, avatar: dataUri } : a)
      await api.updateAgentAvatar(target.id, dataUri)
      Message.success(`「${target.name}」头像已保存并全站生效`)
    } catch (err) {
      agents.value = agents.value.map(a => a.id === target.id ? { ...a, avatar: target.avatar } : a)
      Message.error(err instanceof Error ? err.message : '头像保存失败，请稍后重试')
    } finally {
      uploadingId.value = ''
    }
  })
}

function removeLogo() {
  logo.value = ''
}

async function save() {
  if (!form.platformName.trim()) {
    Message.warning('平台名称不能为空')
    return
  }
  saving.value = true
  try {
    await settings.update({ ...form, logo: logo.value, loginVisual: visual.value })
    Message.success('设置已保存并全站生效')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败，请稍后重试')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.set-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}

.panel {
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 20px;
}

.panel-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 16px;
}

.frow {
  margin-bottom: 14px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.frow > label {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
}

.logo-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.logo-preview {
  width: 56px;
  height: 56px;
  flex-shrink: 0;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--fill-1);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  font-size: 22px;
  font-weight: 700;
  color: var(--ink-1);
}

.logo-preview img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.logo-ops {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.visual-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.visual-preview {
  width: 160px;
  height: 100px;
  flex-shrink: 0;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--fill-1);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  text-align: center;
  padding: 4px;
}

.visual-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.preview-box {
  margin-top: 16px;
  padding: 12px 14px;
  border: 1px dashed var(--line);
  border-radius: 8px;
  background: var(--fill-1);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.preview-line {
  font-size: 13px;
  color: var(--ink-1);
}

.meta-line {
  margin-top: 16px;
}

/* ---------------- 智能体头像配置卡 ---------------- */
.avatar-panel {
  grid-column: 1 / -1;
}

.avatar-spin {
  display: block;
  margin: 24px auto;
}

.avatar-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: 12px;
}

.avatar-card {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 12px 10px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  background: var(--panel-bg);
}

.avatar-preview {
  width: 56px;
  height: 56px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--fill-1);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  font-size: 22px;
  font-weight: 700;
}

.avatar-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.avatar-name {
  max-width: 100%;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-1);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.avatar-ops {
  justify-content: center;
}

@media (max-width: 960px) {
  .set-grid {
    grid-template-columns: 1fr;
  }
}

/* ---------------- 平台加固状态 ---------------- */
.harden-panel {
  margin-top: 16px;
}

.harden-list {
  display: flex;
  flex-direction: column;
}

.harden-row {
  display: grid;
  grid-template-columns: 180px 160px 1fr;
  align-items: center;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px dashed var(--line);
}

.harden-row:last-child {
  border-bottom: 0;
}

.harden-name {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.harden-mode {
  display: flex;
  gap: 6px;
  align-items: center;
}

.harden-detail {
  color: var(--ink-2);
}

.sso-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  margin-bottom: 12px;
  border-radius: 8px;
  background: var(--fill-1);
}

.panel-head.row.between {
  flex-direction: row;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.col {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

@media (max-width: 960px) {
  .harden-row {
    grid-template-columns: 1fr;
    gap: 4px;
  }
}
</style>
