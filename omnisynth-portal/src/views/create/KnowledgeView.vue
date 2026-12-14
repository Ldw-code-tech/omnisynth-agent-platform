<template>
  <div class="knowledge">
    <div class="page-head">
      <div>
        <h1>知识库管理</h1>
      </div>
      <div class="acts">
        <a-button class="mr8" @click="openOps">
          <template #icon><icon-tool /></template>运维与迁移
        </a-button>
        <a-button type="primary" @click="openCreate()">
          <template #icon><icon-plus /></template>新建知识库
        </a-button>
      </div>
    </div>

    <!-- 指标卡：知识资产规模与向量化健康度 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          知识库数
          <div class="stat-icon"><icon-book /></div>
        </div>
        <div class="v">{{ metrics.total }}<small>个</small></div>
        <div class="d">覆盖制度、会议、合同、人事等场景</div>
      </div>
      <div class="stat-card">
        <div class="k">
          文档总数
          <div class="stat-icon"><icon-file /></div>
        </div>
        <div class="v">{{ metrics.docs.toLocaleString() }}<small>篇</small></div>
        <div class="d">支持 PDF / Office / HTML / 图片 / 文本</div>
      </div>
      <div class="stat-card">
        <div class="k">
          切片总数
          <div class="stat-icon"><icon-storage /></div>
        </div>
        <div class="v">{{ metrics.chunks.toLocaleString() }}<small>段</small></div>
        <div class="d">按固定窗口 / 标题 / 语义 / 表格切分</div>
      </div>
      <div class="stat-card">
        <div class="k">
          向量化完成率
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.vectorRate }}<small>%</small></div>
        <div class="d">未完成的库需补跑向量化任务</div>
      </div>
    </div>

    <!-- 知识库列表：展示归属、文档/切片规模、检索方式、可见性与绑定智能体，支持检索测试与详情 -->
    <div class="panel">
      <div class="panel-h">
        <b>知识库列表</b>
        <span class="small muted">共 {{ list.length }} 个知识库</span>
      </div>
      <a-table
        :data="list"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :scroll="{ x: 1240 }"
      >
        <template #columns>
          <a-table-column title="名称" :width="200">
            <template #cell="{ record }">
              <div class="tbl-title">{{ record.name }}</div>
              <div class="tbl-sub">Owner {{ record.owner }}</div>
            </template>
          </a-table-column>
          <a-table-column title="归属部门" data-index="department" :width="110" />
          <a-table-column title="文档 / 切片" :width="130">
            <template #cell="{ record }">
              <span class="mono">{{ record.docs }}</span>
              <span class="muted"> / </span>
              <span class="mono">{{ record.chunks.toLocaleString() }}</span>
            </template>
          </a-table-column>
          <a-table-column title="检索方式" :width="105">
            <template #cell="{ record }">
              <span class="chip">{{ record.retrieval }}</span>
            </template>
          </a-table-column>
          <a-table-column title="切分策略" :width="100">
            <template #cell="{ record }">
              <span class="chip">{{ strategyLabel(record.chunkStrategy) }}</span>
            </template>
          </a-table-column>
          <a-table-column title="向量后端" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="record.vectorBackend === 'milvus' ? 'primary' : ''">{{
                record.vectorBackend === 'milvus' ? 'Milvus' : '内置内存'
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="可见性" :width="85">
            <template #cell="{ record }">
              <span class="chip" :class="visibilityClass(record.visibility)">{{
                record.visibility
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="绑定智能体" :width="95">
            <template #cell="{ record }">
              <span class="mono">{{ record.boundAgents }}</span
              ><span class="small muted"> 个</span>
            </template>
          </a-table-column>
          <a-table-column title="更新时间" :width="110">
            <template #cell="{ record }"
              ><span class="small muted">{{ record.updatedAt }}</span></template
            >
          </a-table-column>
          <a-table-column title="操作" :width="290" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openTest(record.id)">检索测试</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDocs(record.id)">文档</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openCreate(record)">编辑</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDetail(record.id)">详情</a-link>
              <a-divider direction="vertical" />
              <a-link status="danger" @click="removeKb(record.id)">删除</a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 新建 / 编辑知识库：M17 补齐切分策略、向量后端、数据分级与访问白名单 -->
    <a-modal
      v-model:visible="createVisible"
      :title="editingId ? '编辑知识库' : '新建知识库'"
      :width="620"
      :ok-text="editingId ? '保存' : '创建'"
      :ok-loading="creating"
      @ok="submitCreate"
    >
      <a-form :model="createForm" layout="vertical">
        <a-form-item label="知识库名称" required>
          <a-input
            v-model="createForm.name"
            placeholder="例如：2026 年度制度与流程库"
            allow-clear
          />
        </a-form-item>
        <a-form-item label="描述">
          <a-input v-model="createForm.description" placeholder="一句话说明该库收录范围" allow-clear />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="归属部门">
            <a-input v-model="createForm.department" placeholder="例如：综合管理部" allow-clear />
          </a-form-item>
          <a-form-item label="检索方式">
            <a-select v-model="createForm.retrieval">
              <a-option v-for="r in RETRIEVALS" :key="r" :value="r">{{ r }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="切分策略">
            <a-select v-model="createForm.chunkStrategy" @change="onStrategyChange">
              <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="向量后端">
            <a-select v-model="createForm.vectorBackend">
              <a-option value="memory">内置内存（默认，免部署）</a-option>
              <a-option value="milvus">Milvus（需配置服务地址）</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="切片长度（字符）">
            <a-input-number v-model="createForm.chunkSize" :min="120" :max="4000" :step="100" />
          </a-form-item>
          <a-form-item label="切片重叠（字符）">
            <a-input-number v-model="createForm.chunkOverlap" :min="0" :max="1000" :step="20" />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="可见性">
            <a-select v-model="createForm.visibility" @change="onVisibilityChange">
              <a-option v-for="v in VISIBILITIES" :key="v" :value="v">{{ v }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="数据密级">
            <a-select v-model="createForm.secretLevel">
              <a-option value="普通">普通</a-option>
              <a-option value="内部">内部</a-option>
              <a-option value="机密">机密</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="授权部门（逗号分隔，留空表示不限）">
          <a-input
            v-model="createForm.allowedDepartments"
            placeholder="例如：法务部,审计部"
            allow-clear
          />
        </a-form-item>
        <a-form-item label="授权角色（逗号分隔，留空表示不限）">
          <a-input
            v-model="createForm.allowedRoles"
            placeholder="例如：admin,auditor"
            allow-clear
          />
        </a-form-item>
        <div class="notice info">
          <icon-info-circle />
          机密库仅对授权部门 / 角色、负责人、管理员与审计员开放，命中后强制记录检索审计。
        </div>
      </a-form>
    </a-modal>

    <!-- 检索测试台：M17 支持关键词权重调节、重排前后对比与溯源信息展示 -->
    <a-drawer v-model:visible="testVisible" :width="560" :footer="false">
      <template #title>
        <span
          >检索测试<span class="muted small"> · {{ testKb?.name || '未选择知识库' }}</span></span
        >
      </template>
      <div v-if="testKb" class="test-wrap">
        <div class="notice info">
          <icon-search />
          按「{{ testKb.retrieval }}」召回 Top {{ testForm.topK }} 片段；可调节关键词权重与重排开关，观察排序变化。
        </div>
        <a-textarea
          v-model="testForm.query"
          placeholder="输入业务问题，例如：外部会议接待的费用标准是多少？"
          :rows="3"
          allow-clear
        />
        <div class="test-ctrl">
          <div class="ctrl-item">
            <span class="small muted">关键词权重 {{ testForm.keywordWeight.toFixed(2) }}</span>
            <a-slider v-model="testForm.keywordWeight" :min="0" :max="1" :step="0.05" />
          </div>
          <div class="ctrl-item">
            <span class="small muted">召回条数</span>
            <a-input-number v-model="testForm.topK" :min="1" :max="20" />
          </div>
        </div>
        <div class="test-switch">
          <a-switch v-model="testForm.rerankEnabled" size="small" />
          <span class="small">启用重排</span>
          <a-switch v-model="testForm.compareRerank" size="small" class="ml16" />
          <span class="small">对比重排前后</span>
          <a-switch v-model="testForm.includeVector" size="small" class="ml16" />
          <span class="small">启用向量召回</span>
        </div>
        <div class="row between mt12">
          <span class="small muted"
            >切片 {{ testKb.chunks.toLocaleString() }} · 文档 {{ testKb.docs }} 篇</span
          >
          <a-button type="primary" :loading="searching" @click="runSearch">
            <template #icon><icon-search /></template>开始检索
          </a-button>
        </div>

        <a-divider />

        <div v-if="searchMeta" class="meta-row">
          <span class="chip">后端 {{ searchMeta.backend || '未知' }}</span>
          <span v-if="searchMeta.keywordMode" class="chip">关键词 {{ searchMeta.keywordMode }}</span>
          <span v-if="searchMeta.engines?.length" class="chip">引擎 {{ searchMeta.engines.join('+') }}</span>
          <span class="chip" :class="searchMeta.rerankApplied ? 'success' : ''">
            重排 {{ searchMeta.rerankApplied ? '已启用' : '未启用' }}
          </span>
          <span class="chip">扫描 {{ searchMeta.scannedChunks }} 段</span>
        </div>

        <div v-if="!results.length" class="empty-box">
          <icon-search :size="24" />
          <div class="mt8">输入问题后点击「开始检索」查看召回效果</div>
        </div>
        <div v-else>
          <div class="small muted mb8">命中 {{ results.length }} 条片段 · 耗时 {{ costMs }} ms</div>
          <div v-for="(r, i) in results" :key="r.id" class="cite-item">
            <div class="row between">
              <b>[{{ i + 1 }}] {{ r.kbName }}</b>
              <span class="chip" :class="r.similarity >= 0.9 ? 'success' : 'primary'">
                相似度 {{ r.similarity.toFixed(3) }}
              </span>
            </div>
            <p v-html="highlight(r.text)"></p>
            <div class="small muted">
              来源：{{ r.source }}
              <template v-if="r.sourceType"> · {{ sourceTypeLabel(r.sourceType) }}</template>
              <template v-if="r.pageFrom"> · 第 {{ r.pageFrom }}<template v-if="r.pageTo && r.pageTo !== r.pageFrom">-{{ r.pageTo }}</template> 页</template>
              · Chunk #{{ r.chunkNo }}
            </div>
            <div v-if="r.headingPath" class="small muted">标题路径：{{ r.headingPath }}</div>
            <div v-if="r.sourceUri" class="small muted uri-text">{{ r.sourceUri }}</div>
          </div>
        </div>

        <!-- 重排前后对比：左侧为原始顺序，右侧为最终排序，便于判断重排收益 -->
        <div v-if="testForm.compareRerank && beforeRerank.length" class="rerank-box">
          <a-divider>重排前顺序</a-divider>
          <div v-for="(b, i) in beforeRerank" :key="`b-${i}`" class="small rerank-line">
            <span class="mono">{{ i + 1 }}.</span>
            [{{ b.similarity.toFixed(3) }}] {{ b.docName }} · Chunk #{{ b.chunkNo }}
          </div>
        </div>
      </div>
    </a-drawer>

    <!-- 文档管理：M17 支持本地上传 / 网页 / 工作空间 / 数据源四路入库与失败重试 -->
    <a-drawer v-model:visible="docVisible" :width="680" :footer="false">
      <template #title>
        <span>文档管理<span class="muted small"> · {{ docKb?.name || '' }}</span></span>
      </template>
      <div v-if="docKb" class="test-wrap">
        <div class="notice info">
          <icon-file />
          支持 {{ fileTypes.join(' / ') || 'PDF / Office / HTML / 图片 / 文本' }}，入库后自动切分与向量化。
        </div>

        <a-tabs v-model:active-key="ingestTab" class="mt8" size="small">
          <!-- 本地上传 -->
          <a-tab-pane key="upload" title="本地上传">
            <a-upload
              draggable
              :auto-upload="false"
              :limit="1"
              :file-list="pendingFiles"
              @change="onFilePick"
            />
            <div class="row between mt8">
              <span class="small muted">切分策略</span>
              <a-select v-model="ingestStrategy" size="small" style="width: 150px">
                <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
              </a-select>
              <a-button type="primary" size="small" :loading="uploading" @click="submitFileUpload">
                上传并切分
              </a-button>
            </div>
          </a-tab-pane>

          <!-- 网页抓取 -->
          <a-tab-pane key="url" title="网页抓取">
            <a-input v-model="urlForm.url" placeholder="https://example.com/policy.html" allow-clear />
            <div class="row between mt8">
              <a-input v-model="urlForm.title" placeholder="标题（可选，留空取网页标题）" allow-clear style="flex: 1" />
              <a-button type="primary" size="small" :loading="ingesting" @click="submitUrl">抓取入库</a-button>
            </div>
          </a-tab-pane>

          <!-- 工作空间接入 -->
          <a-tab-pane key="workspace" title="工作空间">
            <a-input
              v-model="workspaceForm.path"
              placeholder="工作空间文件路径，例如：/shared/policy/2026制度.pdf"
              allow-clear
            />
            <div class="row between mt8">
              <span class="small muted">直接引用工作空间内已有文件，不重复上传</span>
              <a-button type="primary" size="small" :loading="ingesting" @click="submitWorkspace">
                接入
              </a-button>
            </div>
          </a-tab-pane>

          <!-- 第三方数据源 -->
          <a-tab-pane key="datasource" title="数据源">
            <a-select
              v-model="dsForm.code"
              placeholder="选择数据源"
              class="mb8"
              @change="onSourceChange"
            >
              <a-option v-for="s in sources" :key="s.code" :value="s.code" :disabled="!s.available">
                {{ s.name }}{{ s.available ? '' : '（未配置）' }}
              </a-option>
            </a-select>
            <div v-if="currentSource">
              <div class="small muted mb8">{{ currentSource.description }}</div>
              <div v-for="p in currentSource.params" :key="p.key" class="ds-param">
                <span class="small">{{ p.label }}<span v-if="p.required" class="req">*</span></span>
                <a-input
                  v-model="dsForm.params[p.key]"
                  :placeholder="p.placeholder || p.key"
                  allow-clear
                  size="small"
                />
              </div>
              <div class="row between mt8">
                <a-button size="small" :loading="dsLoading" @click="loadSourceItems">加载条目</a-button>
                <a-button
                  type="primary"
                  size="small"
                  :loading="ingesting"
                  :disabled="!dsForm.itemId"
                  @click="submitDatasource"
                >
                  接入选中条目
                </a-button>
              </div>
              <a-select v-model="dsForm.itemId" placeholder="选择要接入的条目" class="mt8">
                <a-option v-for="it in sourceItems" :key="it.id" :value="it.uri">{{ it.title }}</a-option>
              </a-select>
            </div>
          </a-tab-pane>

          <!-- 切分预览 -->
          <a-tab-pane key="preview" title="切分预览">
            <a-textarea
              v-model="previewForm.content"
              placeholder="粘贴一段正文，预览切分效果（不落库）"
              :rows="5"
              allow-clear
            />
            <div class="row between mt8">
              <a-select v-model="previewForm.strategy" size="small" style="width: 150px">
                <a-option v-for="s in STRATEGIES" :key="s.value" :value="s.value">{{ s.label }}</a-option>
              </a-select>
              <a-button size="small" :loading="previewLoading" @click="runPreview">预览切分</a-button>
            </div>
            <div v-if="previewResult" class="mt8">
              <div class="small muted mb8">
                策略 {{ strategyLabel(previewResult.strategy) }} · 共
                {{ previewResult.total }} 片 · 展示前 {{ previewResult.items.length }} 片
              </div>
              <div v-for="c in previewResult.items" :key="c.seq" class="cite-item">
                <div class="row between">
                  <b>#{{ c.seq }}</b>
                  <span class="small muted">{{ c.chars }} 字</span>
                </div>
                <p class="preview-text">{{ c.content }}</p>
                <div v-if="c.headingPath" class="small muted">标题路径：{{ c.headingPath }}</div>
              </div>
            </div>
          </a-tab-pane>
        </a-tabs>

        <a-divider />
        <div class="row between mb8">
          <span class="small muted">已有文档 {{ docList.length }} 篇</span>
          <a-link v-if="serverMode" @click="refreshDocs">刷新状态</a-link>
        </div>
        <div v-if="!docList.length" class="empty-box">
          <icon-file :size="24" />
          <div class="mt8">
            {{ serverMode ? '暂无文档，先上传一篇试试' : '演示环境未接入文档管理，请连接后端服务' }}
          </div>
        </div>
        <div v-for="d in docList" :key="d.id" class="cite-item">
          <div class="row between">
            <b>{{ d.fileName }}</b>
            <span class="chip" :class="docStatusClass(d.status)">{{ d.status }}</span>
          </div>
          <span class="small muted"
            >{{ d.fileType }} · {{ d.sizeBytes }} B · {{ d.chunks }} 段 ·
            {{ sourceTypeLabel(d.sourceType) }} · v{{ d.versionNo ?? 1 }} · {{ d.uploadedAt }}</span
          >
          <div v-if="d.status === '处理中' || (d.progress ?? 0) > 0 && d.status !== '已完成'" class="bar thin mt8">
            <i :style="{ width: `${Math.min(100, d.progress ?? 0)}%` }"></i>
          </div>
          <div v-if="d.errorMessage" class="small error-text">失败原因：{{ d.errorMessage }}</div>
          <div class="doc-acts">
            <a-link v-if="d.status === '失败'" @click="retryDoc(d)">重试解析</a-link>
            <a-link v-if="d.sourceUri" @click="openUri(d.sourceUri)">查看来源</a-link>
            <a-link status="danger" @click="removeDoc(d)">删除</a-link>
          </div>
        </div>
      </div>
    </a-drawer>

    <!-- 知识库详情：配置、健康度与运维入口 -->
    <a-drawer v-model:visible="detailVisible" title="知识库详情" :width="480" :footer="false">
      <div v-if="detailKb">
        <div class="detail-title">{{ detailKb.name }}</div>
        <a-descriptions :data="detailRows" :column="1" bordered size="small" />
        <div class="mt16">
          <div class="row between small">
            <span>向量化进度</span>
            <span>{{ detailKb.vectorized ? '100%' : '0%' }}</span>
          </div>
          <div class="bar mt8">
            <i :style="{ width: detailKb.vectorized ? '100%' : '0%' }"></i>
          </div>
        </div>
        <div class="row mt16" style="gap: 8px">
          <a-button long @click="openTest(detailKb.id)">
            <template #icon><icon-search /></template>检索测试
          </a-button>
          <a-button long :loading="reindexing" @click="runReindex(detailKb.id)">
            <template #icon><icon-refresh /></template>重建索引
          </a-button>
        </div>
      </div>
    </a-drawer>

    <!-- 运维与迁移：统计看板、向量后端状态、存量向量迁移 -->
    <a-drawer v-model:visible="opsVisible" title="运维与迁移" :width="560" :footer="false">
      <div class="test-wrap">
        <div class="notice info">
          <icon-tool />
          统计看板反映检索命中健康度；向量后端不可用时自动降级为内置内存，检索不中断。
        </div>

        <div class="ops-grid mt12">
          <div class="ops-card">
            <div class="k">知识库 / 启用</div>
            <div class="v">{{ stats?.kbCount ?? 0 }} / {{ stats?.activeKbCount ?? 0 }}</div>
          </div>
          <div class="ops-card">
            <div class="k">文档 / 切片</div>
            <div class="v">{{ stats?.docCount ?? 0 }} / {{ (stats?.chunkCount ?? 0).toLocaleString() }}</div>
          </div>
          <div class="ops-card">
            <div class="k">处理中 / 失败</div>
            <div class="v">{{ stats?.processingCount ?? 0 }} / {{ stats?.failedCount ?? 0 }}</div>
          </div>
          <div class="ops-card">
            <div class="k">检索命中率</div>
            <div class="v">{{ ((stats?.hitRate ?? 0) * 100).toFixed(1) }}<small>%</small></div>
          </div>
          <div class="ops-card">
            <div class="k">待同步向量</div>
            <div class="v">{{ stats?.pendingVectorSync ?? 0 }}</div>
          </div>
          <div class="ops-card">
            <div class="k">多模态文档</div>
            <div class="v">{{ stats?.mvCount ?? 0 }}</div>
          </div>
        </div>

        <a-divider>向量后端</a-divider>
        <div v-if="vectorStatus" class="small">
          <div class="kv"><span>当前后端</span><b>{{ vectorStatus.backend }}</b></div>
          <div class="kv"><span>配置值</span><b>{{ vectorStatus.configured }}</b></div>
          <div class="kv">
            <span>Milvus 可用</span>
            <b :class="vectorStatus.milvusAvailable ? 'ok-text' : 'error-text'">{{
              vectorStatus.milvusAvailable ? '是' : '否（已降级内存）'
            }}</b>
          </div>
          <div class="kv"><span>服务地址</span><b>{{ vectorStatus.milvusUrl || '未配置' }}</b></div>
          <div class="kv"><span>集合前缀</span><b>{{ vectorStatus.collectionPrefix }}</b></div>
          <div class="kv"><span>向量维度</span><b>{{ vectorStatus.dimension }}</b></div>
          <div class="kv">
            <span>向量化模型</span>
            <b>{{ vectorStatus.embeddingModel }}{{ vectorStatus.embeddingMock ? '（Mock）' : '' }}</b>
          </div>
          <div class="kv"><span>待同步切片</span><b>{{ vectorStatus.pendingSync }}</b></div>
          <div class="kv"><span>检测时间</span><b>{{ vectorStatus.checkedAt }}</b></div>
        </div>

        <a-divider>存量迁移</a-divider>
        <div class="row between">
          <a-checkbox :model-value="migrateDryRun" @change="onDryRunChange">仅演练（不写库）</a-checkbox>
          <a-button type="primary" size="small" :loading="migrating" @click="runMigrate">
            执行迁移
          </a-button>
        </div>
        <div v-if="migrateResult" class="migrate-box mt8 small">
          <div>{{ migrateResult.message }}</div>
          <div class="muted">
            总计 {{ migrateResult.total }} · 迁移 {{ migrateResult.migrated }} · 跳过
            {{ migrateResult.skipped }} · 失败 {{ migrateResult.failed }} · 补向量
            {{ migrateResult.embedded }} · 耗时 {{ migrateResult.costMs }} ms
          </div>
        </div>

        <template v-if="stats?.topKbs?.length">
          <a-divider>检索热度 Top</a-divider>
          <div v-for="k in stats.topKbs" :key="k.kbId" class="small kv">
            <span>{{ k.name }}</span>
            <b>{{ k.retrieveCount }} 次 / 命中 {{ (k.hitRate * 100).toFixed(0) }}%</b>
          </div>
        </template>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 知识库管理（M17 全功能补齐）
 * 页面职责：统一管理企业知识库的配置（切分策略 / 向量后端 / 数据分级 / 访问白名单）、
 *           文档四路入库（本地上传 / 网页抓取 / 工作空间 / 第三方数据源）、切片与向量化健康度、
 *           检索测试台（关键词权重、重排前后对比、溯源定位）以及运维迁移入口。
 * 用户场景：知识运营人员盘点知识资产并调整切分与向量配置；开发者用检索测试台验证召回质量；
 *           运维人员观察向量后端健康状态并补偿存量向量。
 * 数据来源：后端可用时全部走 runtime.* 真实接口；不可用时回退 api.listKnowledge() 的本地 Mock 数据。
 * 关键交互：新建/编辑知识库、四路文档入库、切分预览、检索测试、失败重试、删除、重建索引、存量迁移。
 * 降级说明：向量后端不可用时后端自动回退内置内存实现，前端仅展示状态，不阻断检索。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import type { FileItem } from '@arco-design/web-vue'
import {
  IconBook,
  IconFile,
  IconInfoCircle,
  IconPlus,
  IconRefresh,
  IconSearch,
  IconStorage,
  IconThunderbolt,
  IconTool,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type {
  ChunkPreviewResult,
  ChunkStrategy,
  KnowledgeBase,
  KnowledgeDocView,
  KnowledgeHit,
  KnowledgeMigrateResult,
  KnowledgeRetrieveResult,
  KnowledgeSource,
  KnowledgeSourceItem,
  KnowledgeStats,
  VectorBackendStatus,
} from '@/types'

interface RetrievalHit {
  id: string
  kbName: string
  similarity: number
  text: string
  source: string
  chunkNo: number
  sourceType?: string
  sourceUri?: string
  pageFrom?: number
  pageTo?: number
  headingPath?: string
}

// 可见性决定数据分级：机密库仅授权角色可用，并在检索时强制记录审计
const VISIBILITIES: KnowledgeBase['visibility'][] = ['公开', '内部', '机密']
// 检索方式：与后端 KnowledgeService 的三种检索引擎口径一致
const RETRIEVALS: KnowledgeBase['retrieval'][] = ['混合检索', '向量检索', '关键词检索']
// 切分策略：固定窗口 / 按标题 / 语义 / 表格
const STRATEGIES: { value: ChunkStrategy; label: string }[] = [
  { value: 'fixed', label: '固定窗口' },
  { value: 'heading', label: '按标题分节' },
  { value: 'semantic', label: '语义段落' },
  { value: 'table', label: '表格切分' },
]

// 知识库全量列表：指标卡、表格与抽屉均复用该数据
const list = ref<KnowledgeBase[]>([])
// 表格加载标记，首次请求完成前展示骨架/占位
const loading = ref(true)
// 是否为后端真实模式：true 时新建/上传/检索均走后端，false 回退一期 Mock
const serverMode = ref(false)
// 支持的文件类型：由后端解析器注册表返回，用于上传提示
const fileTypes = ref<string[]>([])

/** 头部指标：知识库数、文档数、切片数与向量化完成率，用于评估知识资产健康度 */
const metrics = computed(() => {
  const total = list.value.length
  const docs = list.value.reduce((sum, k) => sum + k.docs, 0)
  const chunks = list.value.reduce((sum, k) => sum + k.chunks, 0)
  const vectorized = list.value.filter((k) => k.vectorized).length
  // 保留一位小数：完成率反映未完成向量化的知识库占比，便于运营安排补跑任务
  const vectorRate = total ? Math.round((vectorized / total) * 1000) / 10 : 0
  return { total, docs, chunks, vectorRate }
})

/** 切分策略中文名：列表与预览统一展示 */
function strategyLabel(value?: string): string {
  return STRATEGIES.find((s) => s.value === value)?.label ?? '固定窗口'
}

/** 来源类型中文名：区分本地上传、网页、工作空间与数据源 */
function sourceTypeLabel(type?: string): string {
  switch (type) {
    case 'url':
      return '网页抓取'
    case 'workspace':
      return '工作空间'
    case 'datasource':
      return '数据源'
    case 'seed':
      return '内置示例'
    default:
      return '本地上传'
  }
}

/* ---------------- 新建 / 编辑知识库 ---------------- */
// 新建/编辑弹窗可见性
const createVisible = ref(false)
// 编辑中的知识库 id：为空表示新建
const editingId = ref('')
// 提交中标记
const creating = ref(false)
// 知识库表单：M17 全量字段，编辑时由后端返回值回填
const createForm = reactive({
  name: '',
  description: '',
  department: '',
  retrieval: '混合检索' as KnowledgeBase['retrieval'],
  chunkStrategy: 'fixed' as ChunkStrategy,
  chunkSize: 500,
  chunkOverlap: 60,
  vectorBackend: 'memory' as 'memory' | 'milvus',
  visibility: '内部' as KnowledgeBase['visibility'],
  secretLevel: '内部' as '普通' | '内部' | '机密',
  allowedDepartments: '',
  allowedRoles: '',
})

/** 打开新建/编辑弹窗：传入已存在知识库即为编辑，字段全部回填 */
function openCreate(kb?: KnowledgeBase) {
  editingId.value = kb?.id ?? ''
  createForm.name = kb?.name ?? ''
  createForm.description = kb?.description ?? ''
  createForm.department = kb?.department ?? ''
  createForm.retrieval = kb?.retrieval ?? '混合检索'
  createForm.chunkStrategy = kb?.chunkStrategy ?? 'fixed'
  createForm.chunkSize = kb?.chunkSize ?? 500
  createForm.chunkOverlap = kb?.chunkOverlap ?? 60
  createForm.vectorBackend = kb?.vectorBackend ?? 'memory'
  createForm.visibility = kb?.visibility ?? '内部'
  createForm.secretLevel = kb?.secretLevel ?? '内部'
  createForm.allowedDepartments = kb?.allowedDepartments ?? ''
  createForm.allowedRoles = kb?.allowedRoles ?? ''
  createVisible.value = true
}

/** 切换切分策略：表格切分不适用重叠参数，自动归零避免脏配置 */
function onStrategyChange(value: unknown) {
  if (value === 'table') {
    createForm.chunkOverlap = 0
  }
}

/** 切换可见性：机密库默认密级同步为机密，减少漏配 */
function onVisibilityChange(value: unknown) {
  if (value === '机密') {
    createForm.secretLevel = '机密'
  }
}

/** 提交新建/编辑：名称必填，成功后刷新列表并关闭弹窗 */
async function submitCreate() {
  const name = createForm.name.trim()
  if (!name) {
    Message.warning('请填写知识库名称')
    return
  }
  creating.value = true
  try {
    if (serverMode.value) {
      const payload = {
        name,
        description: createForm.description.trim(),
        department: createForm.department.trim(),
        retrieval: createForm.retrieval,
        chunkStrategy: createForm.chunkStrategy,
        chunkSize: createForm.chunkSize,
        chunkOverlap: createForm.chunkOverlap,
        vectorBackend: createForm.vectorBackend,
        visibility: createForm.visibility,
        secretLevel: createForm.secretLevel,
        allowedDepartments: createForm.allowedDepartments.trim(),
        allowedRoles: createForm.allowedRoles.trim(),
      }
      // 编辑走 PUT 全量覆盖，新建走 POST 带默认值补齐
      if (editingId.value) {
        await runtime.updateKnowledgeBase(editingId.value, payload)
      } else {
        await runtime.createKnowledgeBase(payload)
      }
      list.value = await runtime.listKnowledgeBases()
      createVisible.value = false
      Message.success(`知识库「${name}」已${editingId.value ? '更新' : '创建'}`)
      return
    }
    list.value = await api.addKnowledge(name, createForm.visibility)
    createVisible.value = false
    Message.success(`知识库「${name}」已创建（演示模式）`)
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
  } finally {
    creating.value = false
  }
}

/** 删除知识库：后端模式下真实删除并刷新，Mock 模式仅提示 */
function removeKb(id: string) {
  const kb = list.value.find((k) => k.id === id)
  if (!kb) return
  if (!serverMode.value) {
    Message.warning('演示环境暂不支持删除，请连接后端服务后操作')
    return
  }
  Modal.confirm({
    title: '删除知识库',
    content: `确认删除「${kb.name}」？其文档与切片将一并清理，操作不可恢复。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      await runtime.deleteKnowledgeBase(id)
      list.value = await runtime.listKnowledgeBases()
      Message.success('知识库已删除')
    },
  })
}

/** 可见性配色：公开安全、机密高危、内部主色，和治理中心的数据分级口径保持一致 */
function visibilityClass(v: KnowledgeBase['visibility']): string {
  return v === '公开' ? 'success' : v === '机密' ? 'danger' : 'primary'
}

/** 文档状态配色：已完成绿色、失败红色、处理中橙色 */
function docStatusClass(status: string): string {
  return status === '已完成' ? 'success' : status === '失败' ? 'danger' : 'warning'
}

/** 转义 HTML：文档内容可能包含尖括号等字符，高亮前必须转义，避免 XSS */
function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/** 转义正则元字符：查询词可能包含 () [] 等符号 */
function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * 检索结果关键词高亮。
 * 先转义正文，再把查询词包装成 <mark>；查询词按空白与常见标点拆分，
 * 长度不足 2 的片段不参与高亮，避免单字造成满屏标记。
 */
function highlight(text: string): string {
  const safe = escapeHtml(text || '')
  const query = testForm.query.trim()
  if (!query) {
    return safe
  }
  const terms = Array.from(new Set([query, ...query.split(/[\s，。？！、；：,.;:!?]+/)]))
    .filter((term) => term.length >= 2)
    .sort((a, b) => b.length - a.length)
    .map(escapeRegExp)
  if (!terms.length) {
    return safe
  }
  return safe.replace(new RegExp(`(${terms.join('|')})`, 'gi'), '<mark>$1</mark>')
}

/* ---------------- 检索测试台 ---------------- */
// 检索测试抽屉可见性
const testVisible = ref(false)
// 当前测试的知识库；为 null 时抽屉只展示标题，不渲染表单
const testKb = ref<KnowledgeBase | null>(null)
// 测试台表单：问题、召回条数、关键词权重与三个实验开关
const testForm = reactive({
  query: '',
  topK: 5,
  keywordWeight: 0.4,
  rerankEnabled: true,
  compareRerank: false,
  includeVector: true,
})
// 检索中标记：控制按钮 loading
const searching = ref(false)
// 召回片段列表；为空时展示引导空态
const results = ref<RetrievalHit[]>([])
// 重排前快照：用于对比重排收益
const beforeRerank = ref<KnowledgeHit[]>([])
// 检索元信息：后端、引擎、扫描量等可观测数据
const searchMeta = ref<KnowledgeRetrieveResult | null>(null)
// 检索耗时，展示在命中数量旁
const costMs = ref(0)

/** 打开检索测试：清空上一次问题、命中结果与耗时，避免跨知识库串数据 */
function openTest(id: string) {
  testKb.value = list.value.find((k) => k.id === id) ?? null
  testForm.query = ''
  testForm.topK = 5
  // 关键词权重默认取库级配置，未配置时用后端默认 0.4
  testForm.keywordWeight = 0.4
  results.value = []
  beforeRerank.value = []
  searchMeta.value = null
  costMs.value = 0
  testVisible.value = true
}

/** 命中片段转视图：补齐溯源字段，供模板直接渲染 */
function toHitViews(hits: KnowledgeHit[]): RetrievalHit[] {
  return hits.map((h) => ({
    id: `${h.kbId}-${h.docId}-${h.chunkNo}`,
    kbName: h.kbName,
    similarity: h.similarity,
    text: h.text,
    source: h.docName,
    chunkNo: h.chunkNo,
    sourceType: h.sourceType,
    sourceUri: h.sourceUri,
    pageFrom: h.pageFrom,
    pageTo: h.pageTo,
    headingPath: h.headingPath,
  }))
}

/** 执行检索测试：按测试台参数调用真实检索接口，回填命中、重排快照与元信息 */
async function runSearch() {
  const kb = testKb.value
  const query = testForm.query.trim()
  if (!kb) return
  if (!query) {
    Message.warning('请输入需要检索的问题')
    return
  }
  searching.value = true
  results.value = []
  beforeRerank.value = []
  searchMeta.value = null
  // 后端模式：调用真实知识库检索，返回带引用来源与溯源信息的命中片段
  if (serverMode.value) {
    try {
      const res = await runtime.retrieveKnowledge({
        query,
        kbIds: [kb.id],
        topK: testForm.topK,
        keywordWeight: testForm.keywordWeight,
        rerankEnabled: testForm.rerankEnabled,
        compareRerank: testForm.compareRerank,
        includeVector: testForm.includeVector,
      })
      searchMeta.value = res
      results.value = toHitViews(res.hits)
      beforeRerank.value = res.beforeRerank ?? []
      costMs.value = res.costMs
    } catch (e) {
      Message.error((e as Error).message || '检索失败')
    } finally {
      searching.value = false
    }
    return
  }
  // 模拟检索耗时，让加载态与真实网关行为一致
  await new Promise((resolve) => setTimeout(resolve, 700))
  // 模拟召回内容：分别覆盖制度条文、实施细则与历史案例三类典型命中，便于演示引用效果
  const snippets = [
    `根据《${kb.name}》相关规定：${query} 应按照「申请—归口审核—执行—留痕」四步完成，涉及高风险动作时须补充人工确认记录。`,
    `《${kb.name}》实施细则指出：同类事项由${kb.department}统一归口，跨部门协作需在流程中明确责任人与完成时限，并保留审批凭证。`,
    `历史执行案例：针对「${query}」，建议先查阅最新版本制度与权限矩阵，再按标准化模板提交材料，避免因版本过期导致驳回。`,
  ]
  // 固定相似度与切片号样例：相似度越高排序越靠前，用于直观展示召回质量
  const similarities = [0.932, 0.887, 0.824]
  const chunkNos = [128, 346, 512]
  results.value = snippets.map((text, i) => ({
    id: `${kb.id}-hit-${i}`,
    kbName: kb.name,
    similarity: similarities[i] ?? 0.8,
    text,
    source: `${kb.department}-${kb.name}-${i + 1}.pdf`,
    chunkNo: chunkNos[i] ?? 0,
    pageFrom: i + 1,
    pageTo: i + 2,
    headingPath: `第${i + 1}章 / 总则`,
  }))
  costMs.value = 640 + Math.floor(Math.random() * 180)
  searching.value = false
}

/* ---------------- 详情 ---------------- */
// 详情抽屉可见性
const detailVisible = ref(false)
// 详情抽屉展示的知识库快照
const detailKb = ref<KnowledgeBase | null>(null)
// 重建索引中标记
const reindexing = ref(false)

// 描述列表数据：把知识库字段整理成标签/值结构，避免模板里堆叠取值逻辑
const detailRows = computed(() => {
  const kb = detailKb.value
  if (!kb) return []
  return [
    { label: '归属部门', value: kb.department },
    { label: '负责人', value: kb.owner },
    { label: '文档 / 切片', value: `${kb.docs} 篇 / ${kb.chunks.toLocaleString()} 段` },
    { label: '检索方式', value: kb.retrieval },
    { label: '切分策略', value: `${strategyLabel(kb.chunkStrategy)}（${kb.chunkSize ?? 500}/${kb.chunkOverlap ?? 0}）` },
    { label: '向量后端', value: kb.vectorBackend === 'milvus' ? 'Milvus' : '内置内存' },
    { label: '可见性 / 密级', value: `${kb.visibility} / ${kb.secretLevel ?? '内部'}` },
    { label: '授权部门', value: kb.allowedDepartments || '不限' },
    { label: '授权角色', value: kb.allowedRoles || '不限' },
    { label: '绑定智能体', value: `${kb.boundAgents} 个` },
    { label: '累计检索', value: `${kb.retrieveCount ?? 0} 次 / 命中 ${kb.hitCount ?? 0} 次` },
    { label: '更新时间', value: kb.updatedAt },
  ]
})

/** 打开详情抽屉：从列表定位知识库，用于查看向量化进度与基础属性 */
function openDetail(id: string) {
  detailKb.value = list.value.find((k) => k.id === id) ?? null
  detailVisible.value = true
}

/** 重建索引：按当前切分策略重切并重新向量化，dryRun=false 真实写库 */
async function runReindex(kbId: string) {
  reindexing.value = true
  try {
    const res = await runtime.reindexKnowledge(kbId, { dryRun: false })
    Message.success(res.message || '重建索引已提交')
    list.value = await runtime.listKnowledgeBases()
  } catch (e) {
    Message.error((e as Error).message || '重建索引失败')
  } finally {
    reindexing.value = false
  }
}

/* ---------------- 文档管理 ---------------- */
// 文档抽屉可见性
const docVisible = ref(false)
// 当前管理的知识库
const docKb = ref<KnowledgeBase | null>(null)
// 文档列表
const docList = ref<KnowledgeDocView[]>([])
// 入库方式页签：upload / url / workspace / datasource / preview
const ingestTab = ref('upload')
// 待上传文件列表（a-upload 受控）
const pendingFiles = ref<FileItem[]>([])
// 上传中标记
const uploading = ref(false)
// 其他入库方式请求中标记
const ingesting = ref(false)
// 本次入库使用的切分策略，默认跟随知识库配置
const ingestStrategy = ref<ChunkStrategy>('fixed')
// 网页抓取表单
const urlForm = reactive({ url: '', title: '' })
// 工作空间接入表单
const workspaceForm = reactive({ path: '' })
// 数据源清单与当前选中项
const sources = ref<KnowledgeSource[]>([])
const sourceItems = ref<KnowledgeSourceItem[]>([])
const dsForm = reactive({ code: '', params: {} as Record<string, string>, itemId: '' })
// 数据源条目加载中
const dsLoading = ref(false)
// 切分预览表单与结果
const previewForm = reactive({ content: '', strategy: 'fixed' as ChunkStrategy })
const previewResult = ref<ChunkPreviewResult | null>(null)
const previewLoading = ref(false)

// 当前选中的数据源定义：用于渲染动态参数表单
const currentSource = computed(() => sources.value.find((s) => s.code === dsForm.code) ?? null)

/** 打开文档抽屉：后端模式下拉取文档列表与数据源清单，Mock 模式仅展示提示 */
async function openDocs(id: string) {
  const kb = list.value.find((k) => k.id === id) ?? null
  docKb.value = kb
  docList.value = []
  pendingFiles.value = []
  sourceItems.value = []
  previewResult.value = null
  ingestTab.value = 'upload'
  ingestStrategy.value = kb?.chunkStrategy ?? 'fixed'
  urlForm.url = ''
  urlForm.title = ''
  workspaceForm.path = ''
  dsForm.code = ''
  dsForm.params = {}
  dsForm.itemId = ''
  docVisible.value = true
  if (serverMode.value) {
    try {
      docList.value = await runtime.listKnowledgeDocs(id)
      sources.value = await runtime.listKnowledgeSources()
    } catch (e) {
      Message.error((e as Error).message || '文档列表加载失败')
    }
  }
}

/** 刷新文档状态：异步入库完成后可看到切片数与最终状态 */
async function refreshDocs() {
  if (!docKb.value) return
  try {
    docList.value = await runtime.listKnowledgeDocs(docKb.value.id)
    list.value = await runtime.listKnowledgeBases()
  } catch (e) {
    Message.error((e as Error).message || '文档列表刷新失败')
  }
}

/** 入库成功统一后处理：刷新文档与知识库列表，并延时补刷一次以看到异步入库最终状态 */
function afterIngest(name: string) {
  Message.success(`「${name}」已提交，后台正在解析与向量化`)
  refreshDocs()
  // 异步入库通常在数秒内完成，延时补刷一次让用户看到最终状态
  setTimeout(() => {
    refreshDocs()
  }, 1800)
}

/** 选择文件：a-upload 受控模式，仅保留最新一个 */
function onFilePick(_fileList: FileItem[], fileItem: FileItem) {
  pendingFiles.value = fileItem ? [fileItem] : []
}

/** 本地上传：multipart 提交，服务端按扩展名路由解析器 */
async function submitFileUpload() {
  const kb = docKb.value
  if (!kb) return
  if (!serverMode.value) {
    Message.warning('演示环境未接入文档管理，请连接后端服务后操作')
    return
  }
  const file = pendingFiles.value[0]?.file
  if (!file) {
    Message.warning('请先选择要上传的文件')
    return
  }
  uploading.value = true
  try {
    await runtime.uploadKnowledgeFile(kb.id, file, { chunkStrategy: ingestStrategy.value })
    pendingFiles.value = []
    afterIngest(file.name)
  } catch (e) {
    Message.error((e as Error).message || '上传失败')
  } finally {
    uploading.value = false
  }
}

/** 网页抓取入库：后端同步抓取、解析并切分 */
async function submitUrl() {
  const kb = docKb.value
  if (!kb) return
  if (!urlForm.url.trim()) {
    Message.warning('请填写网页地址')
    return
  }
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeUrl(kb.id, {
      url: urlForm.url.trim(),
      title: urlForm.title.trim() || undefined,
      chunkStrategy: ingestStrategy.value,
    })
    urlForm.url = ''
    urlForm.title = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '网页抓取失败')
  } finally {
    ingesting.value = false
  }
}

/** 工作空间接入：直接引用工作空间已有文件，避免重复上传 */
async function submitWorkspace() {
  const kb = docKb.value
  if (!kb) return
  if (!workspaceForm.path.trim()) {
    Message.warning('请填写工作空间文件路径')
    return
  }
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeWorkspace(kb.id, {
      path: workspaceForm.path.trim(),
      chunkStrategy: ingestStrategy.value,
    })
    workspaceForm.path = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '工作空间接入失败')
  } finally {
    ingesting.value = false
  }
}

/** 切换数据源：清空条目与参数，并按默认值初始化必填参数 */
function onSourceChange(code: unknown) {
  sourceItems.value = []
  dsForm.itemId = ''
  dsForm.params = {}
  const src = sources.value.find((s) => s.code === code)
  if (src) {
    src.params.forEach((p) => {
      dsForm.params[p.key] = p.defaultValue ?? ''
    })
  }
}

/** 加载数据源条目：参数齐全后由适配器返回可选条目 */
async function loadSourceItems() {
  if (!dsForm.code) {
    Message.warning('请先选择数据源')
    return
  }
  const missing = (currentSource.value?.params ?? []).filter(
    (p) => p.required && !dsForm.params[p.key]?.trim()
  )
  if (missing.length) {
    Message.warning(`请填写参数：${missing.map((p) => p.label).join('、')}`)
    return
  }
  dsLoading.value = true
  try {
    sourceItems.value = await runtime.listKnowledgeSourceItems(dsForm.code, dsForm.params)
    if (!sourceItems.value.length) {
      Message.warning('该数据源下没有可接入的条目')
    }
  } catch (e) {
    Message.error((e as Error).message || '条目加载失败')
  } finally {
    dsLoading.value = false
  }
}

/** 接入数据源选中条目 */
async function submitDatasource() {
  const kb = docKb.value
  if (!kb || !dsForm.itemId) return
  ingesting.value = true
  try {
    const doc = await runtime.uploadKnowledgeDatasource(kb.id, {
      sourceCode: dsForm.code,
      // itemId 存放条目 uri，后端按 uri 精确定位要接入的对象
      itemUri: dsForm.itemId,
      params: dsForm.params,
      chunkStrategy: ingestStrategy.value,
    })
    dsForm.itemId = ''
    afterIngest(doc.fileName)
  } catch (e) {
    Message.error((e as Error).message || '数据源接入失败')
  } finally {
    ingesting.value = false
  }
}

/** 切分预览：不落库，仅返回切片结果，便于上传前验证策略 */
async function runPreview() {
  if (!previewForm.content.trim()) {
    Message.warning('请粘贴需要预览的正文')
    return
  }
  previewLoading.value = true
  try {
    previewResult.value = await runtime.previewKnowledgeChunks({
      content: previewForm.content,
      strategy: previewForm.strategy,
      limit: 20,
    })
  } catch (e) {
    Message.error((e as Error).message || '切分预览失败')
  } finally {
    previewLoading.value = false
  }
}

/** 重试解析：仅失败文档可重试，后端按来源重新抓取原始内容 */
async function retryDoc(doc: KnowledgeDocView) {
  if (!docKb.value) return
  try {
    await runtime.retryKnowledgeDoc(docKb.value.id, doc.id)
    Message.success('已重新提交解析')
    refreshDocs()
  } catch (e) {
    Message.error((e as Error).message || '重试失败')
  }
}

/** 删除文档：先删向量再删切片，需二次确认 */
function removeDoc(doc: KnowledgeDocView) {
  if (!docKb.value) return
  const kbId = docKb.value.id
  Modal.confirm({
    title: '删除文档',
    content: `确认删除「${doc.fileName}」？其切片与向量将一并清理。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      await runtime.deleteKnowledgeDoc(kbId, doc.id)
      Message.success('文档已删除')
      refreshDocs()
    },
  })
}

/** 打开来源链接：网页与数据源文档可回溯原始地址 */
function openUri(uri?: string) {
  if (!uri) return
  window.open(uri, '_blank', 'noopener')
}

/* ---------------- 运维与迁移 ---------------- */
// 运维抽屉可见性
const opsVisible = ref(false)
// 统计看板数据
const stats = ref<KnowledgeStats | null>(null)
// 向量后端状态
const vectorStatus = ref<VectorBackendStatus | null>(null)
// 迁移表单：默认演练，避免误写生产向量库
const migrateDryRun = ref(true)
const migrating = ref(false)
const migrateResult = ref<KnowledgeMigrateResult | null>(null)

/** 打开运维抽屉：并行拉取统计看板与向量后端状态 */
async function openOps() {
  opsVisible.value = true
  migrateResult.value = null
  await Promise.all([loadStats(), loadVectorStatus()])
}

/** 加载统计看板 */
async function loadStats() {
  try {
    stats.value = await runtime.getKnowledgeStats()
  } catch (e) {
    Message.error((e as Error).message || '统计看板加载失败')
  }
}

/** 加载向量后端状态 */
async function loadVectorStatus() {
  try {
    vectorStatus.value = await runtime.getKnowledgeVectorStatus()
  } catch (e) {
    Message.error((e as Error).message || '向量后端状态加载失败')
  }
}

/** 迁移演练开关 */
function onDryRunChange(v: unknown) {
  migrateDryRun.value = !!v
}

/** 执行存量向量迁移：批量补齐缺失向量并写入向量库 */
async function runMigrate() {
  migrating.value = true
  try {
    migrateResult.value = await runtime.migrateKnowledgeVectors({ dryRun: migrateDryRun.value })
    Message.success(migrateResult.value.message || '迁移完成')
    await Promise.all([loadStats(), loadVectorStatus()])
    list.value = await runtime.listKnowledgeBases()
  } catch (e) {
    Message.error((e as Error).message || '迁移失败')
  } finally {
    migrating.value = false
  }
}

// 首次进入拉取知识库列表；后端可用时走真实接口，否则回退一期 Mock
onMounted(async () => {
  loading.value = true
  try {
    serverMode.value = await runtimeAvailable()
    if (serverMode.value) {
      list.value = await runtime.listKnowledgeBases()
      // 文件类型清单用于上传提示，失败不影响主流程
      fileTypes.value = await runtime.listKnowledgeFileTypes().catch(() => [])
    } else {
      list.value = await api.listKnowledge()
    }
  } catch (e) {
    Message.error((e as Error).message || '知识库列表加载失败')
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.test-wrap {
  padding-bottom: 8px;
}
.cite-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.cite-item b {
  font-size: 12.5px;
}
.cite-item p {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0;
}
.cite-item :deep(mark) {
  background: var(--warning-bg);
  color: inherit;
  padding: 0 1px;
  border-radius: 2px;
}
.error-text {
  color: #f53f3f;
  font-size: 11.5px;
}
.ok-text {
  color: #00b42a;
}
.detail-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 12px;
}
.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 16px;
}
.test-ctrl {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 12px;
}
.ctrl-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.test-switch {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  flex-wrap: wrap;
}
.meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.uri-text {
  word-break: break-all;
  opacity: 0.8;
}
.rerank-box {
  margin-top: 12px;
}
.rerank-line {
  padding: 2px 0;
}
.preview-text {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0 0;
  white-space: pre-wrap;
}
.doc-acts {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 6px;
  font-size: 12px;
}
.ds-param {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.ds-param > span {
  width: 120px;
  flex: none;
}
.req {
  color: #f53f3f;
  margin-left: 2px;
}
.ops-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.ops-card {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
}
.ops-card .k {
  font-size: 12px;
  color: var(--ink-2);
}
.ops-card .v {
  font-size: 18px;
  font-weight: 600;
  margin-top: 4px;
}
.kv {
  display: flex;
  justify-content: space-between;
  padding: 4px 0;
  border-bottom: 1px dashed var(--line-2);
}
.kv:last-child {
  border-bottom: none;
}
.migrate-box {
  border: 1px solid var(--line-2);
  border-radius: 8px;
  padding: 8px 10px;
  background: var(--fill-1);
}
.bar.thin {
  height: 4px;
}
.mr8 {
  margin-right: 8px;
}
.ml16 {
  margin-left: 16px;
}
</style>
