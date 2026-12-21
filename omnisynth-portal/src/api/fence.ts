/**
 * 安全围栏接口（M14）
 * ------------------------------------------------------------------
 * 对应后端 GovernanceController 的 /api/v1/governance/fence 两个端点：
 * 1. status：五道闸的启用状态与词库 / 规则规模；
 * 2. selfCheck：内置用例逐条跑通五道闸，返回期望值与实际值，
 *    用于部署后验证拦截链路已生效，不依赖本机单测。
 */
import { request } from './http'

/** 单道闸的状态 */
export interface FenceItem {
  code: string
  name: string
  enabled: boolean
  detail: string | null
}

/** 围栏总览：五道闸 + 网络出口限制 */
export interface FenceStatus {
  fences: FenceItem[]
  blockPrivateNetwork: boolean
  blockedPorts: number[]
  allowedHosts: string | null
}

/** 单条自检用例 */
export interface FenceCheckCase {
  fence: string
  input: string
  expectedBlocked: boolean
  actualBlocked: boolean
  pass: boolean
  message: string | null
}

/** 自检报告 */
export interface FenceSelfCheck {
  total: number
  passed: number
  failed: number
  cases: FenceCheckCase[]
}

export const fenceApi = {
  /** 围栏状态：治理中心「安全围栏」卡片展示 */
  status() {
    return request<FenceStatus>('/v1/governance/fence')
  },

  /** 在线自检：用内置用例验证五道闸确实生效 */
  selfCheck() {
    return request<FenceSelfCheck>('/v1/governance/fence/self-check', { method: 'POST' })
  }
}
