# 万象智合（OmniSynth）二期开发任务清单

| 项目 | 内容 |
|------|------|
| **文档名称** | 二期开发任务清单 |
| **文档版本** | V1.0 |
| **编制日期** | 2026-12-11 |
| **需求基线** | 《[PRD-万象智合OmniSynth二期产品需求文档](PRD-万象智合OmniSynth二期产品需求文档.md)》V2.0（唯一权威来源） |
| **清单范围** | 仅列**研发交付任务**；运维/环境实例准备（K8s、MinIO、Milvus、Keycloak/Vault/OPA）不在本清单，按 PRD 附录E 降级策略处理，资源就绪后无感切换 |
| **颗粒度** | 模块级：一条任务 = 一个可独立交付、可独立验收的功能点或技术动作 |
| **数据一体约束** | 扩展型模块（M3/M7/M8/M9/M10/M12）严禁新建并行表/并行页面，须过「数据一体专项验收」（PRD 第 4.5 节、第 10 章） |

> **使用说明**：本清单按 PRD 第 8 章六批次编排（每批 4 周，W1-W24 对应一期 PRD 的 W13-W36 周期口径）。批次内任务按「先改既有实体 → 再扩接口 → 再扩页面 → 最后横切」顺序执行。每条任务给出**代码落点**（后端业务域、前端 views 模块）与**验收口径**，可直接转为开发工单。

---

## 目录

