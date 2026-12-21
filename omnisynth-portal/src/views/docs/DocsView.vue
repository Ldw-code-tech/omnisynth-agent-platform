<template>
  <div class="docs-page">
    <div class="page-head">
      <div>
        <h1>文档中心</h1>
        <p class="desc">接入文档、服务协议与合规材料统一归集，随平台版本持续更新。</p>
      </div>
      <div class="acts">
        <span class="chip primary">{{ DOCS.length }} 份文档</span>
        <a-button v-if="specAvailable" size="small" :loading="specLoading" @click="downloadSpec">
          <template #icon><icon-download /></template>下载 OpenAPI 规范
        </a-button>
      </div>
    </div>

    <div class="docs-layout">
      <!-- 左侧目录：按接入与开发、服务与合规分组 -->
      <aside class="panel doc-nav">
        <div v-for="g in docGroups" :key="g.title" class="nav-group">
          <div class="nav-group-t">{{ g.title }}</div>
          <a
            v-for="d in g.docs"
            :key="d.id"
            class="nav-item"
            :class="{ on: current.id === d.id }"
            @click="open(d.id)"
          >
            <component :is="d.icon" :size="15" />
            <span>{{ d.title }}</span>
          </a>
        </div>
      </aside>

      <!-- 右侧正文：按所选文档渲染章节、列表与代码示例 -->
      <article class="panel doc-article">
        <div class="doc-head">
          <span class="doc-cat">{{ current.category }}</span>
          <h2>{{ current.title }}</h2>
          <p class="doc-sum">{{ current.summary }}</p>
          <div class="doc-meta">
            <span>更新日期：{{ current.updated }}</span>
            <span>适用版本：平台 1.0</span>
          </div>
        </div>

        <div class="doc-body">
          <section v-for="(s, i) in current.sections" :key="s.h" class="doc-sec">
            <h3><span class="no">{{ String(i + 1).padStart(2, '0') }}</span>{{ s.h }}</h3>
            <p v-for="(t, ti) in s.p || []" :key="`p${ti}`">{{ t }}</p>
            <ul v-if="s.list">
              <li v-for="(li, li2) in s.list" :key="`l${li2}`">{{ li }}</li>
            </ul>
            <div v-if="s.code" class="code-block">
              <div class="code-bar"><span>{{ s.code.lang }}</span></div>
              <pre><code>{{ s.code.text }}</code></pre>
            </div>
          </section>
        </div>

        <div class="doc-foot">
          <span>文档内容随产品迭代更新，正式商务约定以双方签署的合同为准。</span>
          <a-button size="small" @click="copyLink">
            <template #icon><icon-link /></template>复制文档链接
          </a-button>
        </div>
      </article>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 文档中心
 * - 统一承载门户页脚中的文档类入口：API 接入、镜像与工具链、服务等级协议、
 *   数据安全承诺、服务条款、发票与合同流程；
 * - 文档内容为平台一侧的静态口径，后续可替换为后端文档接口；
 * - 路由 /docs/:doc 控制当前文档，未知编号回退到第一篇。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconBook, IconCode, IconCommand, IconDownload, IconFile, IconLink, IconSafe
} from '@arco-design/web-vue/es/icon'
import { apiUrl, authHeaders } from '@/api/http'

interface DocSection {
  h: string
  p?: string[]
  list?: string[]
  code?: { lang: string; text: string }
}

interface DocItem {
  id: string
  title: string
  category: string
  summary: string
  updated: string
  icon: object
  sections: DocSection[]
}

