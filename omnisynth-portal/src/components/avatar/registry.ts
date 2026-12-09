/**
 * 极地小队 IP 形象注册表
 * ------------------------------------------------------------------
 * 统一编码规则：series/shape 决定动物造型，palette 决定配色，
 * seed 只用于缺省时做稳定选择，不产生随机结果（同一智能体处处一致）。
 * 新增动物只需：新增 shapes/Xxx.vue + 在 SHAPE_COMPONENTS 登记。
 */
import type { Component } from 'vue'
import PenguinCaptain from './shapes/PenguinCaptain.vue'
import PolarBear from './shapes/PolarBear.vue'
import Seal from './shapes/Seal.vue'
import Fox from './shapes/Fox.vue'
import Owl from './shapes/Owl.vue'
import Rabbit from './shapes/Rabbit.vue'

/** 极地小队六个成员 */
export type AvatarSeries = 'penguin' | 'bear' | 'seal' | 'fox' | 'owl' | 'rabbit'

/** 统一配色体系：主色 / 深色描边 / 浅色底 / 点缀色 / 面部色 */
export interface AvatarPalette {
  main: string
  dark: string
  light: string
  accent: string
  face: string
}

/** 预设色板：全部为明亮浅色调，与浅色 UI 一致 */
export const AVATAR_PALETTES: Record<string, AvatarPalette> = {
  ice: { main: '#8fd3f4', dark: '#3f6f8f', light: '#eaf8ff', accent: '#ffb65c', face: '#ffffff' },
  berry: { main: '#f5a6b8', dark: '#9b5b72', light: '#fff0f4', accent: '#ffd166', face: '#fffafb' },
  mint: { main: '#9adcc7', dark: '#4b8878', light: '#eafaf4', accent: '#ff9f7a', face: '#fbfffd' },
  coral: { main: '#f4a28c', dark: '#a75c4a', light: '#fff1eb', accent: '#ffd166', face: '#fffaf7' },
  honey: { main: '#f7c781', dark: '#9d7440', light: '#fff6e7', accent: '#87c6e8', face: '#fffdf7' },
  lilac: { main: '#c3b3ef', dark: '#6f6399', light: '#f4f1ff', accent: '#ffc46b', face: '#fdfcff' },
  sand: { main: '#e6cda6', dark: '#927657', light: '#fbf3e8', accent: '#8ecae6', face: '#fffcf6' },
  sky: { main: '#a8c8f0', dark: '#5276a1', light: '#eff5ff', accent: '#ffad86', face: '#ffffff' }
}

/** 造型组件映射：key 同时接受 series 名与语义化 shape 名 */
export const SHAPE_COMPONENTS: Record<string, Component> = {
  penguin: PenguinCaptain,
  captain: PenguinCaptain,
  bear: PolarBear,
  polarbear: PolarBear,
  seal: Seal,
  fox: Fox,
  owl: Owl,
  rabbit: Rabbit
}

const FALLBACK_SERIES: AvatarSeries = 'penguin'
const SERIES_LIST: AvatarSeries[] = ['penguin', 'bear', 'seal', 'fox', 'owl', 'rabbit']
const PALETTE_KEYS = Object.keys(AVATAR_PALETTES)

/** 把后端编码规整为小写 key，避免大小写或空格导致回退 */
function normalize(code?: string | null): string {
  return (code || '').trim().toLowerCase().replace(/[\s_-]/g, '')
}

/** 解析造型：优先 shape，其次 series，最后按 seed 稳定选择；未知值回退小企鹅队长 */
export function resolveShape(shape?: string | null, series?: string | null, seed = 0): string {
  const shapeKey = normalize(shape)
  if (SHAPE_COMPONENTS[shapeKey]) return shapeKey
  const seriesKey = normalize(series)
  if (SHAPE_COMPONENTS[seriesKey]) return seriesKey
  if (!shapeKey && !seriesKey) return SERIES_LIST[Math.abs(seed) % SERIES_LIST.length] || FALLBACK_SERIES
  return FALLBACK_SERIES
}

/** 解析配色：未知色板按 seed 稳定选择，保证同一智能体显示一致 */
export function resolvePalette(palette?: string | null, seed = 0): AvatarPalette {
  const key = normalize(palette)
  if (AVATAR_PALETTES[key]) return AVATAR_PALETTES[key]
  return AVATAR_PALETTES[PALETTE_KEYS[Math.abs(seed) % PALETTE_KEYS.length] || 'ice'] || {
    main: '#8fd3f4', dark: '#3f6f8f', light: '#eaf8ff', accent: '#ffb65c', face: '#ffffff'
  }
}
