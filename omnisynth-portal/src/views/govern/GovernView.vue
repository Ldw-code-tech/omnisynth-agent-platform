<template>
  <div class="govern">
    <div class="page-head">
      <div>
        <h1>治理中心</h1>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <!-- 治理指标：全部来自后端 /governance/stats -->
    <div class="stats five">
      <div v-for="m in statCards" :key="m.label" class="stat-card">
        <div class="k">
          {{ m.label }}
          <div class="stat-icon" :style="{ background: m.bg, color: m.color }">
            <component :is="m.icon" />
          </div>
        </div>
        <div class="v">{{ m.value }}<small>{{ m.suffix }}</small></div>
        <div class="d" :class="{ danger: m.danger }">{{ m.desc }}</div>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="rounded" class="govern-tabs">
      <!-- ================= 数据分级策略 ================= -->
      <a-tab-pane key="policies" title="分级策略">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>数据分级策略</b>
              <span class="chip">{{ policies.length }} 条</span>
              <span class="chip success">{{ enabledPolicies }} 条生效</span>
            </div>
            <a-button type="primary" @click="openPolicyCreate">
              <template #icon><icon-plus /></template>新增策略
            </a-button>
          </div>

          <a-table :data="policies" :pagination="false" row-key="id" :loading="loading">
            <template #columns>
              <a-table-column title="策略" :width="300">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted">{{ record.rule || '未填写规则' }}</div>
                </template>
              </a-table-column>
              <a-table-column title="数据级别" :width="110">
                <template #cell="{ record }">
                  <span class="chip" :class="levelClass(record.level)">{{ record.level }}</span>
                </template>
              </a-table-column>
              <a-table-column title="适用范围" :width="130">
                <template #cell="{ record }">{{ record.scope || '未指定' }}</template>
              </a-table-column>
              <a-table-column title="状态" :width="140">
                <template #cell="{ record }">
                  <a-switch :model-value="record.enabled" size="small" @change="togglePolicy(record)" />
                  <span class="small muted" style="margin-left: 8px">{{ record.enabled ? '生效' : '停用' }}</span>
                </template>
              </a-table-column>
              <a-table-column title="创建时间" data-index="createdAt" :width="170" />
              <a-table-column title="操作" :width="90">
                <template #cell="{ record }">
                  <a-button size="mini" @click="openPolicyEdit(record)">编辑</a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
          <div v-if="!policies.length" class="empty-box">暂无分级策略，点击「新增策略」建立数据分级规则</div>
        </div>

        <!-- 策略裁决模拟：验证某场景是否被策略拦截，配置 OPA 时走远程裁决 -->
        <div class="panel mt16">
          <div class="panel-h">
            <b>策略裁决模拟</b>
            <span class="small muted">输入数据级别、范围与角色，验证策略是否放行</span>
          </div>
          <div class="panel-b sim-row">
            <a-select v-model="simLevel" style="width: 120px">
              <a-option v-for="l in LEVELS" :key="l" :value="l">{{ l }}</a-option>
            </a-select>
            <a-select v-model="simScope" style="width: 140px">
              <a-option v-for="s in SCOPES" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
            <a-select v-model="simRole" style="width: 150px">
              <a-option value="user">普通用户</a-option>
              <a-option value="developer">开发者</a-option>
              <a-option value="operator">运营</a-option>
              <a-option value="auditor">审计</a-option>
              <a-option value="admin">管理员</a-option>
            </a-select>
            <a-input v-model="simAction" placeholder="动作，如 调用模型 / 导出数据" style="width: 200px" />
            <a-button type="primary" :loading="simLoading" @click="runDecision">执行裁决</a-button>
          </div>
          <div v-if="decision" class="panel-b">
            <a-alert :type="decision.allowed ? 'success' : 'error'">
              <template #title>
                {{ decision.allowed ? '放行' : '拒绝' }} · {{ decision.reason }}
                <span v-if="decision.policyName" class="small">（命中策略：{{ decision.policyName }}）</span>
                <span class="small muted"> · {{ decision.remote ? '远程 OPA' : '内置引擎' }}</span>
              </template>
            </a-alert>
          </div>
        </div>
      </a-tab-pane>

      <!-- ================= 敏感词库 ================= -->
      <a-tab-pane key="words" title="敏感词库">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>敏感词与处置动作</b>
              <span class="chip">{{ words.length }} 条</span>
              <span class="chip success">{{ enabledWords }} 条启用</span>
            </div>
            <div class="row gap8">
              <a-button @click="openCheck">
                <template #icon><icon-safe /></template>文本检测
              </a-button>
              <a-button type="primary" @click="openWordCreate">
                <template #icon><icon-plus /></template>新增词条
              </a-button>
            </div>
          </div>

          <div class="panel-b tight filter-bar">
            <a-input v-model="wordKeyword" placeholder="搜索词条" allow-clear style="width: 200px">
              <template #prefix><icon-search /></template>
            </a-input>
            <a-select v-model="wordCategory" placeholder="全部分类" allow-clear style="width: 150px">
              <a-option v-for="c in wordCategories" :key="c" :value="c">{{ c }}</a-option>
            </a-select>
            <a-select v-model="wordStatus" placeholder="全部状态" allow-clear style="width: 130px">
              <a-option value="启用">启用</a-option>
              <a-option value="停用">停用</a-option>
            </a-select>
            <span class="small muted" style="margin-left: auto">共 {{ filteredWords.length }} 条</span>
          </div>

          <a-table :data="filteredWords" :pagination="false" row-key="id" :loading="loading">
            <template #columns>
              <a-table-column title="词条" :width="200">
                <template #cell="{ record }"><b class="mono">{{ record.word }}</b></template>
              </a-table-column>
              <a-table-column title="分类" :width="120">
                <template #cell="{ record }">{{ record.category || '自定义' }}</template>
              </a-table-column>
              <a-table-column title="级别" :width="90">
                <template #cell="{ record }">
                  <span class="chip" :class="levelClass(record.level)">{{ record.level }}</span>
                </template>
              </a-table-column>
              <a-table-column title="处置动作" :width="110">
                <template #cell="{ record }">
                  <span class="chip" :class="actionClass(record.action)">{{ record.action }}</span>
                </template>
              </a-table-column>
              <a-table-column title="替换为" :width="120">
                <template #cell="{ record }"><span class="mono muted">{{ record.replacement || '—' }}</span></template>
              </a-table-column>
              <a-table-column title="状态" :width="90">
                <template #cell="{ record }">
                  <span class="chip" :class="record.status === '启用' ? 'success' : ''">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="创建时间" data-index="createdAt" :width="170" />
              <a-table-column title="操作" :width="200">
                <template #cell="{ record }">
                  <a-button size="mini" @click="openWordEdit(record)">编辑</a-button>
                  <a-link style="margin-left: 10px" @click="toggleWord(record)">
                    {{ record.status === '启用' ? '停用' : '启用' }}
                  </a-link>
                  <a-link status="danger" style="margin-left: 10px" @click="removeWord(record)">删除</a-link>
                </template>
              </a-table-column>
            </template>
          </a-table>
          <div v-if="!filteredWords.length" class="empty-box">暂无匹配词条</div>
        </div>
      </a-tab-pane>

      <!-- ================= 风险事件 ================= -->
      <a-tab-pane key="risks" title="风险事件">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>风险事件处置</b>
              <span class="chip danger">{{ pendingRiskCount }} 条待处置</span>
            </div>
            <div class="row gap8">
              <a-select v-model="riskStatus" style="width: 130px">
                <a-option value="">全部状态</a-option>
                <a-option value="待处置">待处置</a-option>
                <a-option value="已关闭">已关闭</a-option>
              </a-select>
              <a-button @click="loadRisks">
                <template #icon><icon-refresh /></template>刷新
              </a-button>
              <a-button type="primary" @click="openRiskCreate">
                <template #icon><icon-plus /></template>上报风险
              </a-button>
            </div>
          </div>

          <a-table :data="filteredRisks" :pagination="false" row-key="id" :loading="loading">
            <template #columns>
              <a-table-column title="级别" :width="90">
                <template #cell="{ record }">
                  <span class="chip" :class="levelClass(record.level)">{{ record.level }}</span>
                </template>
              </a-table-column>
              <a-table-column title="事件" :width="280">
                <template #cell="{ record }">
                  <b>{{ record.title }}</b>
                  <div class="small muted">{{ record.type }} · {{ record.target || '未指定目标' }}</div>
                </template>
              </a-table-column>
              <a-table-column title="上报人" data-index="reporter" :width="110" />
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="riskStatusClass(record.status)">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="创建时间" data-index="createdAt" :width="170" />
              <a-table-column title="操作" :width="170">
                <template #cell="{ record }">
                  <a-button size="mini" @click="openRiskDetail(record)">详情</a-button>
                  <a-button
                    v-if="record.status !== '已关闭'"
                    size="mini" type="primary" style="margin-left: 6px"
                    @click="openResolve(record)"
                  >处置</a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
          <div v-if="!filteredRisks.length" class="empty-box">当前筛选条件下暂无风险事件</div>
        </div>
      </a-tab-pane>

      <!-- ================= 审计日志 ================= -->
      <a-tab-pane key="audits" title="审计日志">
        <div class="panel mb16">
          <div class="panel-b filter-bar">
            <a-select v-model="auditFilter.actor" placeholder="全部操作人" allow-clear style="width: 150px">
              <a-option v-for="a in actorOptions" :key="a" :value="a">{{ a }}</a-option>
            </a-select>
            <a-input v-model="auditFilter.action" placeholder="动作关键字" allow-clear style="width: 150px" />
            <a-select v-model="auditFilter.result" placeholder="全部结果" allow-clear style="width: 130px">
              <a-option value="成功">成功</a-option>
              <a-option value="失败">失败</a-option>
              <a-option value="拒绝">拒绝</a-option>
            </a-select>
            <a-input v-model="auditFilter.kw" placeholder="搜索动作 / 资源 / 详情" allow-clear style="width: 220px">
              <template #prefix><icon-search /></template>
            </a-input>
            <a-button @click="resetAuditFilter">
              <template #icon><icon-refresh /></template>重置
            </a-button>
            <a-button type="outline" @click="exportAudits">
              <template #icon><icon-download /></template>导出 CSV
            </a-button>
            <span class="small muted" style="margin-left: auto">共 {{ filteredAudits.length }} 条</span>
          </div>
        </div>

        <div class="panel">
          <!-- 长列表使用虚拟滚动：仅渲染可视区，避免审计数据增长后卡顿 -->
          <div class="audit-head">
            <span style="width: 160px">时间</span>
            <span style="width: 100px">操作人</span>
            <span style="width: 150px">动作</span>
            <span style="flex: 1">资源</span>
            <span style="width: 90px">结果</span>
            <span style="width: 130px">IP</span>
            <span style="width: 70px">操作</span>
          </div>
          <VirtualList :items="filteredAudits" :item-height="46" :height="560" row-key="id">
            <template #default="{ item }">
              <span class="small mono" style="width: 160px">{{ item.time }}</span>
              <span style="width: 100px">{{ item.actor }}</span>
              <span style="width: 150px">{{ item.action }}</span>
              <span style="flex: 1; min-width: 0">
                <b>{{ item.resource }}</b>
                <span class="small muted"> · {{ item.resourceType }}</span>
              </span>
              <span style="width: 90px">
                <span class="chip" :class="item.result === '成功' ? 'success' : 'danger'">
                  <span class="dot"></span>{{ item.result }}
                </span>
              </span>
              <span class="mono small" style="width: 130px">{{ item.ip }}</span>
              <span style="width: 70px"><a-link @click="openAuditDetail(item)">详情</a-link></span>
            </template>
          </VirtualList>
        </div>
      </a-tab-pane>

      <!-- ================= 密钥台账 ================= -->
      <a-tab-pane key="secrets" title="密钥台账">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>密钥引用台账</b>
              <span class="chip success">已配置 {{ configuredSecrets }} / {{ secrets.length }}</span>
            </div>
            <span class="small muted">仅展示 env: / prop: 引用，明文由密钥中心托管</span>
          </div>
          <a-table :data="secrets" :pagination="false" row-key="name">
            <template #columns>
              <a-table-column title="名称" :width="260">
                <template #cell="{ record }"><b>{{ record.name }}</b></template>
              </a-table-column>
              <a-table-column title="配置引用" :width="320">
                <template #cell="{ record }"><span class="mono muted">{{ record.ref || '未配置' }}</span></template>
              </a-table-column>
              <a-table-column title="提供方" data-index="provider" :width="140" />
              <a-table-column title="状态" :width="120">
                <template #cell="{ record }">
                  <span class="chip" :class="record.configured ? 'success' : 'warning'">
                    <span class="dot"></span>{{ record.configured ? '已配置' : '未配置' }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="操作" :width="110">
                <template #cell="{ record }">
                  <a-link
                    :disabled="(record.ref || '').startsWith('vault:')"
                    @click="openRotate(record)"
                  >轮换</a-link>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </div>

        <a-modal
          v-model:visible="rotateVisible"
          title="轮换密钥"
          :width="480"
          :on-before-ok="submitRotate"
          ok-text="轮换"
          cancel-text="取消"
        >
          <a-form :model="{}" layout="vertical">
            <a-form-item :label="`密钥：${rotateName}`">
              <a-input-password v-model="rotateValue" placeholder="输入新的密钥值，写入后不会回显" />
            </a-form-item>
            <div class="small muted">本地托管密钥会写入受限文件并更新引用；Vault 密钥请在 Vault 侧轮换。</div>
          </a-form>
        </a-modal>
      </a-tab-pane>
    </a-tabs>

    <!-- 策略新增 / 编辑 -->
    <a-modal
      v-model:visible="policyVisible"
      :title="policyForm.id ? '编辑分级策略' : '新增分级策略'"
      :width="560" :on-before-ok="submitPolicy" ok-text="保存" cancel-text="取消"
    >
      <a-form :model="policyForm" layout="vertical">
        <a-form-item label="策略名称" required>
          <a-input v-model="policyForm.name" placeholder="例如：机密数据仅限私有化模型" allow-clear />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="数据级别">
            <a-select v-model="policyForm.level">
              <a-option v-for="l in LEVELS" :key="l" :value="l">{{ l }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="适用范围">
            <a-select v-model="policyForm.scope">
              <a-option v-for="s in SCOPES" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="规则说明">
          <a-textarea v-model="policyForm.rule" :auto-size="{ minRows: 3, maxRows: 6 }" placeholder="描述该级别允许的模型、可见范围与使用限制" />
        </a-form-item>
        <a-form-item label="立即生效">
          <a-switch v-model="policyForm.enabled" />
          <span class="small muted" style="margin-left: 8px">停用后策略保留配置但不参与运行校验</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 敏感词新增 / 编辑 -->
    <a-modal
      v-model:visible="wordVisible"
      :title="wordForm.id ? '编辑敏感词条' : '新增敏感词条'"
      :width="560" :on-before-ok="submitWord" ok-text="保存" cancel-text="取消"
    >
      <a-form :model="wordForm" layout="vertical">
        <div class="form-grid">
          <a-form-item label="词条" required>
            <a-input v-model="wordForm.word" placeholder="敏感词内容" allow-clear />
          </a-form-item>
          <a-form-item label="分类">
            <a-input v-model="wordForm.category" placeholder="例如：商业秘密" allow-clear />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="风险级别">
            <a-select v-model="wordForm.level">
              <a-option v-for="l in RISK_LEVELS" :key="l" :value="l">{{ l }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="命中动作">
            <a-select v-model="wordForm.action">
              <a-option v-for="a in WORD_ACTIONS" :key="a" :value="a">{{ a }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="替换文本">
          <a-input v-model="wordForm.replacement" placeholder="脱敏时替换为，例如 ***" allow-clear />
        </a-form-item>
        <a-form-item label="启用">
          <a-switch v-model="wordForm.enabled" />
          <span class="small muted" style="margin-left: 8px">仅启用词条参与检测与脱敏</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 文本检测 -->
    <a-modal v-model:visible="checkVisible" title="文本合规检测" :width="600" :footer="false">
      <a-textarea v-model="checkText" :auto-size="{ minRows: 4, maxRows: 8 }" placeholder="粘贴需要检测的文本" />
      <div class="row gap8 mt12">
        <a-button type="primary" :loading="checking" @click="runCheck">开始检测</a-button>
        <span class="small muted">命中高风险词条会自动登记风险事件</span>
      </div>
      <div v-if="checkResult" class="check-result mt16">
        <span class="chip" :class="checkResult.hit ? 'danger' : 'success'">
          {{ checkResult.hit ? `命中 ${checkResult.hits.length} 个词条` : '未命中敏感词' }}
        </span>
        <div v-if="checkResult.hit" class="hit-list mt12">
          <div v-for="h in checkResult.hits" :key="h.word" class="hit-row">
            <b class="mono">{{ h.word }}</b>
            <span class="chip" :class="levelClass(h.level)">{{ h.level }}</span>
            <span class="chip" :class="actionClass(h.action)">{{ h.action }}</span>
            <span class="small muted">出现 {{ h.count }} 次</span>
          </div>
        </div>
        <div class="mt12">
          <div class="small muted mb8">脱敏结果</div>
          <pre class="sanitized">{{ checkResult.sanitized || '（空）' }}</pre>
        </div>
      </div>
    </a-modal>

    <!-- 上报风险 -->
    <a-modal
      v-model:visible="riskVisible" title="上报风险事件" :width="560"
      :on-before-ok="submitRisk" ok-text="上报" cancel-text="取消"
    >
      <a-form :model="riskForm" layout="vertical">
        <a-form-item label="事件标题" required>
          <a-input v-model="riskForm.title" placeholder="例如：外部系统异常调用" allow-clear />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="风险级别">
            <a-select v-model="riskForm.level">
              <a-option v-for="l in RISK_LEVELS" :key="l" :value="l">{{ l }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="事件类型">
            <a-select v-model="riskForm.type">
              <a-option v-for="t in RISK_TYPES" :key="t" :value="t">{{ t }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="影响目标">
          <a-input v-model="riskForm.target" placeholder="受影响的智能体 / 工作流 / 系统" allow-clear />
        </a-form-item>
        <a-form-item label="事件详情">
          <a-textarea v-model="riskForm.detail" :auto-size="{ minRows: 3, maxRows: 6 }" placeholder="描述现象、影响范围与初步判断" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 处置风险 -->
    <a-modal
      v-model:visible="resolveVisible" title="处置风险事件" :width="540"
      :on-before-ok="submitResolve" ok-text="关闭事件" cancel-text="取消"
    >
      <div v-if="resolvingRisk" class="resolve-target">
        <b>{{ resolvingRisk.title }}</b>
        <div class="small muted">{{ resolvingRisk.level }}风险 · {{ resolvingRisk.type }} · {{ resolvingRisk.target || '未指定目标' }}</div>
      </div>
      <a-form :model="resolutionForm" layout="vertical">
        <a-form-item label="处置结论" required>
          <a-textarea v-model="resolutionForm.resolution" :auto-size="{ minRows: 3, maxRows: 6 }" placeholder="填写处置动作与结论，关闭后写入审计" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 风险详情 -->
    <a-drawer v-model:visible="riskDetailVisible" :width="520" title="风险事件详情" unmount-on-close>
      <template v-if="riskDetail">
        <div class="detail-grid">
          <div><span class="muted">事件</span><b>{{ riskDetail.title }}</b></div>
          <div><span class="muted">状态</span><b>{{ riskDetail.status }}</b></div>
          <div><span class="muted">级别</span><b>{{ riskDetail.level }}</b></div>
          <div><span class="muted">类型</span><b>{{ riskDetail.type }}</b></div>
          <div><span class="muted">目标</span><b>{{ riskDetail.target || '—' }}</b></div>
          <div><span class="muted">上报人</span><b>{{ riskDetail.reporter }}</b></div>
          <div><span class="muted">创建时间</span><b>{{ riskDetail.createdAt }}</b></div>
          <div><span class="muted">处置人</span><b>{{ riskDetail.handler || '—' }}</b></div>
        </div>
        <div class="mt16">
          <div class="small muted mb8">事件详情</div>
          <pre class="text-block">{{ riskDetail.detail || '（无）' }}</pre>
        </div>
        <div class="mt16">
          <div class="small muted mb8">处置结论</div>
          <pre class="text-block">{{ riskDetail.resolution || '尚未处置' }}</pre>
        </div>
      </template>
    </a-drawer>

    <!-- 审计详情 -->
    <a-drawer v-model:visible="auditDetailVisible" :width="520" title="审计详情" unmount-on-close>
      <template v-if="auditDetail">
        <div class="detail-grid">
          <div><span class="muted">时间</span><b>{{ auditDetail.time }}</b></div>
          <div><span class="muted">操作人</span><b>{{ auditDetail.actor }}</b></div>
          <div><span class="muted">动作</span><b>{{ auditDetail.action }}</b></div>
          <div><span class="muted">结果</span><b>{{ auditDetail.result }}</b></div>
          <div><span class="muted">资源类型</span><b>{{ auditDetail.resourceType }}</b></div>
          <div><span class="muted">IP</span><b class="mono">{{ auditDetail.ip }}</b></div>
        </div>
        <div class="mt16">
          <div class="small muted mb8">资源</div>
          <pre class="text-block">{{ auditDetail.resource }}</pre>
        </div>
        <div class="mt16">
          <div class="small muted mb8">详情</div>
          <pre class="text-block">{{ auditDetail.detail || '（无）' }}</pre>
        </div>
      </template>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 治理中心
 * 页面职责：把后端治理能力完整落成可操作控制台，而不是只读看板。
 * 操作链路：
 *   1. 分级策略：新增、编辑、启停，约束数据在模型与知识库中的使用边界；
 *   2. 敏感词：新增、编辑、启停、删除，并提供文本检测与脱敏结果预览；
 *   3. 风险事件：上报、筛选、处置关闭，形成闭环并回写审计；
 *   4. 审计日志：服务端留痕的多条件检索与 CSV 导出；
 *   5. 密钥台账：只读展示引用与配置状态，不返回明文。
 * 数据来源：全部调用 /api/v1/governance 真实接口，无本地演示数据。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconCheckCircle, IconDownload, IconExclamationCircle, IconLock, IconPlus,
  IconRefresh, IconSafe, IconSearch
} from '@arco-design/web-vue/es/icon'
import {
  api, type GovernanceStats, type PolicyDecision, type PolicyView, type RiskView, type SecretView,
  type SensitiveCheckResult, type SensitiveWordView
} from '@/api'
import type { AuditLog } from '@/types'
import VirtualList from '@/components/VirtualList.vue'

const LEVELS = ['公开', '内部', '机密', '绝密']
const RISK_LEVELS = ['高', '中', '低']
const WORD_ACTIONS = ['告警', '脱敏', '拦截']
const RISK_TYPES = ['敏感内容', '异常调用', '越权访问', '数据外泄', '其他']
const SCOPES = ['知识库', '智能体', '工作流', '全局']

const activeTab = ref('policies')
const loading = ref(false)

const stats = ref<GovernanceStats>({
  audits: 0, sensitiveWords: 0, openRisks: 0, policies: 0, secretRefs: 0, configuredSecrets: 0
})
const policies = ref<PolicyView[]>([])
const words = ref<SensitiveWordView[]>([])
const risks = ref<RiskView[]>([])
const audits = ref<AuditLog[]>([])
const secrets = ref<SecretView[]>([])

const enabledPolicies = computed(() => policies.value.filter(p => p.enabled).length)
const enabledWords = computed(() => words.value.filter(w => w.status === '启用').length)
const configuredSecrets = computed(() => secrets.value.filter(s => s.configured).length)
const pendingRiskCount = computed(() => risks.value.filter(r => r.status !== '已关闭').length)

const statCards = computed(() => [
  {
    label: '审计日志', value: stats.value.audits, suffix: '条', desc: '平台操作留痕',
    icon: IconSearch, bg: '#e8f3ff', color: '#165dff', danger: false
  },
  {
    label: '敏感词条', value: stats.value.sensitiveWords, suffix: '条', desc: '内容安全词库',
    icon: IconSafe, bg: '#e8ffea', color: '#00b42a', danger: false
  },
  {
    label: '未闭环风险', value: stats.value.openRisks, suffix: '项',
    desc: stats.value.openRisks ? '等待处置闭环' : '全部已闭环',
    icon: IconExclamationCircle, bg: '#ffece8', color: '#f53f3f', danger: stats.value.openRisks > 0
  },
  {
    label: '分级策略', value: stats.value.policies, suffix: '条', desc: '数据分级规则',
    icon: IconLock, bg: '#fff7e8', color: '#ff7d00', danger: false
  },
  {
    label: '密钥引用', value: stats.value.configuredSecrets, suffix: `/ ${stats.value.secretRefs}`,
    desc: '已配置 / 全部引用',
    icon: IconCheckCircle, bg: '#f5e8ff', color: '#722ed1', danger: false
  }
])

async function loadPolicies() {
  policies.value = await api.listPolicies()
}
async function loadWords() {
  words.value = await api.listSensitiveWords()
}
async function loadRisks() {
  risks.value = await api.listRisks()
}
async function loadAudits() {
  audits.value = await api.listAudits()
}
async function loadSecrets() {
  secrets.value = await api.listSecrets()
}
async function loadStats() {
  stats.value = await api.governanceStats()
}

/** 首屏并行拉取治理数据与总览指标 */
async function loadAll() {
  loading.value = true
  try {
    await Promise.all([loadStats(), loadPolicies(), loadWords(), loadRisks(), loadAudits(), loadSecrets()])
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '加载治理数据失败')
  } finally {
    loading.value = false
  }
}

onMounted(loadAll)

/* ================= 策略裁决模拟 ================= */
const simLevel = ref('敏感')
const simScope = ref('全员')
const simRole = ref('user')
const simAction = ref('调用模型')
const simLoading = ref(false)
const decision = ref<PolicyDecision | null>(null)

async function runDecision() {
  simLoading.value = true
  try {
    decision.value = await api.evaluatePolicy({
      level: simLevel.value,
      scope: simScope.value,
      role: simRole.value,
      action: simAction.value
    })
  } catch (e) {
    Message.error((e as Error).message || '策略裁决失败')
  } finally {
    simLoading.value = false
  }
}

/* ================= 密钥轮换 ================= */
const rotateVisible = ref(false)
const rotateName = ref('')
const rotateValue = ref('')

function openRotate(secret: SecretView) {
  rotateName.value = secret.name
  rotateValue.value = ''
  rotateVisible.value = true
}

async function submitRotate(): Promise<boolean> {
  if (!rotateValue.value.trim()) {
    Message.warning('请输入新的密钥值')
    return false
  }
  try {
    await api.rotateSecret(rotateName.value, rotateValue.value.trim())
    secrets.value = await api.listSecrets()
    Message.success('密钥已轮换，引用已更新')
    return true
  } catch (e) {
    Message.error((e as Error).message || '轮换失败')
    return false
  }
}

/* ================= 分级策略 ================= */
const policyVisible = ref(false)
const policyForm = ref({ id: '', name: '', level: '内部', scope: '知识库', rule: '', enabled: true })

function openPolicyCreate() {
  policyForm.value = { id: '', name: '', level: '内部', scope: '知识库', rule: '', enabled: true }
  policyVisible.value = true
}

function openPolicyEdit(policy: PolicyView) {
  policyForm.value = {
    id: policy.id, name: policy.name, level: policy.level,
    scope: policy.scope || '知识库', rule: policy.rule || '', enabled: policy.enabled
  }
  policyVisible.value = true
}

async function submitPolicy(): Promise<boolean> {
  const form = policyForm.value
  const name = form.name.trim()
  if (!name) {
    Message.warning('请填写策略名称')
    return false
  }
  try {
    const payload = { name, level: form.level, scope: form.scope, rule: form.rule.trim(), enabled: form.enabled }
    if (form.id) {
      await api.updatePolicy(form.id, payload)
      Message.success('策略已更新')
    } else {
      await api.createPolicy(payload)
      Message.success('策略已创建')
    }
    policyVisible.value = false
    await Promise.all([loadPolicies(), loadStats()])
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存策略失败')
    return false
  }
}

/** 启停策略：直接落库，运行引擎按启用策略执行校验 */
async function togglePolicy(policy: PolicyView) {
  try {
    await api.updatePolicy(policy.id, {
      name: policy.name, level: policy.level, scope: policy.scope, rule: policy.rule, enabled: !policy.enabled
    })
    Message.success(`策略已${policy.enabled ? '停用' : '启用'}`)
    await Promise.all([loadPolicies(), loadStats()])
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '状态变更失败')
  }
}

/* ================= 敏感词 ================= */
const wordKeyword = ref('')
const wordCategory = ref('')
const wordStatus = ref('')
const wordCategories = computed(() => [...new Set(words.value.map(w => w.category || '自定义'))])

const filteredWords = computed(() => {
  const kw = wordKeyword.value.trim().toLowerCase()
  return words.value.filter(w => {
    if (kw && !w.word.toLowerCase().includes(kw)) return false
    if (wordCategory.value && (w.category || '自定义') !== wordCategory.value) return false
    if (wordStatus.value && w.status !== wordStatus.value) return false
    return true
  })
})

const wordVisible = ref(false)
const wordForm = ref({
  id: '', word: '', category: '自定义', level: '中', action: '告警', replacement: '***', enabled: true
})

function openWordCreate() {
  wordForm.value = { id: '', word: '', category: '自定义', level: '中', action: '告警', replacement: '***', enabled: true }
  wordVisible.value = true
}

function openWordEdit(word: SensitiveWordView) {
  wordForm.value = {
    id: word.id, word: word.word, category: word.category || '自定义',
    level: word.level, action: word.action, replacement: word.replacement || '***',
    enabled: word.status === '启用'
  }
  wordVisible.value = true
}

async function submitWord(): Promise<boolean> {
  const form = wordForm.value
  const word = form.word.trim()
  if (!word) {
    Message.warning('请填写词条')
    return false
  }
  try {
    const payload = {
      word,
      category: form.category.trim() || '自定义',
      level: form.level,
      action: form.action,
      replacement: form.replacement.trim() || '***',
      status: form.enabled ? '启用' : '停用'
    }
    if (form.id) {
      await api.updateSensitiveWord(form.id, payload)
      Message.success('词条已更新')
    } else {
      await api.addSensitiveWord(payload)
      Message.success('词条已新增')
    }
    wordVisible.value = false
    await Promise.all([loadWords(), loadStats()])
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存词条失败')
    return false
  }
}

async function toggleWord(word: SensitiveWordView) {
  const next = word.status === '启用' ? '停用' : '启用'
  try {
    await api.updateSensitiveWord(word.id, {
      word: word.word, category: word.category, level: word.level,
      action: word.action, replacement: word.replacement, status: next
    })
    Message.success(`「${word.word}」已${next}`)
    await Promise.all([loadWords(), loadStats()])
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '状态变更失败')
  }
}

function removeWord(word: SensitiveWordView) {
  Modal.confirm({
    title: '删除敏感词条',
    content: `确认删除「${word.word}」？删除后不再参与检测与脱敏。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteSensitiveWord(word.id)
        Message.success('词条已删除')
        await Promise.all([loadWords(), loadStats()])
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除失败')
      }
    }
  })
}

/* ================= 文本检测 ================= */
const checkVisible = ref(false)
const checkText = ref('')
const checking = ref(false)
const checkResult = ref<SensitiveCheckResult | null>(null)

function openCheck() {
  checkText.value = ''
  checkResult.value = null
  checkVisible.value = true
}

async function runCheck() {
  if (!checkText.value.trim()) {
    Message.warning('请输入待检测文本')
    return
  }
  checking.value = true
  try {
    checkResult.value = await api.checkSensitiveText(checkText.value)
    if (checkResult.value.hit) {
      Message.warning(`命中 ${checkResult.value.hits.length} 个敏感词条`)
      await Promise.all([loadStats(), loadRisks()])
    } else {
      Message.success('未命中敏感词')
    }
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '检测失败')
  } finally {
    checking.value = false
  }
}

/* ================= 风险事件 ================= */
const riskStatus = ref('')
const filteredRisks = computed(
  () => (riskStatus.value ? risks.value.filter(r => r.status === riskStatus.value) : risks.value)
)

const riskVisible = ref(false)
const riskForm = ref({ title: '', level: '中', type: '其他', target: '', detail: '' })

function openRiskCreate() {
  riskForm.value = { title: '', level: '中', type: '其他', target: '', detail: '' }
  riskVisible.value = true
}

async function submitRisk(): Promise<boolean> {
  const form = riskForm.value
  const title = form.title.trim()
  if (!title) {
    Message.warning('请填写事件标题')
    return false
  }
  try {
    await api.createRisk({
      title, level: form.level, type: form.type,
      target: form.target.trim() || undefined,
      detail: form.detail.trim() || undefined
    })
    riskVisible.value = false
    Message.success('风险事件已上报')
    await Promise.all([loadRisks(), loadStats()])
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '上报失败')
    return false
  }
}

const resolveVisible = ref(false)
const resolvingRisk = ref<RiskView | null>(null)
const resolutionForm = ref({ resolution: '' })

function openResolve(risk: RiskView) {
  resolvingRisk.value = risk
  resolutionForm.value.resolution = ''
  resolveVisible.value = true
}

async function submitResolve(): Promise<boolean> {
  if (!resolvingRisk.value) return false
  const resolution = resolutionForm.value.resolution.trim()
  if (!resolution) {
    Message.warning('请填写处置结论')
    return false
  }
  try {
    await api.resolveRisk(resolvingRisk.value.id, resolution)
    resolveVisible.value = false
    Message.success('风险事件已关闭')
    await Promise.all([loadRisks(), loadStats()])
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '处置失败')
    return false
  }
}

const riskDetailVisible = ref(false)
const riskDetail = ref<RiskView | null>(null)

function openRiskDetail(risk: RiskView) {
  riskDetail.value = risk
  riskDetailVisible.value = true
}

/* ================= 审计日志 ================= */
const auditFilter = ref({ actor: '', action: '', result: '', kw: '' })
const actorOptions = computed(() => [...new Set(audits.value.map(a => a.actor))])

const filteredAudits = computed(() => {
  const kw = auditFilter.value.kw.trim()
  const action = auditFilter.value.action.trim()
  return audits.value.filter(a => {
    if (auditFilter.value.actor && a.actor !== auditFilter.value.actor) return false
    if (auditFilter.value.result && a.result !== auditFilter.value.result) return false
    if (action && !a.action.includes(action)) return false
    if (kw && !(a.action + a.resource + a.detail).includes(kw)) return false
    return true
  })
})

function resetAuditFilter() {
  auditFilter.value = { actor: '', action: '', result: '', kw: '' }
}

const auditDetailVisible = ref(false)
const auditDetail = ref<AuditLog | null>(null)

function openAuditDetail(audit: AuditLog) {
  auditDetail.value = audit
  auditDetailVisible.value = true
}

/** 导出当前筛选结果，BOM 保证 Excel 打开中文不乱码 */
function exportAudits() {
  const rows = filteredAudits.value
  if (!rows.length) {
    Message.warning('暂无可导出的审计记录')
    return
  }
  const header = ['时间', '操作人', '动作', '资源', '资源类型', '结果', 'IP', '详情']
  const body = rows.map(r => [
    r.time, r.actor, r.action, r.resource, r.resourceType, r.result, r.ip, r.detail
  ].map(v => `"${String(v ?? '').replace(/"/g, '""')}"`).join(','))
  const csv = [header.join(','), ...body].join('\r\n')
  const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `治理审计-${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  URL.revokeObjectURL(url)
  Message.success(`已导出 ${rows.length} 条审计记录`)
}

/* ================= 展示辅助 ================= */
function levelClass(level: string) {
  if (['高', '机密', '绝密'].includes(level)) return 'danger'
  if (['中', '内部'].includes(level)) return 'warning'
  return 'success'
}

function actionClass(action: string) {
  if (action === '拦截') return 'danger'
  if (action === '脱敏') return 'warning'
  return 'primary'
}

function riskStatusClass(status: string) {
  if (status === '已关闭') return 'success'
  if (status === '待处置') return 'danger'
  return 'warning'
}
</script>

<style scoped>
.govern { max-width: 1440px; }
.stats.five { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.stat-card .d.danger { color: var(--danger); }
.sim-row { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.audit-head { display: flex; align-items: center; gap: 8px; padding: 10px 16px; font-size: 12px; color: var(--ink-3); border-bottom: 1px solid var(--line-2); background: var(--fill-1); }
.filter-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.check-result { border-top: 1px dashed var(--line-2); padding-top: 14px; }
.hit-list { display: flex; flex-direction: column; gap: 8px; }
.hit-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sanitized, .text-block {
  margin: 0; padding: 10px 12px; background: var(--fill-1); border-radius: 8px;
  font-size: 12px; line-height: 1.7; white-space: pre-wrap; word-break: break-all;
  max-height: 220px; overflow: auto;
}
.resolve-target { padding: 10px 12px; background: var(--fill-1); border-radius: 8px; margin-bottom: 14px; }
.detail-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.detail-grid > div {
  display: flex; flex-direction: column; gap: 4px;
  background: var(--fill-1); border-radius: 8px; padding: 10px 12px;
}
.detail-grid .muted { font-size: 11.5px; }
@media (max-width: 1200px) {
  .stats.five { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