const DOCS: DocItem[] = [
  {
    id: 'api',
    title: 'API 接入文档',
    category: '接入与开发',
    summary: '平台开放接口统一由 API 网关承接，支持智能体调用、工作流触发与运行结果查询。',
    updated: '2026-12-01',
    icon: IconCode,
    sections: [
      {
        h: '接入准备',
        p: ['所有开放接口以 /api/v1 为前缀，请求与响应均为 UTF-8 编码的 JSON。调用前请先在控制台完成应用创建与凭证获取。'],
        list: [
          '接口地址：https://<平台域名>/api/v1',
          '请求头：Content-Type: application/json',
          '时间格式：ISO 8601，时区 Asia/Shanghai',
          '租户标识：登录后由服务端绑定，无需在请求头重复传递'
        ]
      },
      {
        h: '身份认证',
        p: ['使用账号密码换取 JWT，后续请求在 Authorization 头中携带 Bearer Token。Token 默认有效期 12 小时，过期后需重新获取。'],
        code: {
          lang: 'bash',
          text: `curl -X POST https://<平台域名>/api/v1/auth/login \\
  -H "Content-Type: application/json" \\
  -d '{"account":"your-account","password":"your-password"}'`
        }
      },
      {
        h: '核心接口',
        list: [
          'GET /api/v1/agents：获取智能体目录、分类与状态',
          'POST /api/v1/agents/{id}/run：调用指定智能体并返回运行结果',
          'GET /api/v1/workflows：获取当前账号可见的工作流列表',
          'POST /api/v1/workflows/{id}/run：触发工作流执行',
          'GET /api/v1/runs/{runId}：查询运行状态、节点结果与输出',
          'GET /api/v1/knowledge/bases：获取已授权知识库列表'
        ]
      },
      {
        h: '调用示例',
        p: ['以下示例调用一个已上线的检索问答型智能体，inputs 字段需与智能体输入定义保持一致。'],
        code: {
          lang: 'bash',
          text: `curl -X POST https://<平台域名>/api/v1/agents/agent-001/run \\
  -H "Content-Type: application/json" \\
  -H "Authorization: Bearer <access-token>" \\
  -d '{
    "inputs": { "question": "差旅报销的标准是什么？" },
    "sessionId": "demo-session-001"
  }'`
        }
      },
      {
        h: '错误码',
        list: [
          '200 成功：请求已正常处理',
          '400 参数校验失败：请检查必填字段与数据类型',
          '401 未认证：Token 缺失、无效或已过期',
          '403 无权限：当前账号无该资源访问权限',
          '404 资源不存在：智能体、工作流或运行记录不存在',
          '429 请求超限：触发限流，请退避后重试',
          '500 服务内部错误：请携带 requestId 联系平台支持'
        ]
      },
      {
        h: '限流与重试',
        p: [
          '默认单租户 20 QPS，突发流量按令牌桶平滑处理。收到 429 时建议采用指数退避重试（1s、2s、4s），最多重试 3 次。',
          '写操作接口支持幂等键 Idempotency-Key，重复提交同一键时服务端返回首次结果，避免重复执行。'
        ]
      }
    ]
  },
  {
    id: 'toolchain',
    title: '镜像与工具链',
    category: '接入与开发',
    summary: '平台提供的运行镜像基线、私有镜像仓库与构建发布工具链说明。',
    updated: '2026-11-26',
    icon: IconCommand,
    sections: [
      {
        h: '运行环境',
        list: [
          '镜像基线：openjdk 21、node 22、python 3.12',
          '支持架构：linux/amd64、linux/arm64',
          '依赖管理：Maven 3.9、pnpm 9、uv',
          '基础镜像由平台统一维护，内置时区 Asia/Shanghai 与常用证书'
        ]
      },
      {
        h: '镜像仓库',
        p: ['平台镜像统一推送至私有仓库，命名规则为 registry.omnisynth.local/{租户}/{应用}:{版本}，仅允许推送与拉取，不允许匿名访问。'],
        code: {
          lang: 'bash',
          text: `docker login registry.omnisynth.local
docker build -t registry.omnisynth.local/demo/agent-api:1.0.0 .
docker push registry.omnisynth.local/demo/agent-api:1.0.0`
        }
      },
      {
        h: '工具链清单',
        list: [
          '代码托管：平台内置 Git 仓库，支持与外部仓库镜像同步',
          '持续集成：提交代码自动触发构建、单测与制品归档',
          '镜像扫描：基于 Trivy 的高危漏洞与许可证扫描',
          '发布编排：控制台提交发布单，经治理审批后灰度上线',
          '回滚机制：保留最近 10 个制品版本，支持一键回滚'
        ]
      },
      {
        h: '构建与发布',
        list: [
          '第一步：提交代码并推送至指定分支，触发流水线',
          '第二步：流水线执行依赖安装、单元测试与镜像构建',
          '第三步：镜像扫描通过后推送至私有仓库',
          '第四步：在控制台创建发布单，选择版本与灰度比例',
          '第五步：治理中心审批通过后自动发布，并记录审计日志'
        ]
      },
      {
        h: '常见问题',
        list: [
          '构建超时：单次构建上限 30 分钟，建议开启依赖缓存',
          '镜像过大：使用多阶段构建，仅保留运行时依赖',
          '扫描不通过：修复高危漏洞或提交例外说明后重新扫描',
          '依赖拉取失败：检查网络代理与私有源配置是否正确'
        ]
      }
    ]
  },
  {
    id: 'sla',
    title: '服务等级协议',
    category: '服务与合规',
    summary: '平台标准服务的可用性承诺、故障响应时效与服务补偿规则。',
    updated: '2026-11-30',
    icon: IconSafe,
    sections: [
      {
        h: '服务范围',
        p: ['本协议适用于平台以 SaaS 方式提供的智能体研发、编排、运行与治理能力，不含客户自有系统、第三方模型服务及不可抗力导致的不可用。'],
      },
      {
        h: '可用性承诺',
        p: [
          '平台核心服务月度可用性不低于 99.9%。可用性 =（当月总分钟数 - 不可用分钟数）/ 当月总分钟数 × 100%。',
          '计划内维护提前 3 个工作日通知，单次维护窗口不超过 4 小时，维护期间不计入不可用时长。'
        ]
      },
      {
        h: '故障响应时效',
        list: [
          'P1 严重故障：15 分钟内响应，2 小时内恢复或提供规避方案',
          'P2 重要故障：30 分钟内响应，8 小时内恢复',
          'P3 一般问题：2 小时内响应，3 个工作日内给出处理方案',
          'P4 咨询建议：1 个工作日内响应，5 个工作日内答复'
        ]
      },
      {
        h: '服务补偿',
        p: [
          '月度可用性低于 99.9% 且不低于 99.0%：补偿当月服务费的 10%；',
          '月度可用性低于 99.0% 且不低于 95.0%：补偿当月服务费的 25%；',
          '月度可用性低于 95.0%：补偿当月服务费的 50%。'
        ],
        list: [
          '补偿以服务代金券形式发放，不可折现或转让',
          '客户需在故障发生后 15 个工作日内提交补偿申请',
          '同一故障不重复补偿，补偿总额不超过当月服务费'
        ]
      },
      {
        h: '免责情形',
        list: [
          '客户自有网络、设备或配置错误导致的不可用',
          '客户未按文档使用服务或自行修改运行环境',
          '第三方模型、外部接口或公共云基础设施故障',
          '不可抗力及法律法规、监管要求导致的暂停'
        ]
      },
      {
        h: '协议变更',
        p: ['平台有权根据产品演进调整本协议，变更前至少提前 30 天在文档中心公告。客户继续使用服务即视为接受变更后的协议。']
      }
    ]
  },
  {
    id: 'security',
    title: '数据安全承诺',
    category: '服务与合规',
    summary: '平台在数据分类分级、加密存储、访问控制与安全事件响应方面的承诺。',
    updated: '2026-11-30',
    icon: IconSafe,
    sections: [
      {
        h: '数据分类分级',
        list: [
          '公开数据：可对外发布的平台文档与公告',
          '内部数据：租户配置、智能体编排与运行统计',
          '敏感数据：业务输入输出、知识库原文与调用日志',
          '核心数据：账号凭证、密钥与审计记录，按最高等级保护'
        ]
      },
      {
        h: '传输与存储加密',
        p: [
          '所有外部访问强制 HTTPS，传输层采用 TLS 1.2 及以上，推荐 TLS 1.3。',
          '敏感数据落库前使用 AES-256 加密，密钥由平台密钥管理服务统一托管并定期轮换；密钥与业务数据分离存储。'
        ]
      },
      {
        h: '访问控制与审计',
        p: [
          '平台采用 RBAC 权限模型与租户级数据隔离，任何跨租户访问均被默认拒绝。',
          '管理动作、数据导出与密钥操作全量记录审计日志，日志留存不少于 180 天，支持按租户与操作人检索。'
        ]
      },
      {
        h: '数据留存与删除',
        p: [
          '运行记录与调用日志默认留存 180 天，客户可按租户策略缩短留存周期。',
          '租户注销后，平台在 30 天内完成业务数据删除，法律法规要求留存的审计记录除外。'
        ]
      },
      {
        h: '模型与第三方服务',
        p: [
          '平台不会将客户业务数据用于公共模型训练。调用第三方模型前，平台会在控制台披露数据出境与处理范围。',
          'MCP 工具调用遵循最小权限原则，密钥以引用方式注入，不在日志中输出明文。'
        ]
      },
      {
        h: '安全事件响应',
        p: [
          '安全事件发生后 1 小时内启动应急响应，24 小时内向受影响客户通报事件范围、影响与处置进展。',
          '重大事件处置完成后 10 个工作日内提供复盘报告，并落实整改措施。'
        ]
      },
      {
        h: '合规资质',
        p: ['平台已按网络安全等级保护三级要求完成建设与自查，等保三级测评正在推进中；测评报告出具后将在文档中心补充披露。']
      }
    ]
  },
  {
    id: 'terms',
    title: '服务条款',
    category: '服务与合规',
    summary: '平台服务的通用使用条款，涵盖账号规范、知识产权、费用与争议解决。',
    updated: '2026-11-30',
    icon: IconFile,
    sections: [
      {
        h: '服务内容',
        p: ['平台向客户提供智能体研发、工作流编排、知识库管理、MCP 工具接入、治理与运营等能力，具体服务范围以订购页面或双方合同为准。']
      },
      {
        h: '账号与使用规范',
        list: [
          '客户应妥善保管账号凭证，因保管不善造成的损失由客户自行承担',
          '账号仅限授权人员在授权范围内使用，不得转借、出租或出售',
          '不得利用平台从事违法活动、攻击他人系统或生成违法违规内容',
          '发现账号异常应立即修改密码并通知平台'
        ]
      },
      {
        h: '知识产权',
        p: [
          '平台软件、文档与商标归平台所有；客户上传的数据与业务内容归客户所有。',
          '客户授予平台为提供服务所必需的有限处理权限，平台不超范围使用客户数据。'
        ]
      },
      {
        h: '费用与支付',
        list: [
          '服务费用按订购套餐或实际用量结算，具体以订单与账单为准',
          '客户应在约定账期内完成付款，逾期可能影响服务正常使用',
          '价格调整提前 30 天通知，已生效的订单在服务期内不受影响'
        ]
      },
      {
        h: '服务变更、中止与终止',
        list: [
          '客户可提前 30 天申请终止服务，已产生费用不予退还另有约定除外',
          '客户严重违约且未在 15 天内整改的，平台有权中止或终止服务',
          '服务终止后，平台按数据留存策略处理客户数据'
        ]
      },
      {
        h: '违约责任',
        p: ['任何一方违反本条款造成对方损失的，应承担相应赔偿责任；平台对间接损失、预期利益损失的赔偿责任以法律允许范围为限。']
      },
      {
        h: '争议解决',
        p: ['本条款适用中华人民共和国法律。双方应先友好协商，协商不成的，提交平台所在地有管辖权的人民法院解决。']
      }
    ]
  },
  {
    id: 'invoice',
    title: '发票与合同流程',
    category: '服务与合规',
    summary: '合同签署、付款、开票与退换票的办理流程与时限说明。',
    updated: '2026-11-28',
    icon: IconBook,
    sections: [
      {
        h: '合同签署',
        list: [
          '标准合同：控制台在线确认订单后自动生成，支持电子签章',
          '定制合同：由客户成功经理提供模板，双方确认条款后签署',
          '纸质合同：如需用印原件，平台在收到双方盖章件后 3 个工作日内寄回'
        ]
      },
      {
        h: '付款方式',
        list: [
          '对公转账：收款账户以合同或账单载明为准',
          '在线支付：支持企业网银与主流对公支付渠道',
          '账期付款：仅对已开通账期的客户开放，账期以合同约定为准',
          '付款备注：请填写合同编号或订单号，便于财务核销'
        ]
      },
      {
        h: '发票类型',
        list: [
          '增值税专用发票：信息技术服务，税率以国家现行规定为准',
          '增值税普通发票：适用于无需抵扣的客户',
          '电子发票：默认开具电子发票，发送至客户预留邮箱',
          '纸质发票：如需纸质专票，请在申请时注明并填写邮寄地址'
        ]
      },
      {
        h: '开票流程',
        list: [
          '第一步：在控制台提交开票申请，填写合同编号、开票信息与收票邮箱',
          '第二步：平台财务审核，确认到款与合同信息一致',
          '第三步：审核通过后 1-2 个工作日内开具并发送电子发票',
          '第四步：客户收票核验，如有问题在 30 天内申请重开'
        ]
      },
      {
        h: '退票与重开',
        p: ['发票信息填写错误或发生退款时，可申请退票重开。客户需提供原发票及情况说明，平台在 3 个工作日内完成红冲并重新开具。']
      },
      {
        h: '办理时限',
        list: [
          '合同审核：1-3 个工作日',
          '开票处理：1-2 个工作日',
          '纸质发票寄出：开票后 2 个工作日内',
          '退票重开：资料齐全后 3 个工作日内'
        ]
      }
    ]
  },
  {
    id: 'channel',
    title: '渠道接入文档',
    category: '接入与开发',
    summary: '把智能体以悬浮挂件、内嵌面板或 API 方式发布到官网、公众号菜单与第三方系统。',
    updated: '2026-12-18',
    icon: IconLink,
    sections: [
      {
        h: '渠道类型',
        list: [
          '内嵌面板（embed）：iframe 嵌入页面指定位置，随页面滚动，适合产品介绍页、帮助中心',
          '悬浮挂件（widget）：JS SDK 在右下角生成悬浮按钮与对话框，改造成本最低',
          '接口对接：直接调用渠道问答接口，由业务侧自行实现对话界面'
        ]
      },
      {
        h: '创建渠道',
        p: ['在「开发者平台 → 发布渠道」中选择已创建的应用与要发布的智能体，填写渠道名称、主题色与欢迎语。渠道鉴权复用所属应用的 AppKey，不额外签发密钥。'],
        list: [
          '渠道状态为「启用」时才允许外部调用，停用后嵌入面板会提示渠道已下线',
          '渠道必须绑定智能体，未绑定时问答接口返回 400',
          '调用量按渠道维度累计，并计入所属应用的计量账单'
        ]
      },
      {
        h: '域名白名单',
        p: ['为避免 AppKey 被第三方站点盗用，可在渠道中配置允许嵌入的域名。请求会按 Origin（缺失时取 Referer）校验来源主机。'],
        list: [
          '留空表示不限制来源，仅建议在内部系统或联调阶段使用',
          '填写 example.com 时同时放行其子域 a.example.com，不放行 example.com.evil.com',
          '只填写域名，不要带协议、路径与端口，例如 example.com 而不是 https://example.com/page'
        ]
      },
      {
        h: '内嵌面板',
        p: ['把渠道详情中的 iframe 代码粘贴到目标页面，面板宽度自适应父容器，高度固定 640px。'],
        code: {
          lang: 'html',
          text: `[iframe] src="https://[平台域名]/embed/[渠道ID]?appKey=[AppKey]"
        width="100%" height="640" style="border:0"
        sandbox="allow-scripts allow-same-origin allow-forms"
        allow="clipboard-write" [/iframe]`
        }
      },
      {
        h: '悬浮挂件',
        p: ['在页面底部引入 SDK 脚本，data-channel 与 data-appkey 为必填项，其余可选。挂件默认 380×560，支持脚本加载后调用全局对象控制开合。'],
        code: {
          lang: 'html',
          text: `[script] src="https://[平台域名]/sdk/omnisynth-embed.js"
        data-channel="[渠道ID]" data-appkey="[AppKey]"
        data-title="在线助手" data-color="#165DFF" data-mode="widget" defer [/script]

[script]
  // 需要时主动打开或关闭面板
  window.OmniSynthEmbed?.open()
  window.OmniSynthEmbed?.close()
[/script]`
        }
      },
      {
        h: '渠道问答接口',
        p: ['匿名接口，使用渠道所属应用的 AppKey 鉴权。每次调用按实际消耗的 Token 计入应用计量。'],
        code: {
          lang: 'bash',
          text: `# 读取渠道配置（标题、主题色、欢迎语、是否必须携带 AppKey）
curl https://[平台域名]/api/v1/public/channel/[渠道ID]/config

# 对话问答
curl -X POST https://[平台域名]/api/v1/public/channel/[渠道ID]/ask \\
  -H "Content-Type: application/json" \\
  -H "Origin: https://www.example.com" \\
  -d '{"appKey":"[AppKey]","question":"产品支持私有化部署吗？"}'`
        }
      },
      {
        h: '常见问题',
        list: [
          '403 来源不在白名单：核对 Origin 与白名单域名，注意不要填写协议与端口',
          '403 AppKey 与渠道不匹配：渠道只能使用其所属应用创建的 AppKey',
          '404 渠道不存在：确认渠道未删除，且字段取的是渠道 ID 而非应用 ID',
          '面板空白：目标站点若设置了 Content-Security-Policy frame-src，需把平台域名加入白名单'
        ]
      }
    ]
  },
  {
    id: 'openapi',
    title: 'OpenAPI 规范',
    category: '接入与开发',
    summary: '平台对外接口的机器可读规范，覆盖认证、对话、任务、文件与调度五类能力，可直接导入 Postman、Apifox 或生成 SDK。',
    updated: '2026-12-21',
    icon: IconFile,
    sections: [
      {
        h: '获取方式',
        p: ['规范以 OpenAPI 3.0.3 描述，由平台后端按对外可用口径维护，与实现同源；页面右上角「下载 OpenAPI 规范」等同于直接调用下列接口。'],
        code: {
          lang: 'bash',
          text: `curl https://[平台域名]/api/v1/openapi/spec -o omnisynth-openapi.json`
        }
      },
      {
        h: '覆盖范围',
        list: [
          '认证：账号密码登录换取 JWT，后续请求携带 Authorization: Bearer <token>',
          '对话：会话创建与列表、发送消息、SSE 流式对话',
          '任务：任务创建与列表、启动执行、产物查询',
          '文件：默认工作空间、目录浏览、多文件上传（multipart 字段名 files）',
          '调度：调度清单、按 cron 或固定间隔设置触发'
        ]
      },
      {
        h: '导入第三方工具',
        list: [
          'Postman：Import → 选择下载的 JSON 文件，服务器地址自动带入',
          'Apifox：项目设置 → 导入数据 → OpenAPI/Swagger，选择 3.0 格式',
          '代码生成：openapi-generator-cli generate -i omnisynth-openapi.json -g typescript-fetch -o ./sdk'
        ]
      },
      {
        h: '响应包络',
        p: ['除渠道嵌入等匿名接口外，平台统一使用同一响应包络，业务数据在 data 字段中；code 为 0 表示成功。'],
        code: {
          lang: 'json',
          text: `{
  "code": 0,
  "message": "ok",
  "data": { }
}`
        }
      },
      {
        h: '维护约定',
        list: [
          '规范只描述对外可用接口，内部管理接口不纳入，避免暴露后台路径',
          '新增对外接口时同步更新规范与本文档，两侧口径一致',
          '规范随平台版本号一同递增，页面展示版本即当前实例版本'
        ]
      }
    ]
  },
  {
    id: 'sdk',
    title: 'JS SDK 接入',
    category: '接入与开发',
    summary: '一行 script 把智能体对话挂到任意网页：悬浮挂件与内嵌面板两种形态，鉴权复用所属应用 AppKey。',
    updated: '2026-12-21',
    icon: IconLink,
    sections: [
      {
        h: '引入脚本',
        p: ['在页面底部引入 SDK，data-channel 必填，其余为可选外观参数。脚本异步加载，不阻塞页面渲染。'],
        code: {
          lang: 'html',
          text: `[script] src="https://[平台域名]/sdk/omnisynth-embed.js"
        data-channel="[渠道ID]"
        data-appkey="[AppKey]"
        data-title="在线助手"
        data-color="#165DFF"
        data-mode="widget"
        defer [/script]`
        }
      },
      {
        h: '形态选择',
        list: [
          'widget：右下角悬浮按钮 + 弹出对话框，适合官网、帮助中心，改造成本最低',
          'embed：直接在指定位置插入 iframe 面板，适合产品页内嵌说明区',
          '两种形态共用同一渠道配置，主题色、标题与欢迎语在渠道页维护'
        ]
      },
      {
        h: '运行时控制',
        p: ['脚本加载完成后可通过全局对象主动控制面板显隐，用于「联系我们」按钮等场景。'],
        code: {
          lang: 'javascript',
          text: `window.OmniSynthEmbed?.open()
window.OmniSynthEmbed?.close()
window.OmniSynthEmbed?.toggle()`
        }
      },
      {
        h: '鉴权与安全',
        list: [
          'AppKey 来自渠道所属应用，渠道不额外签发密钥',
          '务必在渠道中配置域名白名单，否则 AppKey 可能被第三方站点盗用',
          '浏览器按 Origin 上报来源，服务端非白名单域名直接 403',
          'AppKey 会在页面源码中可见，请勿在渠道中绑定高权限应用'
        ]
      },
      {
        h: '常见问题',
        list: [
          '面板不显示：检查 data-channel 是否为渠道 ID，以及渠道状态是否为启用',
          '403 来源不在白名单：白名单只填域名，不要带协议、路径与端口',
          '样式冲突：SDK 使用 Shadow DOM 隔离，若宿主全局设置了 transform 会影响 fixed 定位',
          '对话无响应：确认渠道已绑定智能体，且应用下存在启用状态的 AppKey'
        ]
      }
    ]
  }
]

