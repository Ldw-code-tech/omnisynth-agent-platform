/**
 * 调度中心 · 工作流节点绑定自动补齐
 * ------------------------------------------------------------------
 * DAG 任务执行前必须至少有一个节点级智能体绑定，否则后端会拒绝执行。
 * 为避免用户“先选工作流、再进绑定页逐个配置节点”的繁琐操作，这里在
 * 绑定为空时按工作流真实节点自动映射到指定智能体；已有绑定则原样保留，
 * 不覆盖用户的手工配置。
 */
import { api, dispatchApi } from '@/api'

export interface AutoBindResult {
  /** 本次自动新增的节点绑定数量 */
  created: number
  /** 绑定完成后该工作流的绑定总数 */
  total: number
}

/**
 * 确保指定工作流至少存在节点绑定。
 * 仅在完全没有绑定时自动创建；返回本次新增数量，便于页面给出提示。
 */
export async function ensureAutoBindings(
  projectId: string,
  workflowId: string,
  agentId: string
): Promise<AutoBindResult> {
  const existing = await dispatchApi.getNodeBindings(projectId, workflowId)
  if (existing && existing.length) {
    return { created: 0, total: existing.length }
  }
  const workflow = await api.getWorkflow(workflowId)
  const nodes = workflow?.nodes || []
  if (!nodes.length) return { created: 0, total: 0 }
  await dispatchApi.saveNodeBindings(
    projectId,
    workflowId,
    nodes.map(node => ({
      nodeId: node.id,
      agentId,
      roleCode: '',
      inputMap: {},
      outputMap: {}
    }))
  )
  return { created: nodes.length, total: nodes.length }
}
