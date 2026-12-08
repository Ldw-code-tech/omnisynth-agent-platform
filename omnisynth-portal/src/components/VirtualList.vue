<template>
  <div ref="viewport" class="v-list" :style="{ height: `${height}px` }" @scroll="onScroll">
    <div :style="{ height: `${items.length * itemHeight}px`, position: 'relative' }">
      <div
        v-for="row in visible"
        :key="rowKey ? (row.item as any)[rowKey] : row.index"
        class="v-row"
        :style="{ transform: `translateY(${row.index * itemHeight}px)`, height: `${itemHeight}px` }"
      >
        <slot :item="row.item" :index="row.index" />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'

/**
 * 轻量虚拟滚动列表：只渲染可视区附近的条目，适合审计日志等长列表。
 * 行高固定，避免动态测量带来的抖动。
 */
const props = withDefaults(defineProps<{
  items: any[]
  itemHeight?: number
  height?: number
  buffer?: number
  rowKey?: string
}>(), {
  itemHeight: 46,
  height: 560,
  buffer: 6,
  rowKey: 'id'
})

const viewport = ref<HTMLElement | null>(null)
const scrollTop = ref(0)

const visible = computed(() => {
  const start = Math.max(0, Math.floor(scrollTop.value / props.itemHeight) - props.buffer)
  const count = Math.ceil(props.height / props.itemHeight) + props.buffer * 2
  const end = Math.min(props.items.length, start + count)
  return props.items.slice(start, end).map((item, offset) => ({ item, index: start + offset }))
})

function onScroll(event: Event) {
  scrollTop.value = (event.target as HTMLElement).scrollTop
}
</script>

<style scoped>
.v-list { overflow-y: auto; position: relative; }
.v-row { position: absolute; left: 0; right: 0; top: 0; display: flex; align-items: center; padding: 0 16px; box-sizing: border-box; border-bottom: 1px solid var(--line-2); }
.v-row:hover { background: var(--fill-1); }
</style>