const DOC_GROUPS = [
  { title: '接入与开发', ids: ['api', 'openapi', 'sdk', 'channel', 'toolchain'] },
  { title: '服务与合规', ids: ['sla', 'security', 'terms', 'invoice'] }
]

const route = useRoute()
const router = useRouter()

const docGroups = computed(() =>
  DOC_GROUPS.map(g => ({ title: g.title, docs: DOCS.filter(d => g.ids.includes(d.id)) }))
)
const current = computed<DocItem>(() => DOCS.find(d => d.id === route.params.doc) ?? DOCS[0]!)

/** 切换文档并回到正文顶部，避免长文档切换后停留在中部 */
function open(id: string) {
  if (current.value.id === id) return
  router.push(`/docs/${id}`)
  const scroller = document.querySelector('.app-content') as HTMLElement | null
  scroller?.scrollTo({ top: 0, behavior: 'smooth' })
}

async function copyLink() {
  try {
    await navigator.clipboard.writeText(`${location.origin}/docs/${current.value.id}`)
    Message.success('文档链接已复制')
  } catch {
    Message.warning('复制失败，请从浏览器地址栏复制')
  }
}

/** 探测规范接口是否可用：未部署该版本时按钮不出现，避免点击报错 */
const specAvailable = ref(false)
const specLoading = ref(false)

