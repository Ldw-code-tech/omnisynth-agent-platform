# 万象智合（OmniSynth）· 智能体研发应用管理平台

> 面向中小企业及各类组织的一站式智能体研发、运营与治理平台。以智能体分类管理为核心、以公共组件复用为支撑、以 MCP 标准协议统一服务接入，将 57 个数字员工应用场景沉淀为可编排、可治理、可扩展的标准化产品。

📄 **[产品规划方案 · PDF 在线预览/下载](docs/omnisynth-product-plan.pdf)**　|　🧾 [产品需求文档 PRD（Markdown）](PRD-万象智合OmniSynth智能体研发应用管理平台.md)

---

## 产品定位

- **找得到**：智能体广场统一目录，按分类、部门、场景快速检索
- **配得出**：智能体工作台、工作流编排、知识库、组件与原子组件库，低门槛组装
- **管得住**：治理中心 + 运营中心 + 系统管理，覆盖发布审批、留痕审计、租户与权限

## 核心模块（一期）

| 模块 | 主要页面 | 说明 |
|------|----------|------|
| 智能体应用门户 | `/portal` | 对外统一入口，无需登录即可浏览 |
| 首页 | `/home` | 工作概览、快捷入口与数据看板 |
| 智能体广场 | `/square`、`/square/:id` | 智能体分类目录与详情 |
| 我的工作 | `/work` | 我的智能体、任务与使用记录 |
| 创建中心 | `/create/*` | 智能体列表、工作台、工作流编排与流程编辑器、知识库、组件管理、原子组件库、MCP 服务网关、模型管理 |
| 治理中心 | `/govern` | 发布审核、安全合规、留痕审计 |
| 运营中心 | `/operate` | 租户运营、用量与运营数据 |
| 开发者中心 | `/developer` | 开放接入、调试与文档 |
| 系统管理 | `/system/*` | 租户、用户、角色、权限管理（超级管理员） |

## 技术栈

- **框架**：Vue 3.5 + TypeScript 6 + Vite 8
- **UI**：Arco Design Vue 2.59（业务页面）+ Ant Design Vue 4 / Ant Design X Vue 2.10（智能体 AI 对话区）
- **状态与路由**：Pinia + Vue Router 5（按 `meta.module` 做 RBAC 守卫）
- **图形能力**：Vue Flow（工作流编排）、ECharts 5（数据可视化）
- **工程化**：ESLint + Oxlint + Prettier + vue-tsc

## 目录结构

```text
.
├── README.md                       # 本文件
├── PRD-万象智合OmniSynth智能体研发应用管理平台.md
├── docs/
│   └── omnisynth-product-plan.pdf  # 产品规划方案（PDF）
├── agent-platform-plan/            # 产品规划方案静态页（HTML + 图表）
├── omnisynth-portal/               # 一期门户前端工程
│   ├── src/
│   │   ├── api/                    # 接口与 Mock 数据层
│   │   ├── components/             # 公共组件
│   │   ├── layout/                 # 布局与导航
│   │   ├── router/                 # 路由与守卫
│   │   ├── stores/                 # Pinia 状态
│   │   ├── styles/                 # 全局样式
│   │   └── views/                  # 页面（portal / square / create / govern / operate / developer / system 等）
│   ├── docs/                       # 开发文档、产品白皮书、功能指引
│   └── package.json
├── omnisynth-prototype.html        # 早期交互原型
└── portal.html                     # 门户原型页
```

## 本地运行

```bash
cd omnisynth-portal
npm install
npm run dev        # 本地开发
npm run build      # 生产构建
npm run type-check # 类型检查
```

## 文档索引

| 文档 | 位置 |
|------|------|
| 产品规划方案（PDF） | [docs/omnisynth-product-plan.pdf](docs/omnisynth-product-plan.pdf) |
| 产品需求文档 PRD | [PRD-万象智合OmniSynth智能体研发应用管理平台.md](PRD-万象智合OmniSynth智能体研发应用管理平台.md) |
| 一期开发文档 | [omnisynth-portal/docs/01-一期开发文档.md](omnisynth-portal/docs/01-一期开发文档.md) |
| 产品白皮书 | [omnisynth-portal/docs/02-产品白皮书.md](omnisynth-portal/docs/02-产品白皮书.md) |
| 功能指引手册 | [omnisynth-portal/docs/03-功能指引手册.md](omnisynth-portal/docs/03-功能指引手册.md) |
