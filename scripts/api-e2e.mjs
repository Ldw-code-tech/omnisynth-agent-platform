/**
 * 端到端接口冒烟（真实后端，不依赖前端）。
 *
 * 覆盖本轮 P0-P2 新增能力：
 * 注册登录 → 工作流 DSL 校验 → 组件/原子库 → 模型计量 →
 * 治理策略裁决 → 开发者应用/AppKey/体检/账单 → 站内通知。
 *
 * 运行：先启动 omnisynth-server，再执行 `node scripts/api-e2e.mjs`。
 * 可用 BASE_URL 覆盖默认地址（http://localhost:8080）。
 */
const BASE = process.env.BASE_URL || 'http://localhost:8080'
const results = []

async function call(method, path, body, token, extraHeaders = {}) {
  const headers = { 'Content-Type': 'application/json', ...extraHeaders }
  if (token) headers.Authorization = `Bearer ${token}`
  const response = await fetch(`${BASE}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  const text = await response.text()
  let payload = null
  try {
    payload = text ? JSON.parse(text) : null
  } catch {
    payload = text
  }
  if (!response.ok) {
    throw new Error(`${method} ${path} → HTTP ${response.status} ${text.slice(0, 200)}`)
  }
  if (payload && typeof payload === 'object' && 'code' in payload && payload.code !== 0) {
    throw new Error(`${method} ${path} → code=${payload.code} ${payload.message}`)
  }
  return payload?.data
}

async function step(name, fn) {
  try {
    const detail = await fn()
    results.push({ name, ok: true, detail })
  } catch (error) {
    results.push({ name, ok: false, detail: error.message })
  }
}

const suffix = Date.now().toString(36)
const account = `e2e_${suffix}`
const password = 'E2ePassw0rd'
let token = ''

await step('健康检查', async () => {
  const response = await fetch(`${BASE}/actuator/health`)
  if (!response.ok) throw new Error(`health HTTP ${response.status}`)
  return (await response.json()).status
})

await step('开发者自助注册', async () => {
  const data = await call('POST', '/api/v1/auth/register', {
    name: 'E2E 测试开发者',
    account,
    password,
    department: '平台研发部'
  })
  token = data.token
  return `${data.user.account} / ${data.user.role}`
})

await step('密码登录', async () => {
  const data = await call('POST', '/api/v1/auth/login', { account, password })
  token = data.token
  return data.user.name
})

await step('工作流 DSL 校验（非法画布应被拦截）', async () => {
  const data = await call('POST', '/api/v1/workflows/validate', {
    dsl: {
      name: '非法画布',
      version: 'v0.1',
      nodes: [{ id: 'n1', type: 'unknown', label: 'x', x: 0, y: 0, config: {} }],
      edges: []
    }
  }, token)
  if (data.valid) throw new Error('非法节点类型未被拦截')
  return data.errors.join('；')
})

await step('工作流 DSL 校验（合法画布）', async () => {
  const data = await call('POST', '/api/v1/workflows/validate', {
    dsl: {
      name: 'E2E 流程',
      version: 'v0.1',
      nodes: [
        { id: 'n1', type: 'trigger', label: '开始', x: 0, y: 0, config: {} },
        { id: 'n2', type: 'agent', label: '处理', x: 200, y: 0, config: {} },
        { id: 'n3', type: 'output', label: '结束', x: 400, y: 0, config: {} }
      ],
      edges: [
        { id: 'e1', source: 'n1', target: 'n2' },
        { id: 'e2', source: 'n2', target: 'n3' }
      ]
    }
  }, token)
  if (!data.valid) throw new Error(data.errors.join('；'))
  return data.executionOrder.join(' → ')
})

await step('组件中心', async () => {
  const rows = await call('GET', '/api/v1/components', undefined, token)
  if (!rows.length) throw new Error('组件中心为空')
  return `${rows.length} 个组件，首个：${rows[0].name}`
})

await step('原子组件库', async () => {
  const rows = await call('GET', '/api/v1/atoms', undefined, token)
  if (!rows.length) throw new Error('原子库为空')
  return `${rows.length} 个原子组件`
})

await step('模型 Token 计量与成本', async () => {
  const report = await call('GET', '/api/v1/models/cost-report', undefined, token)
  return `模型 ${report.models.length} 个，累计 ${report.totalTokens} tokens，费用 ¥${report.totalCost}`
})

await step('治理策略裁决', async () => {
  const decision = await call('POST', '/api/v1/governance/policies/evaluate', {
    level: '机密', scope: '全员', role: 'user', action: '导出数据'
  }, token)
  return `${decision.allowed ? '放行' : '拒绝'} · ${decision.reason}`
})

await step('开发者应用 + AppKey + 体检 + 账单', async () => {
  const app = await call('POST', '/api/v1/developer/apps', {
    name: `E2E 应用 ${suffix}`,
    description: '端到端冒烟应用',
    endpoint: 'https://example.com/omnisynth/callback',
    environment: '沙箱'
  }, token)
  const created = await call('POST', `/api/v1/developer/apps/${app.id}/keys`, {
    name: 'E2E 密钥',
    callQuota: 1000
  }, token)
  if (!created.secret.includes('.')) throw new Error('密钥格式不正确')
  const scan = await call('POST', `/api/v1/developer/apps/${app.id}/scan`, undefined, token)
  const billing = await call('GET', `/api/v1/developer/apps/${app.id}/billing`, undefined, token)
  await call('DELETE', `/api/v1/developer/apps/${app.id}`, undefined, token)
  return `体检 ${scan.score} 分，账期 ${billing.period}，金额 ¥${billing.amount}`
})

await step('AppKey 校验', async () => {
  const app = await call('POST', '/api/v1/developer/apps', {
    name: `E2E 校验应用 ${suffix}`, environment: '沙箱'
  }, token)
  const created = await call('POST', `/api/v1/developer/apps/${app.id}/keys`, {}, token)
  const verified = await call('POST', '/api/v1/developer/verify', { appKey: created.secret }, token)
  await call('DELETE', `/api/v1/developer/apps/${app.id}`, undefined, token)
  if (!verified) throw new Error('AppKey 校验失败')
  return '校验通过'
})

await step('站内通知', async () => {
  const rows = await call('GET', '/api/v1/notifications', undefined, token)
  return `${rows.length} 条通知`
})

await step('审批分页', async () => {
  const page = await call('GET', '/api/v1/approvals/page?scope=mine&page=1&size=5', undefined, token)
  return `第 ${page.page} 页，共 ${page.total} 条`
})

const failed = results.filter(item => !item.ok)
console.log('\n========== E2E 结果 ==========')
for (const item of results) {
  console.log(`${item.ok ? 'PASS' : 'FAIL'}  ${item.name}  ${item.detail}`)
}
console.log(`\n合计 ${results.length} 项，通过 ${results.length - failed.length} 项，失败 ${failed.length} 项`)
process.exit(failed.length ? 1 : 0)