onMounted(async () => {
  try {
    const res = await fetch(apiUrl('/v1/openapi/spec'), {
      headers: authHeaders({ Accept: 'application/json' })
    })
    specAvailable.value = res.ok
  } catch {
    specAvailable.value = false
  }
})

/** 下载规范：直接保存后端返回的 OpenAPI 文档，保证与实现同源 */
async function downloadSpec() {
  specLoading.value = true
  try {
    const res = await fetch(apiUrl('/v1/openapi/spec'), {
      headers: authHeaders({ Accept: 'application/json' })
    })
    if (!res.ok) throw new Error(`HTTP ${res.status}`)
    const body = await res.json()
    const spec = body?.data ?? body
    const blob = new Blob([JSON.stringify(spec, null, 2)], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = 'omnisynth-openapi.json'
    a.click()
    URL.revokeObjectURL(url)
    Message.success('规范已下载')
  } catch (e) {
    Message.error(`下载失败：${(e as Error).message}`)
  } finally {
    specLoading.value = false
  }
}
</script>

<style scoped>
.docs-layout {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

/* 左侧目录：随内容区滚动吸顶，文档较多时自身滚动 */
.doc-nav {
  padding: 10px;
  position: sticky;
  top: 0;
  max-height: calc(100vh - 120px);
  overflow-y: auto;
}
.nav-group + .nav-group {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--line-2);
}
.nav-group-t {
  padding: 0 10px 8px;
  font-size: 11px;
  letter-spacing: 1px;
  color: var(--ink-3);
  text-transform: uppercase;
}
.nav-item {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 38px;
  padding: 0 10px;
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.18s ease, color 0.18s ease;
}
.nav-item:hover {
  background: var(--fill-1);
  color: var(--ink-1);
}
.nav-item.on {
  background: var(--brand-bg);
  color: var(--brand);
  font-weight: 500;
}

/* 正文区 */
.doc-article {
  padding: 28px 34px 22px;
  min-height: 520px;
}
.doc-cat {
  display: inline-flex;
  align-items: center;
  padding: 1px 9px;
  border-radius: 20px;
  background: var(--brand-bg);
  color: var(--brand);
  font-size: 11.5px;
  line-height: 20px;
}
.doc-head h2 {
  margin: 12px 0 8px;
  font-size: 24px;
  font-weight: 600;
  letter-spacing: 0.3px;
}
.doc-sum {
  color: var(--ink-3);
  font-size: 13px;
  line-height: 1.8;
  max-width: 760px;
}
.doc-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  margin-top: 14px;
  padding-bottom: 18px;
  border-bottom: 1px solid var(--line-2);
  color: var(--ink-3);
  font-size: 12px;
}

