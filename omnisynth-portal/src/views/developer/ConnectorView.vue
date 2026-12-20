<template>
  <div class="connector-page">
    <div class="page-head">
      <div>
        <h1>应用连接器</h1>
        <p class="sub">一键接入企业微信、公众号、网盘等第三方应用；授权成功后自动注册为 MCP 工具，工作流与任务统一经网关调用</p>
      </div>
      <div class="row gap8">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <div class="stats">
      <div class="stat-card">
        <div class="k">连接器总数</div>
        <div class="v">{{ stats.total }}<small>个</small></div>
        <div class="d">目录中可接入的应用</div>
      </div>
      <div class="stat-card">
        <div class="k">已上架</div>
        <div class="v">{{ stats.online }}<small>个</small></div>
        <div class="d">通过审核可对外提供能力</div>
      </div>
      <div class="stat-card">
        <div class="k">我已授权</div>
        <div class="v">{{ stats.authorized }}<small>个</small></div>
        <div class="d">当前账号已完成授权且启用</div>
      </div>
      <div class="stat-card">
        <div class="k">扫描高风险</div>
        <div class="v">{{ stats.highRisk }}<small>个</small></div>
        <div class="d">存在明文端点或全量权限</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <a-radio-group v-model="category" type="button" size="small" @change="loadList">
            <a-radio value="">全部</a-radio>
            <a-radio v-for="c in categories" :key="c" :value="c">{{ c }}</a-radio>
          </a-radio-group>
        </div>
        <a-input v-model="keyword" placeholder="搜索名称 / 厂商 / 描述" allow-clear style="width: 240px" @press-enter="loadList" @clear="loadList" />
      </div>

      <a-spin :loading="loading" style="width: 100%">
        <div v-if="connectors.length" class="cards">
          <div v-for="item in connectors" :key="item.id" class="card">
            <div class="card-h">
              <div class="logo">{{ item.logoText || item.name.slice(0, 1) }}</div>
              <div class="card-title">
                <div class="name">
                  {{ item.name }}
                  <span v-if="item.builtin" class="chip">官方</span>
                </div>
                <div class="small muted">{{ item.vendor }} · {{ item.category }}</div>
              </div>
              <span class="chip" :class="statusClass(item.authStatus)">{{ item.authStatus }}</span>
            </div>

            <div class="desc">{{ item.description }}</div>

            <div class="meta">
              <span class="chip">{{ item.authType === 'oauth2' ? 'OAuth2' : 'API Key' }}</span>
              <span class="chip">{{ item.toolCount }} 个工具</span>
              <span class="chip" :class="item.status === '已上架' ? 'success' : 'warning'">{{ item.status }}</span>
              <span v-if="item.scanResult" class="chip" :class="item.scanResult === '通过' ? 'success' : (item.scanResult === '高风险' ? 'danger' : 'warning')">
                扫描{{ item.scanResult }}
              </span>
            </div>

            <div v-if="item.authStatus === '已授权'" class="auth-line">
              <span class="small muted">{{ item.accountLabel }}</span>
              <span v-if="item.mask" class="small mono muted">· {{ item.mask }}</span>
              <a-switch
                size="small"
                :model-value="item.enabled"
                :loading="busyId === item.id"
                @change="(v: string | number | boolean) => onToggle(item, Boolean(v))"
              />
            </div>

            <div class="card-f">
              <template v-if="item.authStatus !== '已授权'">
                <a-button size="small" type="primary" @click="openAuth(item)">连接</a-button>
              </template>
              <template v-else>
                <a-button size="small" @click="openAuth(item)">重新授权</a-button>
              </template>
              <a-button size="small" :loading="busyId === item.id" @click="onScan(item)">安全扫描</a-button>
              <a-button size="small" @click="onSubmit(item)">提交审核</a-button>
            </div>

            <div v-if="item.scanDetail" class="scan-note small muted">{{ item.scanDetail }}</div>
          </div>
        </div>
        <a-empty v-else-if="!loading" description="没有匹配的连接器" />
      </a-spin>
    </div>

    <!-- 授权弹窗 -->
    <a-modal v-model:visible="authVisible" :title="`连接 ${authTarget?.name || ''}`" :width="560" :mask-closable="false" @ok="submitAuth">
      <template v-if="authTarget">
        <div class="small muted mb12">{{ authTarget.description }}</div>
        <a-alert v-if="degradedMsg" type="warning" class="mb12">{{ degradedMsg }}</a-alert>
        <a-form :model="authForm" layout="vertical">
          <a-form-item label="授权方式">
            <a-radio-group v-model="authForm.mode" :disabled="!canOauth">
              <a-radio value="oauth2">OAuth2 授权码</a-radio>
              <a-radio value="apikey">API Key</a-radio>
            </a-radio-group>
            <div v-if="!canOauth" class="small muted mt6">该连接器未配置 IdP 授权地址，请使用 API Key 授权</div>
          </a-form-item>
          <template v-if="authForm.mode === 'oauth2'">
            <a-form-item label="授权回调地址（可选）">
              <a-input v-model="authForm.redirectUri" placeholder="https://your-domain/callback" />
            </a-form-item>
            <div v-if="oauthUrl" class="small">
              请在浏览器打开：<a :href="oauthUrl" target="_blank" rel="noopener" class="mono break">{{ oauthUrl }}</a>
            </div>
          </template>
          <template v-else>
            <a-form-item label="API Key" required>
              <a-input-password v-model="authForm.apiKey" placeholder="粘贴连接器控制台生成的密钥" />
              <div class="small muted mt6">密钥经 AES 加密落库，接口只回传末 4 位掩码</div>
            </a-form-item>
            <a-form-item label="账号标识（可选）">
              <a-input v-model="authForm.accountLabel" placeholder="例如：企业微信 · 研发部" />
            </a-form-item>
          </template>
        </a-form>
        <a-alert v-if="authResultMsg" type="success" class="mt12">{{ authResultMsg }}</a-alert>
      </template>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 应用连接器目录（T-M8-05）
 * - 不新建调用通道：授权后工具统一注册进 MCP 网关，本页只负责目录浏览与授权；
 * - 凭证安全：API Key 只上行一次，后端加密落库，页面只展示末 4 位掩码；
 * - 可降级：IdP 未配置时由后端返回 degraded，页面如实提示并引导改用 API Key。
 */
