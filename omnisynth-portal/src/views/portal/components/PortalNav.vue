<template>
  <!-- 门户吸顶导航：品牌位 + 区块锚点 + 搜索 + 登录态感知入口 -->
  <nav class="pnav">
    <div class="pnav-inner">
      <a class="logo" @click="emit('scroll-to', 'top')">
        <!-- 有自定义 LOGO 显示图片，否则回退平台名称首字 -->
        <img v-if="logo" class="mk mk-img" :src="logo" alt="平台 LOGO" />
        <span v-else class="mk">{{ logoChar }}</span>
        <span class="logo-txt">
          <b>{{ platformName }}</b>
          <small>{{ subtitle ? `${subtitle.toUpperCase()} · ` : '' }}智能体应用门户</small>
        </span>
      </a>

      <div class="pnav-links">
        <a
          v-for="l in NAV_LINKS"
          :key="l.id"
          :class="{ on: activeNav === l.id }"
          @click="emit('scroll-to', l.id)"
        >
          {{ l.label }}
        </a>
      </div>

      <div class="pnav-right">
        <div class="pnav-search">
          <icon-search :size="15" />
          <input
            :value="keyword"
            placeholder="搜索智能体 / 场景…"
            @input="emit('update:keyword', ($event.target as HTMLInputElement).value)"
            @keyup.enter="emit('search')"
          />
        </div>
        <!-- 登录态感知：已登录展示用户信息（头像 + 姓名 + 下拉），未登录展示登录按钮 -->
        <a-dropdown v-if="loggedIn" trigger="hover" position="br">
          <button class="pbtn ghost user-chip" @click="emit('console')">
            <img v-if="avatar" :src="avatar" class="user-avatar" alt="" />
            <span v-else class="user-avatar user-avatar-fallback">{{ name.slice(0, 1) }}</span>
            <span class="user-name">{{ name }}</span>
            <icon-down :size="13" />
          </button>
          <template #content>
            <a-doption @click="emit('logout')">退出登录</a-doption>
          </template>
        </a-dropdown>
        <button v-else class="pbtn ghost" @click="emit('login')">登录</button>
        <button class="pbtn primary" @click="emit('console')">
          <icon-export :size="15" />
          进入控制台
        </button>
      </div>
    </div>
  </nav>
</template>

<script setup lang="ts">
/**
 * 门户吸顶导航
 * - 品牌信息来自平台设置（名称 / 副标题 / LOGO），未配置时回退首字块；
 * - 登录态由父级传入，导航只负责抛事件，跳转链路统一在 PortalView 维护。
 */
import { IconDown, IconExport, IconSearch } from '@arco-design/web-vue/es/icon'
import { NAV_LINKS } from './constants'

defineProps<{
  /** 当前高亮区块 id */
  activeNav: string
  /** 顶部搜索关键词（双向绑定） */
  keyword: string
  platformName: string
  subtitle: string
  logoChar: string
  logo: string
  loggedIn: boolean
  name: string
  avatar: string
}>()

const emit = defineEmits<{
  'update:keyword': [value: string]
  'scroll-to': [id: string]
  search: []
  login: []
  logout: []
  console: []
}>()
</script>

<style scoped>
.pnav {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 100;
  background: var(--p-nav-bg);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--p-line);
}
.pnav-inner {
  max-width: 1220px;
  margin: 0 auto;
  height: 64px;
  padding: 0 24px;
  display: flex;
  align-items: center;
  gap: 26px;
}
.logo {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  flex: 0 0 auto;
}
.mk {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: var(--p-grad);
  color: #fff;
  font-size: 16px;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(22, 93, 255, 0.28);
}
/* 自定义 LOGO 图片：占满品牌位并保持比例 */
.mk-img {
  object-fit: contain;
}
.logo-txt {
  display: flex;
  flex-direction: column;
  line-height: 1.2;
}
.logo-txt b {
  font-size: 16.5px;
  letter-spacing: 0.4px;
}
.logo-txt small {
  font-size: 9.5px;
  color: var(--p-dim);
  letter-spacing: 1.2px;
}
.pnav-links {
  display: flex;
  align-items: center;
  gap: 4px;
}
.pnav-links a {
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 14px;
  color: var(--p-sub);
  cursor: pointer;
  transition: 0.18s;
  white-space: nowrap;
}
.pnav-links a:hover {
  color: var(--p-blue);
  background: var(--p-blue-soft);
}
.pnav-links a.on {
  color: var(--p-blue);
  font-weight: 600;
  background: var(--p-blue-soft);
}
.pnav-right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 10px;
}
.pnav-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  width: 230px;
  padding: 0 14px;
  border-radius: 999px;
  background: var(--p-line-soft);
  border: 1px solid transparent;
  color: var(--p-dim);
  transition: 0.18s;
}
.pnav-search:focus-within {
  background: var(--panel-bg);
  border-color: var(--p-blue);
  box-shadow: 0 0 0 3px #e8f0ff;
}
.pnav-search input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--p-ink);
  font-size: 13px;
}
.pnav-search input::placeholder {
  color: var(--p-dim);
}

/* 登录态用户信息条：头像 + 姓名 + 下拉指示 */
.user-chip {
  gap: 8px;
}
.user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
}
.user-avatar-fallback {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--p-grad);
  color: #fff;
  font-size: 12.5px;
  font-weight: 700;
}
.user-name {
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
}

@media (max-width: 1120px) {
  .pnav-links {
    display: none;
  }
}
@media (max-width: 860px) {
  .pnav-search {
    display: none;
  }
}
@media (max-width: 620px) {
  .pnav-inner {
    padding: 0 18px;
    gap: 12px;
  }
  .logo-txt small {
    display: none;
  }
}
</style>