.doc-body {
  padding-top: 6px;
}
.doc-sec {
  padding: 16px 0 4px;
}
.doc-sec h3 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 0 10px;
  font-size: 15.5px;
  font-weight: 600;
  color: var(--ink-1);
}
.doc-sec .no {
  color: var(--brand);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.doc-sec p {
  margin: 0 0 9px;
  color: var(--ink-2);
  font-size: 13px;
  line-height: 1.9;
}
.doc-sec ul {
  margin: 4px 0 8px;
  padding-left: 18px;
  color: var(--ink-2);
  font-size: 13px;
  line-height: 1.9;
}
.doc-sec li + li {
  margin-top: 4px;
}

/* 代码块：深色底，与门户页脚保持同一色系 */
.code-block {
  margin: 10px 0 14px;
  border-radius: 10px;
  overflow: hidden;
  background: #0b1020;
  border: 1px solid rgba(255, 255, 255, 0.06);
}
.code-bar {
  padding: 6px 14px;
  font-size: 11px;
  letter-spacing: 0.6px;
  color: #7d8aa3;
  background: rgba(255, 255, 255, 0.04);
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}
.code-block pre {
  margin: 0;
  padding: 14px 16px;
  overflow-x: auto;
}
.code-block code {
  font-family: 'Cascadia Code', 'JetBrains Mono', Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.7;
  color: #d6deeb;
  white-space: pre;
}

.doc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-top: 22px;
  padding-top: 16px;
  border-top: 1px solid var(--line-2);
  color: var(--ink-3);
  font-size: 12px;
}

@media (max-width: 1080px) {
  .docs-layout {
    grid-template-columns: 1fr;
  }
  .doc-nav {
    position: static;
    max-height: none;
  }
  .doc-article {
    padding: 22px 20px;
  }
}
</style>