import { computed, onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  authorizeConnector,
  authorizeConnectorApiKey,
  getConnectorStats,
  listConnectors,
  scanConnector,
  submitConnector,
  toggleConnector,
  type ConnectorStats,
  type ConnectorView
} from '@/api/connector'

const loading = ref(false)
const busyId = ref('')
const keyword = ref('')
const category = ref('')
const connectors = ref<ConnectorView[]>([])
const stats = ref<ConnectorStats>({ total: 0, online: 0, authorized: 0, builtin: 0, highRisk: 0 })

const categories = ['办公', '内容', '存储', '数据']

const authVisible = ref(false)
const authTarget = ref<ConnectorView | null>(null)
const authForm = ref({ mode: 'apikey', apiKey: '', accountLabel: '', redirectUri: '' })
const oauthUrl = ref('')
const degradedMsg = ref('')
const authResultMsg = ref('')

const canOauth = computed(() => !!authTarget.value?.authorizeUrl)
const canSubmitOauth = computed(() => authForm.value.mode === 'oauth2')

onMounted(loadAll)

async function loadAll() {
  await Promise.all([loadList(), loadStats()])
}

async function loadList() {
  loading.value = true
  try {
    connectors.value = await listConnectors({ category: category.value || undefined, keyword: keyword.value.trim() || undefined })
  } catch (e) {
    Message.error((e as Error).message || '加载连接器失败')
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  try {
    stats.value = await getConnectorStats()
  } catch {
    // 统计失败不影响目录浏览
  }
}

function statusClass(status: string) {
  if (status === '已授权') return 'success'
  if (status === '授权中') return 'primary'
  if (status === '已失效' || status === '已撤销') return 'danger'
  return ''
}

function openAuth(item: ConnectorView) {
  authTarget.value = item
  authForm.value = { mode: item.authType === 'oauth2' && item.authorizeUrl ? 'oauth2' : 'apikey', apiKey: '', accountLabel: '', redirectUri: '' }
  oauthUrl.value = ''
  degradedMsg.value = ''
  authResultMsg.value = ''
  authVisible.value = true
}

async function submitAuth() {
  const target = authTarget.value
  if (!target) return
  if (authForm.value.mode === 'apikey') {
    if (!authForm.value.apiKey.trim()) {
      Message.warning('请填写 API Key')
      return
    }
    busyId.value = target.id
    try {
      const result = await authorizeConnectorApiKey(target.id, {
        apiKey: authForm.value.apiKey.trim(),
        accountLabel: authForm.value.accountLabel.trim() || undefined
      })
      authResultMsg.value = `${result.message}（${result.registeredTools} 个工具：${result.tools.join('、')}）`
      Message.success('授权成功')
      await loadAll()
    } catch (e) {
      Message.error((e as Error).message || '授权失败')
    } finally {
      busyId.value = ''
    }
    return
  }

  // OAuth2：后端返回授权地址；未配置 IdP 时如实降级提示
  busyId.value = target.id
  try {
    const result = await authorizeConnector(target.id, { redirectUri: authForm.value.redirectUri.trim() || undefined })
    if (result.degraded) {
      degradedMsg.value = result.message
      authForm.value.mode = 'apikey'
      return
    }
    oauthUrl.value = result.authorizeUrl
    Message.info('请在新窗口完成授权后，将回调地址中的 code 与 state 提交给回调接口')
  } catch (e) {
    Message.error((e as Error).message || '发起授权失败')
  } finally {
    busyId.value = ''
  }
}

async function onToggle(item: ConnectorView, enabled: boolean) {
  busyId.value = item.id
  try {
    const updated = await toggleConnector(item.id, enabled)
    item.enabled = updated.enabled
    Message.success(enabled ? '已启用，任务可调用该连接器' : '已停用，任务将不再调用该连接器')
    await loadStats()
  } catch (e) {
    Message.error((e as Error).message || '切换失败')
  } finally {
    busyId.value = ''
  }
}

async function onScan(item: ConnectorView) {
  busyId.value = item.id
  try {
    const result = await scanConnector(item.id)
    item.scanResult = result.result
    item.scanDetail = result.detail
    Message.info(`扫描结论：${result.result}`)
    await loadStats()
  } catch (e) {
    Message.error((e as Error).message || '扫描失败')
  } finally {
    busyId.value = ''
  }
}

async function onSubmit(item: ConnectorView) {
  busyId.value = item.id
  try {
    const result = await submitConnector(item.id)
    item.scanResult = result.result
    item.scanDetail = result.detail
    Message.success('已提交上架审核，请在审批中心处理')
  } catch (e) {
    Message.error((e as Error).message || '提交失败')
  } finally {
    busyId.value = ''
  }
}
</script>

<style scoped>
.connector-page { display: flex; flex-direction: column; gap: 16px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; }
.page-head h1 { font-size: 20px; margin: 0; }
.page-head .sub { margin: 4px 0 0; color: var(--color-text-3); font-size: 13px; }
.stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.stat-card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.stat-card .k { color: var(--color-text-3); font-size: 13px; }
.stat-card .v { font-size: 24px; font-weight: 600; margin-top: 6px; }
.stat-card .v small { font-size: 12px; color: var(--color-text-3); margin-left: 4px; font-weight: 400; }
.stat-card .d { color: var(--color-text-3); font-size: 12px; margin-top: 4px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.row { display: flex; align-items: center; }
.gap8 { gap: 8px; }
.mt6 { margin-top: 6px; }
.mt12 { margin-top: 12px; }
.mb12 { margin-bottom: 12px; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: ui-monospace, Menlo, Consolas, monospace; }
.break { word-break: break-all; }
.chip { display: inline-block; padding: 0 8px; height: 20px; line-height: 20px; border-radius: 10px; font-size: 12px; background: var(--color-fill-2); margin-right: 4px; }
.chip.success { background: rgb(var(--green-1)); color: rgb(var(--green-6)); }
.chip.warning { background: rgb(var(--orange-1)); color: rgb(var(--orange-6)); }
.chip.primary { background: rgb(var(--primary-1)); color: rgb(var(--primary-6)); }
.chip.danger { background: rgb(var(--red-1)); color: rgb(var(--red-6)); }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(340px, 1fr)); gap: 12px; }
.card { border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px; display: flex; flex-direction: column; gap: 10px; background: var(--color-bg-1); }
.card-h { display: flex; align-items: flex-start; gap: 10px; }
.logo { width: 36px; height: 36px; border-radius: 8px; background: rgb(var(--primary-1)); color: rgb(var(--primary-6)); display: flex; align-items: center; justify-content: center; font-weight: 600; flex: none; }
.card-title { flex: 1; min-width: 0; }
.card-title .name { font-weight: 600; display: flex; align-items: center; gap: 6px; }
.desc { color: var(--color-text-2); font-size: 13px; line-height: 1.6; min-height: 42px; }
.meta { display: flex; flex-wrap: wrap; gap: 4px; }
.auth-line { display: flex; align-items: center; gap: 6px; padding-top: 8px; border-top: 1px dashed var(--color-border-2); }
.auth-line .arco-switch { margin-left: auto; }
.card-f { display: flex; gap: 8px; flex-wrap: wrap; }
.scan-note { padding-top: 4px; }
</style>