- [0. 任务总览](#0-任务总览)
- [1. 批次一：地基（W1-W4）](#1-批次一地基w1-w4)
- [2. 批次二：执行主链 + 知识库（W5-W8）](#2-批次二执行主链--知识库w5-w8)
- [3. 批次三：组件升技能（W9-W12）](#3-批次三组件升技能w9-w12)
- [4. 批次四：自动化 + P1 体验（W13-W16）](#4-批次四自动化--p1-体验w13-w16)
- [5. 批次五：生态与运营（W17-W20）](#5-批次五生态与运营w17-w20)
- [6. 批次六：进化闭环（W21-W24）](#6-批次六进化闭环w21-w24)
- [7. 跨模块优化项（O1-O12）](#7-跨模块优化项o1-o12)
- [8. 全局横切任务](#8-全局横切任务)
- [9. 统计与开工前检查](#9-统计与开工前检查)

---

## 0. 任务总览

| 批次 | 周期 | 模块 | 任务数 | 里程碑 |
|------|------|------|--------|--------|
| 批次一 | W1-W4 | M1 沙箱与工作空间、M14 安全围栏 | 21 | 沙箱可分配、文件可管理、四道安全闸就位 |
| 批次二 | W5-W8 | M2 通用任务运行时、M5 多模态、M17 知识库（P0 全量） | 44 | 一句话任务端到端交付、知识库完整可用 |
| 批次三 | W9-W12 | M3 技能体系（扩展组件中心） | 16 | 技能可上架、可 @指定、原子库真实执行 |
| 批次四 | W13-W16 | M7 调度、M4 记忆、M6 模板与专家、M15 灰度、M16 生产化 | 45 | 任务可定时、越用越懂用户、灰度可放量、降级项生产化 |
| 批次五 | W17-W20 | M8 连接器、M9 评测、M10 可观测、M11 发布渠道、M12 广场运营 | 34 | 生态闭环成型、全程可追溯、渠道可嵌入外部 |
| 批次六 | W21-W24 | M13 数据回流、全部 P2 收尾项 | 6 | 调优闭环打通、P2 增强收尾 |
| 横切 | 贯穿 | O1-O12 优化项 + 文档/版本/门禁 | 14 | 每批次同步文档、打 tag |

**优先级分布**：P0 共 104 条、P1 共 60 条、P2 共 15 条（合计 179 条，含 14 条横切）。

> **当前进度（v2.17.0）**：179 条任务全部落地，O1-O12 跨模块优化项 12/12 已完成。后端全量单测 **713 例全绿**，前端 `vue-tsc --noEmit` 零错误。已在 192.168.0.5 完成部署与端到端验收（健康检查、OpenAPI 匿名下载、连接器目录、微调闭环与 `sync-eval`）。各模块落地记录见对应章节末尾的「落地记录」小节。

> 任务编号规则：`T-模块-序号`，如 `T-M1-03`；P2 收尾项与跨模块优化项单独编号。

---

## 1. 批次一：地基（W1-W4）

> 并行两线：线A 沙箱与工作空间（M1）／线B 安全围栏（M14）。**M1 必须最先完成**，否则 M2/M17/M3 均无法执行。

### 1.1 M1 执行沙箱与工作空间文件中心（P0）

**后端落点**：新增业务域 `com.omnisynth.sandbox`（`SandboxController` / `WorkspaceController` / `SandboxService` / `WorkspaceService`）
**前端落点**：`omnisynth-portal/src/views/work/MyWorkView.vue` 扩展 + 新增 `views/workspace/`

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M1-01 | 新建 `sandbox` / `workspace` / `workspace_file` 三张表（外键 tenantId/userId） | P0 | `resources/db/migration` | 无 | 建表脚本可重复执行，含索引 |
| T-M1-02 | `SandboxService` 沙箱分配：K8s Job + gVisor(runsc) 动态创建 Pod | P0 | `sandbox/SandboxService` | 无（无 K8s 时降级） | 分配成功率 ≥99%；无 K8s 时降级 Docker 且返回降级标记 |
| T-M1-03 | 资源限额：CPU/内存/时长/磁盘 按租户可配 | P0 | `sandbox/SandboxService` + `OmniProperties` | T-M1-02 | 超限沙箱被强制终止并留审计 |
| T-M1-04 | 沙箱状态机：排队中→连接中→运行中→已回收，SSE 实时推送 | P0 | `sandbox/SandboxController`（SSE） | T-M1-02 | 状态流转无跳跃、前端 3s 内可见 |
| T-M1-05 | 空闲超时自动回收 + 僵尸沙箱巡检（`@Scheduled`） | P0 | `sandbox/SandboxReaper` | T-M1-04 | 回收后工作空间数据零丢失 |
| T-M1-06 | 异常恢复：容器重建 + 数据卷保留 + 完整性检查 | P0 | `sandbox/SandboxService.recover()` | T-M1-05 | 重建失败可重试；完整性校验不通过则中止并告警 |
| T-M1-07 | 工作空间目录管理：每用户/项目一个目录，MinIO 持久化（未配置降级本地文件系统） | P0 | `workspace/WorkspaceService` | T-M1-01 | 存储后端可切换、路径按租户隔离 |
| T-M1-08 | 文件管理 API：上传（多文件/文件夹）、下载、移动、重命名、删除、搜索 | P0 | `workspace/WorkspaceController` | T-M1-07 | 单测覆盖全 CRUD；跨租户访问返回 403 |
| T-M1-09 | 前端文件中心页面：列表/网格切换、面包屑、上传进度、删除二次确认 | P0 | `views/workspace/` | T-M1-08 | 交互与 PRD 6.1 操作逻辑一致 |
| T-M1-10 | 产物归档：任务产出文件自动写入对应工作空间目录 | P0 | `workspace/WorkspaceService.archive()` | T-M1-08、M2 | 产物命名规范统一、可在文件中心预览 |
| T-M1-11 | `@文件` 引用语法解析（对话/任务输入，多文件连续引用） | P0 | `workspace/FileRefParser` | T-M1-08 | 解析结果回给运行时可读列表；失配时明确提示 |
| T-M1-12 | 文件预览（图片/PDF/文本/Markdown） | P0 | `views/workspace/` | T-M1-09 | 预览不下载整包、大文件分片加载 |
| T-M1-13 | 沙箱网络出口白名单 + 私网/回环拦截 | P0 | `sandbox/SandboxNetworkPolicy` | T-M1-02 | 拦截命中率 100%，拦截写审计 |
| T-M1-14 | 禁用远程控制类软件与端口（黑名单） | P0 | `sandbox/SandboxNetworkPolicy` | T-M1-13 | 清单内程序/端口不可用 |
| T-M1-15 | 知识库 ↔ 工作空间双向打通：文件一键入库、知识库文档复制到工作空间 | P1 | `workspace/WorkspaceService` | **M17 解析管线（W5 后）** | 入库复用 M17 管线，不另建解析器 |

**落地记录（M1 全部 15 条完成）**

| 归属 | 落地位置 | 说明 |
|------|---------|------|
| 后端沙箱 | `com.omnisynth.sandbox`（`SandboxService`、`SandboxController`、`SandboxReaper`、`SandboxNetworkPolicy`、`CommandGuard`） | K8s Job + gVisor 分配，无 K8s 时降级 Docker 并回传降级标记；CPU/内存/时长/磁盘按租户限额，超限强杀并写审计；状态机 排队中→连接中→运行中→已回收 经 SSE 推送；空闲超时 + 僵尸巡检 `@Scheduled` 回收，容器重建保留数据卷 |
| 工作空间 | `com.omnisynth.workspace`（`WorkspaceService`、`WorkspaceController`、`FileRefParser`） | 每用户/项目一个目录，MinIO 持久化，未配置时降级本地文件系统；上传/下载/移动/重命名/删除/搜索全 CRUD 且跨租户拦截；任务产物 `archive()` 自动归档；`@文件` 多文件连续引用解析 |
| 前端 | `views/workspace/FileCenterView.vue`、`views/workspace/SandboxView.vue` | 列表/网格双视图、面包屑、多文件上传进度、删除二次确认；图片 / PDF / 文本 / Markdown 内联预览 |
| 双向打通（T-M1-15） | `KnowledgeService.uploadWorkspace()` + `KnowledgeService.exportToWorkspace()`；路由 `POST /api/v1/knowledge-bases/{id}/documents/workspace`（工作空间 → 知识库）、`POST /{id}/documents/export-workspace`（知识库 → 工作空间） | 入库经 `SourceRegistry.require("workspace")` 适配器取文件内容后交 `ingestParsed(...)`，**完全复用 M17 解析管线，未新建解析器、未新建表**；反向回写按 seq 拼接切片生成 `.txt`（文件头标注来源库与文档），支持指定空间/目录与 `overwrite`，逐条独立返回 `exported/skipped/failed`。前端入口：知识库侧 `KnowledgeDocDrawer.vue` 的「工作空间」入库页签 + 「回写工作空间」链接；工作空间侧 `FileCenterView.vue` 列表操作列与网格卡片新增「入库」，弹窗选择目标知识库后调 `uploadKnowledgeWorkspace(kbId, { path })` |
| 验证 | `mvn -o test` 全量回归全绿；`npx vue-tsc --noEmit` 通过 | 前端本次为纯入口编排改动，解析/切分/向量化逻辑全部在后端且有既有单测覆盖 |

### 1.2 M14 安全围栏全生命周期强化（P0，贯穿）

**后端落点**：`com.omnisynth.governance`（复用 `SensitiveWordEntity`/`RiskEventEntity`/`AuditEntity`）
**前端落点**：`views/govern/GovernView.vue` 扩展

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M14-01 | 输入侧：提示词注入检测（规则 + 模型双路） | P0 | `governance/PromptInjectionDetector` | 无 | 拦截有效率 ≥95%，命中写 `RiskEventEntity` |
| T-M14-02 | 输入侧：敏感词前置拦截（复用一期词库，不新建表） | P0 | `governance/SensitiveWordFilter` | 无 | 词库变更即时生效 |
| T-M14-03 | 执行侧：危险命令拦截（rm -rf / curl\|sh / 提权等） | P0 | `sandbox/CommandGuard` | T-M1-02 | 黑名单命令 100% 拦截并记 trace |
| T-M14-04 | 执行侧：工具调用参数 JSON Schema 校验 | P0 | `mcp/ToolParamValidator` | 无 | 不合规参数拒绝执行并返回结构化错误 |
| T-M14-05 | 输出侧：产物内容检测（敏感信息/违规内容） | P0 | `governance/OutputGuard` | 无 | 违规产物阻断交付并告警 |
| T-M14-06 | 输出侧：外部发送类动作强制 HITL 确认 | P0 | `engine/HitlTaskEntity` 复用 | M2 | 人工确认率 100%，不可绕过 |

---

## 2. 批次二：执行主链 + 知识库（W5-W8）

> 并行两线：M2 任务运行时 ／ M17 知识库（P0 刚性，**一次全量交付不分期**）。M5 跟随 M2 交付。

### 2.1 M2 通用任务智能体运行时（P0）

**后端落点**：新增业务域 `com.omnisynth.planner`（`TaskAgentController` / `PlannerService` / `TaskExecutor`）
**前端落点**：新增 `views/task/`（任务创建、计划预览、执行时间轴、产物面板）

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M2-01 | 任务实体与状态机（沿用 `ExecutionEntity`/`ExecutionNodeEntity`，禁止新执行表） | P0 | `planner/` + 既有 `engine` | T-M1 完成 | 每 step = 一个执行节点，数据一体验收通过 |
| T-M2-02 | Planner：任务拆解为带依赖的结构化步骤计划 | P0 | `planner/PlannerService`（提示词模板化） | T-M2-01 | 计划含步骤/依赖/所需技能；非结构化输出降级纯文本不入库 |
| T-M2-03 | 计划预览与干预 API（确认/修改/重排） | P0 | `planner/TaskAgentController` | T-M2-02 | 用户确认后才进入执行 |
| T-M2-04 | Executor：逐步执行，每步调工具/技能/模型，输出中间结果 | P0 | `planner/TaskExecutor` | T-M2-03、M1 沙箱 | 断步可恢复 |
| T-M2-05 | 内置工具集：文件读写、沙箱内代码执行、网页抓取、图表生成、文档生成 | P0 | `planner/tools/` | T-M1-10 | 五类工具在真实环境跑通 |
| T-M2-06 | 步骤流可视化（SSE 流式推送计划/进度/每步输入输出） | P0 | `planner` SSE + `views/task/` | T-M2-04 | 前端 1s 内滚动可见；断线重连可续 |
| T-M2-07 | 控制闸：最大步数 / Token 预算 / 超时上限，触顶停止并汇报 | P0 | `planner/TaskBudgetGuard` | T-M2-04 | 触顶有明确结论，不静默中断 |
| T-M2-08 | 人工确认（HITL）：高风险步骤强制确认，复用一期 `HitlTaskEntity` | P0 | `planner` + `engine` | T-M14-06 | 高风险动作确认率 100% |
| T-M2-09 | 失败处理：指数退避重试 → 降级方案 → 人工介入 | P0 | `planner/TaskExecutor` | T-M2-04 | 重试次数与降级路径可见 |
| T-M2-10 | 产物交付：结果落工作空间 + 一键下载 | P0 | `planner` + `workspace` | T-M1-10 | 产物可预览可下载，命名规范统一 |
| T-M2-11 | 任务编辑：同任务内编辑重跑当前阶段，产物在原文件上修改 | P1 | `planner/TaskAgentController` | T-M2-10 | 重跑不产生重复产物 |
| T-M2-12 | 任务分支：从已完成任务派生分支，继承记忆与工作空间文件 | P1 | `planner/TaskBranchService` | T-M2-11、M4 | 分支与父任务 lineage 可追溯 |
| T-M2-13 | 断点续跑：中断任务从断点恢复 | P1 | `planner/TaskExecutor` | T-M2-09 | 恢复后不重复已成功步骤 |
| T-M2-14 | 编排中心入口改造：流程编排 + 自主规划双模式（O2） | P1 | `views/create/WorkflowListView.vue` + `planner` | T-M2-03 | 两模式共用执行链路 |

**落地记录（v2.16.0 / v2.17.0 补齐）**

- T-M2-07 超时闸 → `planner/TaskBudgetGuard` 新增 `GATE_TIMEOUT` 结论码与 `checkTimeout()`：除步数、Token 外，按 `budget.timeoutSeconds` 判定是否超时，触顶返回结构化结论而非中断。
- T-M2-09 失败处理 → `planner/TaskExecutor` 在「模型调用后」与「工具 dispatch 后」两处复查超时，超时即按失败链路走；`TaskPlan.PlanStep` 新增 `HitlPolicy(boolean escalateOnFailure)` 字段（含兼容构造器与 `hitlPolicyOrNone()`），`TaskExecutionState.registerFailureHitl` 登记升级人工，实现「重试 → 降级 → 人工介入」三段可见。
- 单测：`TaskBudgetGuardTest`(10)。

### 2.2 M5 多模态输入（P0）

**后端落点**：`com.omnisynth.chat`（复用 `ChatSessionEntity`/`ChatMessageEntity`，消息体加多模态 content）
**前端落点**：`views/work/` 对话输入区

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M5-01 | 消息体升级为多模态 content 数组（text/image/file/audio） | P0 | `chat/ChatMessageEntity` 加字段 | 无 | 存量消息平滑兼容（数据一体验收） |
| T-M5-02 | 多文件输入：本地文件先上传工作空间再 `@` 引用 | P0 | `chat` + `workspace` | T-M1-08 | 多文件连续引用正确解析 |
| T-M5-03 | 截图提问：浏览器内截图 / 剪贴板粘贴图片 | P0 | `views/work/` | T-M5-01 | 图片随消息上送，模型不支持时明确提示 |
| T-M5-04 | 语音输入：Web Speech / ASR 服务，中英双语，实时回显去语气词 | P0 | `chat/AsrService` + 前端 | T-M5-01 | ASR 已配置可用率 ≥98%；未配置降级浏览器识别 |
| T-M5-05 | 输入校验：文件大小上限、类型白名单、输入配额 | P0 | `chat/InputValidator` | T-M5-02 | 超限给出结构化错误，不静默失败 |

### 2.3 M17 知识库全功能补齐（P0，刚性，不分期）

**后端落点**：`com.omnisynth.knowledge`（扩展 `KnowledgeController`/`KnowledgeService`；新增 `MilvusVectorRetriever`/`RerankService`/解析管线）
**前端落点**：`views/create/KnowledgeView.vue` 扩展 + 新增检索测试台页面

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M17-01 | 扩展 `KnowledgeDocEntity`（解析状态机、来源类型）、`KnowledgeChunkEntity`（向量/BM25 双字段、页码位置） | P0 | `knowledge/entity/` | 无 | 存量三表平滑加字段，不新建知识库表 |
| T-M17-02 | 异步解析队列骨架（上传即返回「处理中→已完成/失败」） | P0 | `knowledge/ParseJob` | T-M17-01 | 中途失败可见原因并可重试 |
| T-M17-03 | 文本/Markdown 解析器 | P0 | `knowledge/parser/` | T-M17-02 | 保留原始行序 |
| T-M17-04 | PDF 解析（PDFBox）+ 扫描件 OCR（Tesseract，未装则提示降级） | P0 | `knowledge/parser/PdfParser` | T-M17-02 | 保留页码、表格、内嵌图片元信息 |
| T-M17-05 | DOCX / XLSX / PPTX 结构化解析（POI） | P0 | `knowledge/parser/OfficeParser` | T-M17-02 | 保留标题层级、表格结构 |
| T-M17-06 | URL 网页抓取入库（正文抽取 + 去噪） | P0 | `knowledge/parser/UrlParser` | T-M17-02 | 抓取失败重试并记原因 |
| T-M17-07 | 工作空间文件接入（复用 M1 文件引用） | P0 | `knowledge/parser/WorkspaceSource` | T-M1-08、T-M17-02 | 与本地上传同一条管线 |
| T-M17-08 | 第三方数据源接入（标准化 Source 接口 + 首批 1~2 个适配器） | P0 | `knowledge/source/` | T-M17-02 | 新增数据源不改核心代码 |
| T-M17-09 | 切分策略：固定窗口 / 按标题层级 / 按语义 / 按表格，chunk 大小与重叠可配 | P0 | `knowledge/chunker/` | T-M17-03~05 | 四种策略可选、切片可预览 |
| T-M17-10 | 向量化写入：复用一期 `EmbeddingClient`（默认 text-embedding-v3）批量 embed | P0 | `knowledge/EmbeddingPipeline` | T-M17-09 | 模型可配置，维度登记 |
| T-M17-11 | `MilvusVectorRetriever implements RetrievalEngine`：按知识库 collection 建 HNSW，`search()` 走向量 topK 检索 | P0 | `knowledge/MilvusVectorRetriever` | T-M17-10 | `mode()`=vector；`available()` 含 30s 健康探测；接口签名不变 |
| T-M17-12 | 写入同步：切片入库双写 MySQL + Milvus，以 `chunk.id` 对齐 | P0 | `knowledge/EmbeddingPipeline` | T-M17-11 | 写入失败进补偿队列，不阻塞上传 |
| T-M17-13 | 删除同步：按 `doc_id` 删向量，失败进重试队列 | P0 | `knowledge/MilvusSyncService` | T-M17-12 | 不产生脏引用 |
| T-M17-14 | 文档版本与重建索引：按 `doc_id` 先删后写，异步进度可见、可续跑 | P0 | `knowledge/ReindexService` | T-M17-13 | 重建失败可重试，支持回滚 |
| T-M17-15 | 存量切片迁移：已有 `embedding` 直接灌 Milvus（零 token 成本），缺失走 `backfillEmbeddings` | P0 | `knowledge/MigrationTask` | T-M17-12 | 按库分批、可中断续跑；未迁移库自动降级 |
| T-M17-16 | 降级装配：`vector.backend=milvus\|memory` 二选一，默认 memory（一期 `VectorRetriever`） | P0 | `knowledge/RetrievalConfig` | T-M17-11 | Milvus 掉线自动降级关键词，恢复自动切回 |
| T-M17-17 | 关键词检索增强（BM25 打分）+ 混合检索权重可调 | P0 | `knowledge/KeywordRetriever` | T-M17-09 | 混合结果按切片去重取最高分 |
| T-M17-18 | `RerankService`：Reranker 模型重排；不可用降级启发式重排 | P0 | `knowledge/RerankService` | T-M17-17 | 重排前后对比可见 |
| T-M17-19 | 溯源引用：结果返回原文片段 + 文档/页码/位置，答案带出处 | P0 | `knowledge/KnowledgeDtos.HitView` | T-M17-17 | 引用可跳转原文位置 |
| T-M17-20 | 库级/文档级权限（部门/角色/机密等级；机密库仅负责人/管理员/审计员） | P0 | `knowledge/KnowledgePermissionService` | 无 | 非授权角色不可见，越权返回 403 |
| T-M17-21 | 知识库绑定：绑定智能体/工作流/任务，运行时按相关度注入上下文 | P0 | `knowledge` + `planner` + `agent` | T-M2-01 | 注入内容带来源标记 |
| T-M17-22 | 检索测试台：输入问题看召回片段、相似度、重排前后对比、权重调节 | P0 | `views/create/KnowledgeView.vue` + 新页面 | T-M17-18 | 权重与重排参数实时生效 |
| T-M17-23 | 知识库管理页扩展：数据源配置、切分策略配置、处理状态、版本列表 | P0 | `views/create/KnowledgeView.vue` | T-M17-22 | 与 PRD 6.8 操作逻辑一致 |
| T-M17-24 | 统计看板：文档量/切片量/检索次数/命中率 | P0 | `knowledge/KnowledgeStats` + 前端 | T-M17-23 | 数据与真实调用一致 |
| T-M17-25 | 知识库 ↔ 工作空间双向打通（O4） | P0 | 同 T-M1-15 | T-M17-07 | 不另建解析器 |

---

## 3. 批次三：组件升技能（W9-W12）

### 3.1 M3 技能体系与技能广场（P0，扩展组件中心）

**后端落点**：扩展 `com.omnisynth.developer`（`ComponentController`/`ComponentService`）+ 新增 `SkillExecutionService`
**前端落点**：`views/developer/ComponentView.vue` 扩展（即技能广场，**不新建广场页**）

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M3-01 | `ComponentEntity` 加 `skillMeta`（触发条件/@别名/输入输出 Schema/运行时类型） | P0 | `developer/ComponentEntity` | 无 | 存量组件零迁移，默认非技能形态 |
| T-M3-02 | 技能包规范落地：SKILL.md 解析（描述/触发条件/用法/依赖声明） | P0 | `developer/SkillMetaParser` | T-M3-01 | 解析失败给出字段级错误 |
| T-M3-03 | 组件升技能接口：既有组件补 `skillMeta` 后转为技能形态 | P0 | `developer/ComponentController` | T-M3-01 | 同一 `ComponentEntity`，无技能表 |
| T-M3-04 | **原子库真实执行服务**（补齐一期 G5），替换「模拟调用」 | P0 | 新增 `atom/AtomRuntime` | 无 | 原子技能真实执行并回传结果 |
| T-M3-05 | `SkillExecutionService`：技能执行按运行时类型分派（原子/工作流/工具） | P0 | `developer/SkillExecutionService` | T-M3-04、M2 | 三类运行时均真实执行 |
| T-M3-06 | 技能广场接口：浏览/搜索/分类筛选/卡片数据（兼容组件过滤） | P0 | `developer/ComponentController` | T-M3-03 | 与组件广场同口径用量 |
| T-M3-07 | 技能广场页面扩展：技能卡片、分类筛选、一键添加 | P0 | `views/developer/ComponentView.vue` | T-M3-06 | 不在新建页面，复用组件广场 |
| T-M3-08 | `@技能` 解析器：输入 @技能 提升命中概率，未指定时自动匹配 | P0 | `developer/SkillRefResolver` | T-M3-06 | 指定命中率 ≥85% |
| T-M3-09 | 技能创建表单 + 模板初始化 | P1 | `views/developer/ComponentView.vue` | T-M3-03 | 表单校验完备，创建即预览 |
| T-M3-10 | 「对话式孵化技能」入口占位（P2，本期仅入口与提示） | P2 | `views/developer/` | T-M3-09 | 明确标注「即将开放」，不静默失败 |
| T-M3-11 | 上架审核：`ApprovalController` 扩 `objectType=skill` | P0 | `approval/ApprovalController` | 无 | 审批中心可审技能上架 |
| T-M3-12 | 上架前安全扫描（复用开发者平台扫描组件） | P0 | `developer/SkillScanService` | T-M3-11 | 高危技能被拦，扫描报告可见 |
| T-M3-13 | 审核中/结果站内通知 | P0 | `notification/NotificationEntity` 复用 | T-M3-11 | 通知触达率 100% |
| T-M3-14 | 技能版本化 + 更新通知已添加用户 | P1 | `developer/ComponentController` | T-M3-11 | 版本变更触发通知 |
| T-M3-15 | 下架与删除约束：已上架须先下架才能删（沿用 MCP 约束） | P0 | `developer/ComponentController` | T-M3-11 | 违规删除被拒并提示 |
| T-M3-16 | 预置 10-15 个官方技能（图表/文档/网页抓取/数据汇总等） | P0 | 初始化脚本 | T-M3-05 | 冷启动可用，广场非空 |

> **M3 状态：全部完成（T-M3-01 ~ T-M3-16）。**
> 落点说明：实际代码落在 `com.omnisynth.catalog`（含 `CatalogService` / `CatalogController` / `SkillExecutionService` /
> `SkillScanService` / `SkillRefResolver` / `OfficialSkillSeeder`），未按清单原文在 `developer` 包新建组件控制器，
> 以满足「不新建并行表、不新建并行页面」的数据一体约束。
> 配套单测：`SkillMetaTest`、`ComponentUpgradeToSkillTest`、`SkillExecutionServiceTest`、`SkillSquareServiceTest`、
> `SkillRefResolverTest`、`SkillApprovalFlowTest`、`SkillScanServiceTest`、`SkillVersioningTest`、
> `SkillLifecycleTest`、`OfficialSkillSeederTest`，后端全量 176 用例通过。

---

## 4. 批次四：自动化 + P1 体验（W13-W16）

> 多线并行：M7 调度 / M4 记忆 / M6 模板与专家 / M15 灰度 / M16 生产化。

### 4.1 M7 定时调度中心（P1，扩展 DispatchTask）

**后端落点**：`com.omnisynth.dispatch`（新增 `JobSchedulerService`，复用 `DispatchTaskEntity`）
**前端落点**：`views/dispatch/DispatchTaskView.vue` 扩展

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M7-01 | 引入 Quartz，持久化 JobStore=MySQL，集群模式 | P1 | `dispatch/JobSchedulerService` | M2 | 多实例分片不重复触发 |
| T-M7-02 | 三种触发：Cron / 固定间隔 / 一次性 | P1 | `dispatch/TriggerFactory` | T-M7-01 | 三种表达式校验与预览下次执行时间 |
| T-M7-03 | `DispatchTaskEntity` 扩字段：绑定工作流/技能/任务智能体、入参、目标工作空间 | P1 | `dispatch/DispatchTaskEntity` | T-M7-01 | 存量任务平滑兼容（数据一体验收） |
| T-M7-04 | 工作流 `triggerType=定时` 真实接线（补齐一期 G1，O1） | P1 | `workflow/WorkflowEntity` + `dispatch` | T-M7-03 | 开关真实生效，无「假开关」 |
| T-M7-05 | 调度触发执行走既有 `ExecutionService`，产物落同一工作空间 | P1 | `dispatch/JobSchedulerService` | T-M7-03、M1 | 与手动任务同链路同执行表 |
| T-M7-06 | 高可靠：集群分片、故障转移、错过任务补偿执行 | P1 | `dispatch/JobSchedulerService` | T-M7-01 | 准点执行率 ≥99.5%，补偿可验证 |
| T-M7-07 | 失败重试：指数退避，超上限置失败并通知 | P1 | `dispatch` + `notification` | T-M7-05 | 通知触达，失败原因可见 |
| T-M7-08 | 执行通知：成功/失败/产物就位站内通知 | P1 | `notification/NotificationEntity` 复用 | T-M7-07 | 通知分类正确 |
| T-M7-09 | 任务管理页扩展：列表/启停/下次执行/执行历史/产物入口 | P1 | `views/dispatch/DispatchTaskView.vue` | T-M7-03 | 与 PRD 6.11 一致 |
| T-M7-10 | 与租户配额联动：调度执行计量并入 `DevUsageEntity`，超额 429 | P1 | `model` + `dispatch` | T-M7-05 | 计量不重复、超额拦截 |
| T-M7-11 | 错峰与限流：同租户并发调度上限，高峰排队 | P2 | `dispatch/RateLimiter` | T-M7-06 | 超限排队不丢任务 |

**落地记录（v2.17.0 已完成）**

- T-M7-06 → `dispatch/DispatchQuotaService` 新增分片与任务级租约：`ownsShard(taskId)` 按 `floorMod(hash, shardTotal)` 归片，配置键 `omnisynth.schedule.shard-total` / `shard-index`；`tryAcquireLease/releaseLease/renewLease` 以「持有者 + TTL」实现故障转移——进程消失后租约自然过期，其它实例可接管，无需额外心跳表。`DispatchScheduleService.compensateMissed()` 只补跑本分片的任务，`fire()` 入口先抢租约，抢不到直接跳过（避免多实例重复执行）。
- T-M7-07 → 退避由线性改为真指数：`retryDelaySeconds(attempt) = min(300, base × 2^(n-1))`，含溢出保护（step ≥ 20 视为上限）；失败事件文案带「N 秒后（时间）重试」。
- T-M7-11 → 同租户并发上限沿用 `maxConcurrentPerTenant`，超限抛 429 后**先释放租约再排队重排**，不丢任务。
- 单测：`DispatchScheduleServiceTest` + `TriggerFactoryTest` 共 18 例（含分片稳定性、跨分片补偿跳过、租约互斥与过期接管、他人在途时 fire 不执行）。

### 4.2 M4 记忆系统（P1）

**后端落点**：新增 `com.omnisynth.memory`
**前端落点**：新增 `views/memory/`（记忆列表与版本管理）

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M4-01 | 新建 `memory` 相关表（挂 userId/tenantId，含版本字段） | P1 | `memory/entity/` | 无 | 按用户+租户隔离 |
| T-M4-02 | 自动沉淀：从对话/任务提炼偏好、背景、常用结论 | P1 | `memory/MemoryExtractor` | M2 | 抽取结果可人工编辑 |
| T-M4-03 | 手动编辑：列表浏览、编辑、删除、开关控制 | P1 | `memory/MemoryController` + `views/memory/` | T-M4-01 | CRUD 完整、开关即时生效 |
| T-M4-04 | 记忆版本：多版本记忆源，支持切换/重命名/删除 | P1 | `memory/MemoryController` | T-M4-03 | 版本切换不影响历史会话 |
| T-M4-05 | 注入策略：对话/任务发起时按相关度注入，带来源标记 | P1 | `memory/MemoryInjector` + `planner` | T-M4-02 | 注入内容可追溯来源 |
| T-M4-06 | 遗忘机制：陈旧信息衰减标记 + 一键清理 | P2 | `memory/MemoryDecay` | T-M4-04 | 衰减规则可配，清理有二次确认 |

**落地记录（v2.13.0 已完成）**

- T-M4-01 → `V28__memory_system.sql` 建 `os_memory_version` / `os_memory_item` 两表，全部挂 `user_id + tenant_id`，`uk_memory_item_content(version_id, content)` 防重；实体与仓储见 `memory/MemoryVersionEntity`、`memory/MemoryItemEntity`。
- T-M4-02 → `memory/MemoryExtractor` 规则式抽取（身份/职业/单位/背景/偏好/长期指令六类正则），过滤临时性表述与残句；默认落 `pending` 待用户确认，`capture()` 由 `ChatService` 在 `send`/`regenerate`/流式三处回复成功后调用。
- T-M4-03 → `memory/MemoryController` 提供 `/api/v1/memory` 全套 CRUD + 启停 + 待确认批量采纳/忽略；前端 `views/memory/MemoryView.vue` 四态页签（全部/待确认/可遗忘/版本），开关即时生效。
- T-M4-04 → 版本模型实现在 `MemoryService`：内置「默认记忆」惰性创建、上限 10 套、生效版本唯一、内置与生效版本禁止删除；切换版本只改注入源，历史会话内容不变。
- T-M4-05 → 注入由 `MemoryRanker.pick()` 完成（0.6×词命中率 + 0.4×重要度，`instruction` 类保底 0.7），带字符预算与 topK；`MemoryService.composeContext()` 渲染为【硬性要求/偏好/背景/常用结论】分组并提示来源，`ChatService.promptWithMemory()` 拼接，任何异常降级为不注入。
- T-M4-06 → `MemoryService.scanStale()` 只标记不删除（importance ≤ 阈值 且 90 天未命中，`pending` 不参与衰减），`purgeStale()` 需在前端二次确认后手动触发。
- 单测：`MemoryRankerTest`(10)、`MemoryExtractorRulesTest`(11)、`MemoryServiceTest`(17)、`MemoryControllerTest`(11)、`ChatServiceMemoryTest`(6)，后端全量 566 例全绿；`vue-tsc --noEmit` 通过。

### 4.3 M6 提示词模板与专家体系（P1）

**后端落点**：新增 `com.omnisynth.prompt`（`PromptTemplateController`/`ExpertController`）
**前端落点**：新增 `views/create/prompt/`、`views/square/ExpertSquareView.vue`（复用广场页面）

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M6-01 | 新建 `prompt_template`、`expert` 两表 | P1 | `prompt/entity/` | 无 | 上架走审批，含 objectType |
| T-M6-02 | 模板库：CRUD、变量插值、分类标签、版本管理 | P1 | `prompt/PromptTemplateController` | T-M6-01 | 插值错误结构化提示 |
| T-M6-03 | Agent/Workflow prompt 字段抽到模板引用（保留原内联 prompt） | P1 | `agent`/`workflow` 加引用字段 | T-M6-02 | 存量智能体不受影响（数据一体验收） |
| T-M6-04 | 模板调试：同输入下多模板/多模型对比输出 | P1 | `prompt/DebugService` + 前端 | T-M6-02 | 对比结果可保存 |
| T-M6-05 | 专家资产：方法论 + SOP + 推荐工具/技能组合 | P1 | `prompt/ExpertController` | T-M6-01 | 专家包可导出/导入 |
| T-M6-06 | 专家广场：浏览、添加、`@专家` 指定（复用广场页面） | P1 | `views/square/` + `prompt` | T-M6-05 | 与 @技能同一解析器 |
| T-M6-07 | 专家创建表单 + 上架审核（`objectType=expert`） | P1 | `views/create/prompt/` + `approval` | T-M6-05 | 审批 + 审计留痕 |

**落地记录（v2.14.0 已完成）**

- T-M6-01 → `V29__prompt_template_and_expert.sql` 建 `os_prompt_template` / `os_prompt_template_version` / `os_expert` 三表，`V30__prompt_debug_run.sql` 建 `os_prompt_debug_run`。模板正文与专家方法论用 TEXT 而非 JSON 列，对比结果同样以纯文本快照落库，保证 H2 与 MySQL 双库通用；每表挂 `tenant_id` 并有独立索引（`idx_prompt_template_tenant`/`idx_prompt_template_owner`/`idx_prompt_template_version_tpl`/`idx_expert_tenant`/`idx_expert_alias`/`idx_prompt_debug_run_tenant`）。
- T-M6-02 → `prompt/PromptTemplateService` + `PromptController`：CRUD、分类、版本历史与回滚、提交/下架。插值由纯函数 `PromptInterpolator` 承担，`render()` 返回 `used/missing/undeclared/unused` 四类结构化信息，缺值保留原占位符并计入 missing，供前端直接提示。版本规则：只有正文或变量声明变化才升版本（`nextVersion` 支持 v1.9 → v2.0 进位），已发布模板一旦改动退回草稿重走审批；已发布不可删除。
- T-M6-03 → 未改智能体表结构，改为在 `ChatService.resolveAgentPrompt()` 里解析提示词中的 `@模板名`：命中已发布模板即用模板渲染结果替换该 token，未命中或非已发布则原样保留，因此存量智能体内联 prompt 完全不受影响。模板解析异常一律降级为使用原文。
- T-M6-04 → `prompt/PromptDebugService.compare()` 以「模板 × 模型」笛卡尔积生成单元格，上限 9 格；单格内模板不存在、缺变量、模型调用失败都只写回该格的 `ok=false` 与原因，不牵连其他格。`save()/listRuns()/deleteRun()` 落 `os_prompt_debug_run`，保存的是当时输出快照。前端模板库「对比调试」「历史对比」两个页签承载。
- T-M6-05 → `prompt/ExpertService` 承载方法论 + SOP + 技能/工具组合；`exportPackage()` 输出 `omnisynth-expert-v1` 格式（含所引用的已发布模板），`importPackage()` 反向导入并落草稿，未知模板引用只丢弃不报错。
- T-M6-06 → `prompt/ExpertMentionResolver` 逐字符扫 `@`：命中只移除 `@别名` 本身、保留其后的标点与正文（避免吃掉用户问题），别名末尾标点按白名单截断；解析到已下架/待审批专家视为未命中并给出告警。`ChatService.expertPrompt()` 把人设拼在系统提示词最前面，优先级高于智能体通用提示，并累加 `usageCount`。前端 `views/expert/ExpertSquareView.vue` 提供详情内的「复制 @别名」。
- T-M6-07 → `ExpertService.submit()` 要求方法论非空后走 `ApprovalService.createRequest("EXPERT", ...)`；`ApprovalService.updateTargetStatus` 新增 `PROMPT` / `EXPERT` 两个分支（通过 → 已发布，驳回/撤回 → 草稿），原先不支持的类型会直接抛「不支持的审批对象类型」。专家创建表单见 `ExpertSquareView.vue` 弹窗，`promptTemplateId` 下拉只列已发布模板。
- 单测：`PromptInterpolatorTest`(10)、`PromptTemplateServiceTest`(20)、`ExpertServiceTest`(18)、`ExpertMentionResolverTest`(11)、`PromptDebugServiceTest`(11)，后端全量 636 例全绿；`vue-tsc --noEmit` 通过。

### 4.4 M15 发布与灰度治理补齐（P1，补一期 G2）

**后端落点**：`com.omnisynth.agent`/`workflow`/`developer`（状态机加放量策略字段）+ `governance` 观测
**前端落点**：`views/create/AgentListView.vue`、`WorkflowListView.vue` 放量弹窗

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M15-01 | 状态机扩放量策略字段（比例/人群），存量记录默认 100% | P0(批内) | `agent`/`workflow`/`developer` entity | M3 | 存量平滑（数据一体验收） |
| T-M15-02 | 按比例放量：5%→20%→50%→100% 分档，网关按比例路由 | P0(批内) | `agent/GrayReleaseRouter` | T-M15-01 | 比例生效可验证 |
| T-M15-03 | 按人群放量：租户/角色/用户白名单三级（**不对接 HR 架构**） | P0(批内) | `agent/GrayReleaseRouter` | T-M15-01 | 白名单命中准确 |
| T-M15-04 | 灰度观测：成功率/耗时/成本/差评 与基线版本对比 | P0(批内) | `governance/GrayMetrics` + M10 trace | T-M10 就绪（可先用一期执行数据） | 指标可对比、口径统一 |
| T-M15-05 | 一键全量 / 一键回滚到基线版本 | P0(批内) | `agent/GrayReleaseRouter` | T-M15-04 | 回滚 30s 内生效 |
| T-M15-06 | 放量审计：比例/人群每次变更写 `AuditEntity` | P0(批内) | `governance/AuditService` | T-M15-02 | 变更 100% 留痕 |
| T-M15-07 | 放量策略前端弹窗：比例滑块、人群选择、观测面板 | P0(批内) | `views/create/*ListView.vue` | T-M15-04 | 与 PRD 6.6 一致 |

### 4.5 M16 平台生产化加固（P1，补一期 G3/G7）

**后端落点**：`com.omnisynth.auth`（扩 `SsoService`）、新增 `com.omnisynth.secret`、新增 `com.omnisynth.authz`、`com.omnisynth.mcp`
**前端落点**：`views/system/SystemSettingView.vue`（降级状态可视化）

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M16-01 | `SsoService` 协议分派：`omnisynth.sso.protocol=oidc\|saml\|ldap` | P0(批内) | `auth/SsoService` | 无 | 三协议可切，未配置返回 501 |
| T-M16-02 | id_token 强校验：JWKS 验签 RS256 + `iss/aud/exp/nonce` | P0(批内) | `auth/SsoService` | T-M16-01 | 伪造 token 拒绝并审计 |
| T-M16-03 | SAML 2.0 适配（SP 元数据 + 断言验签） | P0(批内) | `auth/SamlAssertionValidator` | T-M16-01 | 断言过期/签名错误拒绝 |
| T-M16-04 | LDAP/AD 适配（绑定校验 + 用户/组同步） | P0(批内) | `auth/LdapProvider` | T-M16-01 | 同步失败可重试 |
| T-M16-05 | 角色映射：IdP 角色/组 → 一期 `RoleEntity`，映射表可配 + 系统设置页维护 | P0(批内) | `auth/RoleMappingService` | T-M16-01 | 未映射按最小权限，首次登录可审批开通 |
| T-M16-06 | SSO 降级兜底：IdP 不可达自动回落本地认证并标注 | P0(批内) | `auth/AuthController` | T-M16-05 | IdP 断连本地登录仍可用 |
| T-M16-07 | `VaultSecretProvider`（与内置 `LocalSecretProvider` 同接口，`secret.provider=vault\|local`） | P0(批内) | `secret/VaultSecretProvider` | 无 | DB 仅存 `vault:kv/...` 引用 |
| T-M16-08 | 密钥自动轮换（lease/动态凭证，≤90 天）+ 轮换审计 | P0(批内) | `secret/SecretRotationJob` | T-M16-07 | 轮换失败保留旧版本可用 |
| T-M16-09 | Vault 降级：不可达切回 AES-256-GCM，已存引用仍可解析 | P0(批内) | `secret/SecretProviderRouter` | T-M16-07 | 切回不阻断业务 |
| T-M16-10 | `AuthorizationDecisionPoint` 抽象 + OPA 实现（`POST /v1/data/omnisynth/authz/allow`） | P0(批内) | `authz/OpaDecisionPoint` | 无 | Rego 基线随包提供 |
| T-M16-11 | OPA 降级：200ms 超时回落内置 RBAC 并计数 | P0(批内) | `authz/AuthorizationRouter` | T-M16-10 | OPA 断连功能权限不失效 |
| T-M16-12 | MCP 通道补齐：SSE / stdio 传输（替换「待接入」占位） | P0(批内) | `mcp/McpTransport` | 无 | 两种传输连通性验证通过 |
| T-M16-13 | MCP 连接凭证走 Vault/内置托管 | P0(批内) | `mcp` + `secret` | T-M16-07 | 凭证明文不出服务端 |
| T-M16-14 | 降级可视化：系统设置页「SSO/密钥托管/策略引擎/MCP 通道」四行状态 | P0(批内) | `views/system/SystemSettingView.vue` | 上述全部 | 切换无需重启、状态实时 |

---

## 5. 批次五：生态与运营（W17-W20）

> 五线并行（M8/M9/M10/M11/M12），均为扩展型，互不阻塞；落地顺序统一为「加字段 → 扩接口 → 扩页面」。

### 5.1 M8 应用连接器（P1，扩展 MCP 网关）

**后端落点**：`com.omnisynth.mcp`（扩 `McpController`/`McpServiceEntity`）+ 新增 `connector_auth` 表
**前端落点**：`views/developer/McpView.vue` 扩展为连接器目录

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M8-01 | 新建 `connector_auth` 表（OAuth 授权记录，关联 `McpServiceEntity`） | P1 | `mcp/entity/` | 无 | 凭证加密存储，仅返回末 4 位掩码 |
| T-M8-02 | OAuth2 授权码流程（授权→回调→换取 token） | P1 | `mcp/OAuthClient` | T-M8-01 | 授权成功率 ≥95%；IdP 未配置降级 API Key |
| T-M8-03 | API Key 授权录入（走既有密钥托管） | P1 | `mcp/ConnectorAuthService` | T-M16-07（可用内置） | 明文不流出服务端 |
| T-M8-04 | 授权成功自动注册为 MCP 工具（同一注册表 + 健康巡检） | P1 | `mcp/McpToolEntity` | T-M8-02 | 与手工 MCP 工具同一网关，无两套通道 |
| T-M8-05 | 连接器目录页扩展：分类浏览、连接器卡片 | P1 | `views/developer/McpView.vue` | T-M8-04 | 与 PRD 6.12 一致 |
| T-M8-06 | 首批 OAuth 连接器 3 个：企业微信 / 微信公众号 / 百度网盘 | P1 | `mcp/connector/` | T-M8-02 | 三个连接器真实授权可用 |
| T-M8-07 | 启用开关：按会话/任务启用，任务自动识别所用连接器 | P1 | `mcp` + `planner` | T-M8-04 | 未启用连接器不被调用 |
| T-M8-08 | 连接器上架审核 + 安全扫描（`objectType=connector`） | P1 | `approval` + `mcp` | T-M8-01 | 审批链路可走通 |

**落地记录（v2.17.0 已完成）**

- T-M8-01/03 → `V31__connector.sql` 建 `os_connector` / `os_connector_auth` 两表（挂 `tenant_id`，凭证字段密文存储，接口只回末 4 位掩码 `credentialTail`）。实体与仓储见 `mcp/connector/ConnectorEntity`、`ConnectorAuthEntity`。
- T-M8-02 → 走 OAuth2 授权码：`ConnectorService.authorize()` 生成授权地址并落 `state`，回调换 token；IdP 未配置时**降级为 API Key 录入**并如实提示，不伪造授权成功。
- T-M8-04 → 授权成功后自动注册为 MCP 工具，复用既有 `McpToolEntity` 与同一注册表 → 同一网关与健康巡检，**无第二套通道**。
- T-M8-05/06 → `OfficialConnectorSeeder` 预置企业微信 / 微信公众号 / 百度网盘三个官方连接器；前端 `views/developer/ConnectorView.vue` 分类浏览 + 连接器卡片 + 授权状态。
- T-M8-08 → `ApprovalService` 新增 `CONNECTOR` 目标分支（通过 → 已上架，驳回/撤回 → 草稿）；`ConnectorScanService` 提供安全扫描入口 `POST /api/v1/connectors/{id}/scan`。
- 单测：`mcp/connector` 相关 12 例全绿；`vue-tsc --noEmit` 通过。

### 5.2 M9 评测运营体系（P1，扩展评估集）

**后端落点**：`com.omnisynth.mcp`（`McpBuilderController` 评估集导入）+ 新增 `eval_case`/`eval_result`
**前端落点**：新增 `views/developer/EvalView.vue`

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M9-01 | 新建 `eval_case`、`eval_result` 两表（关联智能体版本） | P1 | `eval/entity/` | 无 | 结果可对账到版本 |
| T-M9-02 | 一期 MCP Builder 评估题导入为评测用例（不重复造入口） | P1 | `eval/EvalImportService` | T-M9-01 | 导入幂等，不产生重复用例 |
| T-M9-03 | 评测用例 CRUD + 导入导出（输入/期望输出/评分标准） | P1 | `eval/EvalCaseController` | T-M9-01 | 导入导出格式兼容 |
| T-M9-04 | 自动化评测：LLM 评分（默认复用模型网关，可配评委模型）+ 规则评分双轨 | P1 | `eval/EvalRunner` | T-M9-03 | 无模型时规则评分仍可跑 |
| T-M9-05 | 指标看板：准确率/采纳率/成功率/耗时/成本，按智能体/版本/时间 | P1 | `eval/EvalMetrics` + 前端 | T-M9-04 | 指标与 trace 口径一致 |
| T-M9-06 | 回归门禁：发布前强制回归，通过率低于阈值拦截进入灰度 | P1 | `eval/RegressionGate` + `approval` | T-M9-04、M15 | 覆盖率 100%，未过不得灰度 |
| T-M9-07 | A/B 对比：两版本并行评测 + 差异显著性呈现 | P2 | `eval/AbCompare` | T-M9-05 | 差异结论明确 |

**落地记录（v2.17.0 补测完成）**

- T-M9-05 → `eval/EvalMetrics` 指标口径补齐三处：降级评分（评委模型不可用退化为包含匹配）**只计 `degradedCount`，不计入成功率**但保留输出；同一版本多次运行合并为一条（`lastRunAt` 取最后一次）；成本按租户维度跨行累加（`totalTokens` / `totalCost`）。
- T-M9-07 → `eval/AbCompare` 两版本并行评测 + 差异显著性结论已有实现，本轮补齐指标口径单测。
- 单测：`EvalMetricsTest`、`EvalRunnerTest`、`EvalCaseServiceTest`、`RegressionGateTest`、`AbCompareTest` 共 54 例全绿。

### 5.3 M10 全链路可观测与成本归因（P1，扩展执行节点）

**后端落点**：`com.omnisynth.engine`（`ExecutionNodeEntity` 加 `traceMeta`）+ `model`（`DevUsageEntity` 归因）
**前端落点**：新增 `views/operate/TraceView.vue`

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M10-01 | `ExecutionNodeEntity` 加 `traceMeta`（入参出参/Token/耗时/失败原因/调用类型） | P1 | `engine/ExecutionNodeEntity` | 无 | 存量节点平滑兼容（数据一体验收） |
| T-M10-02 | Step 级 trace 采集：工具调用、模型调用、技能调用全埋点 | P1 | `engine/TraceCollector` | T-M10-01 | 覆盖率 100%，不双写 |
| T-M10-03 | Trace 视图：任务/会话/工作流维度时间轴 + 调用树 | P1 | `views/operate/TraceView.vue` | T-M10-02 | 展开到单步输入输出 |
| T-M10-04 | 成本归因：Token 成本按租户/用户/智能体/任务归因（并入 `DevUsageEntity`） | P1 | `model/UsageAttribution` | T-M10-02 | 可对账、不重复计量 |
| T-M10-05 | 配额告警接入站内通知并支持订阅（O5） | P1 | `notification` + `model` | T-M10-04 | 阈值可配，通知触达 |
| T-M10-06 | OTel 导出：OpenTelemetry 格式对接外部 APM（补一期 G6） | P2 | `engine/OtelExporter` | T-M10-03 | 导出字段符合 OTel 语义约定 |

**落地记录（v2.17.0 已完成）**

- T-M10-06 → 不引入 OTel SDK，直接按 **OTLP/HTTP JSON** 上报：新增纯函数 `engine/OtelSpanEncoder` 输出 `resourceSpans[0].resource.attributes`（含 `service.name`）与 `scopeSpans[0].spans`，`timeUnixNano` / `intValue` 按 OTel 规范用**字符串传 int64**，`kind=1`、`status.code=0`，traceId 32 位、spanId 16 位小写补齐。`engine/OtelExporter` 重写为旁路组件：有界队列 + 守护线程 + `POST {endpoint}/v1/traces`（自动补路径），队列满只累加 `dropped`，**绝不阻塞执行线程**；`status()` 返回 exported/failed/dropped/queued 与降级原因。
- 语义约定 → `attributes()` 映射 `gen_ai.system` / `gen_ai.operation.name`（chat / execute_tool）/ `gen_ai.request.model` / `gen_ai.usage.input_tokens` / `gen_ai.usage.output_tokens` / `gen_ai.tool.name`，以及 `omnisynth.execution.id` / `node.id` / `tenant.id` / `enduser.id`。
- 降级 → `omnisynth.observe.otel-enabled` 默认 false；开启但未配端点时 `status().reason` 明确为「未配置采集端点」，关闭时为「未开启」，导出失败只计数不影响主链路。
- 单测：`OtelExporterTest`(8)，含用 JDK `HttpServer` 起真实接收端校验路径与 `exported==1`、不可达端口只增 failed、队列满不阻塞。

### 5.4 M11 发布渠道扩展（P1）

**后端落点**：`com.omnisynth.developer`（`DevAppEntity` 扩发布形态）+ 新增 `publish_channel`
**前端落点**：`views/developer/DeveloperView.vue` 加渠道管理

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M11-01 | 新建 `publish_channel` 表（关联 `DevAppEntity`） | P1 | `developer/entity/` | 无 | AppKey 仅创建时明文一次 |
| T-M11-02 | iframe 嵌入：嵌入代码生成 + 域名白名单管控 | P1 | `developer/ChannelController` | T-M11-01 | 非白名单域名拒绝加载 |
| T-M11-03 | 轻量 JS SDK（对话窗 / 按钮两种形态），AppKey 鉴权复用 `AppKeyEntity` | P1 | `developer/sdk/` | T-M11-02 | SDK 体积可控、接入文档可跑通 |
| T-M11-04 | OpenAPI 完善：对话/任务/文件/调度全覆盖 + 文档中心同步（O7） | P1 | `docs` + 各 Controller 注解 | T-M11-03 | OpenAPI 与实现一致 |
| T-M11-05 | 渠道管理页：渠道创建、密钥、调用统计（复用 `DevUsageEntity`） | P1 | `views/developer/DeveloperView.vue` | T-M11-01 | 统计与真实调用一致 |

**落地记录（v2.17.0 已完成）**

- T-M11-04 → 新增 `developer/OpenApiController`：`GET /api/v1/openapi/spec` 下发 **OpenAPI 3.0.3** 规范（`info.version` 与后端版本同步），`SecurityConfig` 对该路径放行（供第三方拉取）；文档中心 `views/docs/DocsView.vue` 新增「下载 OpenAPI 规范」入口与 `openapi` / `sdk` 两篇接入文档，补齐 O7。
- 单测：`OpenApiControllerTest`(6)，校验版本号、路径清单与规范结构；`vue-tsc --noEmit` 通过。

### 5.5 M12 广场运营升级（P1，扩展订阅，补一期 G8）

**后端落点**：`com.omnisynth.square`（扩 `SquareController`/`SubscriptionEntity`）+ 新增 `rating`/`comment`/`scene_package`
**前端落点**：`views/square/SquareView.vue` + 详情页扩展

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M12-01 | 新建 `rating`、`comment`、`scene_package` 三表（统一 `subjectId` 关联智能体/工作流/技能） | P1 | `square/entity/` | 无 | 口径统一，不区分对象建多表 |
| T-M12-02 | 评分与评论：使用后评分评论，开发者可回复；评论走敏感词检测 | P1 | `square/CommentService` | T-M12-01 | 违规评论拦截 |
| T-M12-03 | 榜单：热度榜/新品榜/好评榜，数据来自真实调用量与评分 | P1 | `square/RankingService` | T-M12-02、M10 | 榜单与详情口径一致 |
| T-M12-04 | 场景包：智能体+工作流+技能+知识库模板打包，一键安装 | P1 | `square/ScenePackageService` | T-M12-01、M3、M17 | 安装后资产可直接使用 |
| T-M12-05 | 一键复制：广场应用复制为草稿（保留原作署名） | P1 | `square/SquareController` | T-M12-01 | 复制后署名不清除 |
| T-M12-06 | **订阅推送**：订阅对象更新/上架主动推送（补 G8，O11） | P1 | `square` + `notification` | T-M12-01 | 订阅变更 100% 触发推送 |
| T-M12-07 | 试用额度：每应用配置试用次数/Token 额度 | P2 | `square` + `model` | T-M12-03 | 超额拦截并提示 |
| T-M12-08 | 广场运营页改造：榜单入口、评分展示、场景包专区 | P1 | `views/square/` | T-M12-03 | 与 PRD 6.16 一致 |

---

## 6. 批次六：进化闭环（W21-W24）

### 6.1 M13 模型调优闭环·数据回流（P2）

**后端落点**：新增 `com.omnisynth.tuning`（含 `annotation`/`finetune_job`）
**前端落点**：新增 `views/operate/TuningView.vue`

| 编号 | 任务 | 优先级 | 代码落点 | 依赖 | 验收口径 |
|------|------|--------|---------|------|---------|
| T-M13-01 | 新建 `annotation`、`finetune_job` 两表 | P2 | `tuning/entity/` | 无 | 关联 `FeedbackEntity` |
| T-M13-02 | 数据回流：对话/任务按点赞采纳纠错回流为标注样本 | P2 | `tuning/DataFeedbackService` | 无 | 回流样本可去重、可追溯来源 |
| T-M13-03 | 标注：任务分配、标注界面、质检 | P2 | `tuning/AnnotationService` + 前端 | T-M13-02 | 质检驳回可回退 |
| T-M13-04 | 微调接入：预置 SFT 任务模型，对接第三方训练平台 | P2 | `tuning/FinetuneService` | T-M13-03 | 训练资源未配时降级提示词优化建议 |
| T-M13-05 | 闭环联动：回流 → 评测集更新（M9）→ 版本迭代 → 灰度验证（M15） | P2 | `tuning` + `eval` + `agent` | M9、M15 | 闭环每一步可追踪 |
| T-P2-01 | 其余 P2 收尾：A/B 评测（T-M9-07）、OTel 导出（T-M10-06）、错峰限流（T-M7-11）、试用额度（T-M12-07）、遗忘机制（T-M4-06） | P2 | 见对应模块 | 见对应模块 | 批次六统一验收 |

**落地记录（v2.17.0 已完成）**

- T-M13-04 → 新增 `tuning/FinetunePlatformClient`（`@Component`）：训练平台走「最小契约」两个 REST 动作——`POST {endpoint}{submit-path}` 提交、`GET {endpoint}{status-path}` 查阶段，路径与超时均可配（`omni.tuning.submit-path` / `status-path` / `timeout-ms`），Bearer 鉴权解析 `jobId|id|taskId` 三种返回字段。`FinetuneService.create` 分三段：样本不足 → 已降级（「样本量不足」+ 可用样本数）；平台未配置 → 已降级 + 提示词优化建议 + 缺失项原因（`missingReason()` 分别点明 endpoint/apiKey/provider）；已配置 → 真实提交，成功落 `训练中` + 平台任务号，**失败落 `失败` 并写入可读原因，不再用 `Ids.next("ext")` 伪造平台任务号**。新增 `POST /api/v1/tuning/finetune/{id}/sync` 主动回查阶段，平台不可达返回 502 且不改本地阶段。
- T-M13-05 → 闭环四步由 `LoopService.trace()` 统一产出（`feedback` 回流 → `eval` 评测集 → `version` 版本 → `gray` 灰度）：第二步按 `os_eval_case` 中 `sourceType=tuning` 的真实条数判定；第四步读既有 `AgentEntity.status`（灰度中/已上线 视为已进入灰度），且要求评测集已同步，避免「没有回归依据就算灰度通过」。新增 `POST /api/v1/tuning/loop/{jobId}/sync-eval`：按任务 `sampleScope` 归一化信号挑选 `已入库` 样本，幂等键 `tuning:{jobId}:{sampleId}`，映射为既有 `os_eval_case`（`category=调优回流`、`scoring=精确`，无期望输出退化为 `包含`），**不新建并行表**。训练任务新增 `agent_id` 关联列（`V32__tuning_loop_agent.sql`），灰度判定与「应用到智能体」均以此为锚点。
- 前端 `views/operate/TuningView.vue`：任务列表新增「同步进度」按钮（仅平台任务号存在时显示）、闭环抽屉新增「回流样本同步为评测用例」、新建任务弹窗新增「关联智能体 ID」。
- 单测：`FinetunePlatformClientTest`(11)、`FinetuneServiceTest`(19)、`LoopServiceTest`(18)，均用 JDK `HttpServer` 起真实回环端点校验提交契约，不引入额外 mock HTTP 依赖。

---

## 7. 跨模块优化项（O1-O12）

> 来源：PRD 6.18 节。以下任务已拆入各模块，此处单列以便逐项核对，避免遗漏。

| 编号 | 优化项 | 落地任务 | 状态 |
|------|--------|---------|------|
| O1 | 工作流 Cron 触发从「仅存储」升级为真实调度 | T-M7-04 | 已完成 |
| O2 | 编排中心升级为「流程编排 + 自主规划」双模式入口 | T-M2-14 | 已完成 |
| O3 | 审批中心审核对象扩展（技能/连接器/专家/场景包） | T-M3-11、T-M8-08、T-M6-07、T-M12-04 | 已完成 |
| O4 | 知识库文档与工作空间文件双向打通 | T-M17-25 / T-M1-15 | 已完成 |
| O5 | 模型配额告警接入站内通知并支持订阅 | T-M10-05 | 已完成 |
| O6 | 组件中心升级为技能体系 | T-M3-01、T-M3-03 | 已完成 |
| O7 | 文档中心补全二期 OpenAPI 与 JS SDK 接入文档 | T-M11-04 | 已完成 |
| O8 | 开发者平台统计纳入技能/连接器生态维度 | T-M3-06、T-M8-05 | 已完成 |
| O9 | 灰度发布从「状态标记」升级为真实放量 | T-M15-02~07 | 已完成 |
| O10 | 知识库从最小闭环补齐为完整功能 | T-M17-01~25 | 已完成 |
| O11 | 订阅从「收藏」补齐主动推送 | T-M12-06 | 已完成 |
| O12 | 执行节点升级为 step 级 trace + OTel | T-M10-01~03、T-M10-06 | 已完成 |

---

## 8. 全局横切任务

> 每批次收尾必做，未完成不得进入下一批次（PRD 第 10 章四道门禁）。

| 编号 | 任务 | 优先级 | 触发时机 | 验收口径 |
|------|------|--------|---------|---------|
| T-X-01 | 数据库迁移脚本评审 + 存量数据兼容性验证（扩展型模块必做） | P0 | 每批次涉及加字段时 | 存量数据无需迁移即可用（数据一体专项验收） |
| T-X-02 | 后端单元测试补齐（新增域覆盖率 ≥60%，核心链路 ≥80%） | P0 | 每批次 | 单测全绿 |
| T-X-03 | 前端类型检查 + 构建验证（`pnpm -F @omnisynth/portal run typecheck` / `pnpm build`） | P0 | 每批次 | 零类型错误、构建成功 |
| T-X-04 | API 级 E2E 冒烟测试（每模块核心链路各 1 条） | P0 | 每批次 | 冒烟全通 |
| T-X-05 | 降级链路专项测试（M1/M16/M17 等外部依赖） | P0 | 每批次 | 断开外部依赖后业务不阻塞、界面标注正确 |
| T-X-06 | 权限与租户隔离回归（跨租户访问全量返回 403） | P0 | 每批次 | 零跨租户泄露 |
| T-X-07 | 更新《二期 PRD》变更记录（功能范围/决策有变时） | P1 | 需求变更时 | PRD 与实现一致 |
| T-X-08 | 更新《一期开发文档》对应章节（记录本批实现） | P1 | 每批次交付后 | 开发文档含实现要点与接口清单 |
| T-X-09 | 更新《产品白皮书》11 章（能力基线/M 映射） | P1 | 每批次交付后 | 白皮书与 PRD 口径一致 |
| T-X-10 | 更新《功能指引手册》新增功能操作说明 | P1 | 每批次交付后 | 用户可自助按手册操作 |
| T-X-11 | 版本号与 tag：`omnisynth-portal/package.json` + `omnisynth-server/pom.xml` 递增次版本号 | P0 | 每批次发布 | 前后端版本一致，tag 推送 main+develop |
| T-X-12 | 审计埋点核对：新增所有写操作均入 `AuditEntity` | P0 | 每批次 | 关键操作 100% 留痕 |
| T-X-13 | 性能基线测试（知识库百万级 P95 ≤1s、任务端到端 P95 ≤5min） | P0 | 批次二、批次五 | 达标或给出优化结论 |
| T-X-14 | 安全专项：提示词注入拦截率、危险命令拦截率、凭证明文零泄露 | P0 | 每批次 | 达标（≥95% / 100% / 0） |

---

## 9. 统计与开工前检查

### 9.1 任务统计

| 模块 | 任务数 | P0 | P1 | P2 |
|------|--------|----|----|----|
| M1 沙箱与工作空间 | 15 | 15 | 0 | 0 |
| M14 安全围栏 | 6 | 6 | 0 | 0 |
| M2 任务运行时 | 14 | 10 | 4 | 0 |
| M5 多模态输入 | 5 | 5 | 0 | 0 |
| M17 知识库 | 25 | 25 | 0 | 0 |
| M3 技能体系 | 16 | 16 | 0 | 0 |
| M7 定时调度 | 11 | 0 | 10 | 1 |
| M4 记忆 | 6 | 0 | 5 | 1 |
| M6 模板与专家 | 7 | 7 | 0 | 0 |
| M15 灰度治理 | 7 | 7（批内） | 0 | 0 |
| M16 生产化加固 | 14 | 14（批内） | 0 | 0 |
| M8 连接器 | 8 | 0 | 8 | 0 |
| M9 评测 | 7 | 0 | 6 | 1 |
| M10 可观测 | 6 | 0 | 5 | 1 |
| M11 发布渠道 | 5 | 0 | 5 | 0 |
| M12 广场运营 | 8 | 0 | 7 | 1 |
| M13 数据回流 | 5 | 0 | 0 | 5 |
| 横切 | 14 | 11 | 3 | 0 |
| **合计** | **179** | **117** | **48** | **14** |

> 注：M15/M16 在 PRD 中属 P1 批次，其内部功能点原表标 P0，本清单按「批内 P0」标注，表示**在本批次内必须全部完成**，不影响整体 P1 排期定位。

### 9.2 开工前检查清单（开发侧，非运维）

| # | 检查项 | 时机 |
|---|--------|------|
| 1 | 一期代码基线可跑通（`mvn test` + `pnpm build` 全绿） | 批次一开工前 |
| 2 | 确认一期 24 个 Controller / 45 张表的当前字段清单（用于加字段任务评估） | 每批次开工前 |
| 3 | 确认本批次涉及的外部依赖降级开关默认值（`vector-enabled`/`sso.enabled`/`secret.provider` 等） | 每批次开工前 |
| 4 | 确认本批次前端页面复用清单（禁止新建与一期重叠页面） | 每批次开工前 |
| 5 | 确认任务清单中 P0 项无遗漏依赖（对照 PRD 9.3 关键顺序约束） | 每批次开工前 |

### 9.3 关键顺序约束（不可颠倒，摘自 PRD 9.3）

1. **M1 必须最先**：M2/M17/M3 均依赖沙箱与工作空间；
2. **M17 先于 M3**：技能绑定知识库需检索管线就绪；
3. **M2 先于 M7**：调度复用 M2 执行链路；
4. **M10 trace 先于 M9 门禁与 M15 观测**：评测/灰度指标依赖 trace（批次五与批次四交叠部分先用一期执行数据过渡）；
5. **M15 先于 M13 闭环末端**；
6. **扩展型模块顺序固定为「加字段 → 扩接口 → 扩页面」，严禁并行表/并行页面**。

---

**文档结束**

*本清单依据二期 PRD V2.0 编制，共 179 条任务，按六批次（W1-W24）编排，仅覆盖研发交付内容。运维/环境实例（K8s、MinIO、Milvus、Keycloak/Vault/OPA）不作为任务列入，按 PRD 附录E 结论的降级策略在资源就绪后无感切换，不调整排期。*
