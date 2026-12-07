<template>
  <!--
    登录页
    页面职责：账号密码登录入口，登录成功后按 redirect 回跳或进入首页。
    用户场景：企业员工使用管理员开通的账号登录工作台；忘记密码时联系管理员重置。
    数据来源：src/stores/user 的 user.login()，内部调用 src/api 的 api.login 完成校验。
    权限与路由：路由 /login，meta.public = true；已登录用户访问会被重定向到 /home。
    一期边界：凭证由前端 Mock 校验，不保存明文；真实环境由 Keycloak / 统一身份服务承担。
  -->
  <div class="login-page">
    <!-- 品牌介绍区：产品定位、一期能力与关键指标，窄屏隐藏 -->
    <div class="login-left">
      <div class="brand-row">
        <div class="logo">万</div>
        <div>
          <b>万象智合</b>
          <span>OmniSynth</span>
        </div>
      </div>
      <h1>一个智能体底座<br />一套分类治理体系<br />一个 MCP 服务生态</h1>
      <p class="sub">
        面向中小企业及各类组织的智能体研发应用管理平台。
        一期建成智能体广场、工作台、工作流编排、MCP 网关与治理中心。
      </p>
      <!-- 价值点：由 points 常量渲染，便于统一维护文案 -->
      <div class="points">
        <div v-for="p in points" :key="p" class="point">
          <span class="dotp"></span>{{ p }}
        </div>
      </div>
      <div class="stats-row">
        <div><b>20</b><span>一期智能体</span></div>
        <div><b>10</b><span>工作流</span></div>
        <div><b>6</b><span>MCP 服务</span></div>
        <div><b>100%</b><span>高风险人工确认</span></div>
      </div>
    </div>

    <!-- 登录表单区：账号 + 密码，支持回车提交 -->
    <div class="login-right">
      <div class="login-card">
        <h2>登录工作台</h2>
        <p class="muted small">使用企业账号登录，或通过统一身份认证进入</p>

        <a-form :model="formModel" layout="vertical" class="mt16">
          <a-form-item label="账号" required>
            <a-input
              v-model="account"
              size="large"
              placeholder="请输入账号"
              allow-clear
              @press-enter="doLogin"
            >
              <template #prefix><icon-user /></template>
            </a-input>
          </a-form-item>
          <a-form-item label="密码" required>
            <a-input-password
              v-model="password"
              size="large"
              placeholder="请输入密码"
              @press-enter="doLogin"
            >
              <template #prefix><icon-lock /></template>
            </a-input-password>
          </a-form-item>

          <!-- 辅助操作：返回门户；忘记密码引导联系管理员重置 -->
          <div class="login-help">
            <span class="muted small">忘记密码请联系超级管理员重置</span>
            <a-link @click="goPortal">返回门户</a-link>
          </div>

          <a-button
            type="primary"
            long
            size="large"
            :loading="loading"
            :disabled="!canSubmit"
            @click="doLogin"
          >
            登录
          </a-button>
        </a-form>

        <!-- 合规提示：账号由管理员创建，登录后按角色裁剪菜单 -->
        <div class="tip">
          <icon-safe />
          账号由管理员统一创建；登录后按角色权限裁剪菜单，系统管理仅超级管理员可见。
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 登录页
 * 生产口径：账号 + 密码表单，不在页面暴露任何测试账号或快捷登录入口；
 * 真实环境由 Keycloak / 企业统一身份完成凭证校验，前端只负责接收登录结果。
 * 一期实现：user.login 调用 api.login，在 Mock 用户库中校验账号、密码与启用状态。
 */
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconLock, IconSafe, IconUser } from '@arco-design/web-vue/es/icon'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const user = useUserStore()

/** Arco 表单要求绑定 model；实际校验以 account/password 为准 */
const formModel = { account: '', password: '' }
/** 登录账号，提交前会 trim */
const account = ref('')
/** 登录密码，登录失败时会被清空 */
const password = ref('')
/** 登录请求进行中：用于按钮 loading 与防重复提交 */
const loading = ref(false)
/** 账号与至少 6 位密码均填写后才允许提交，减少无效请求 */
const canSubmit = computed(() => !!account.value.trim() && password.value.length >= 6)

/** 左侧价值点文案，登录页静态展示 */
const points = [
  '9 大业务域 · 57 个场景统一分类治理',
  '工作流可视化编排，流程即智能体',
  'MCP 网关统一连接全部业务系统',
  '高风险动作强制人工确认、全程留痕'
]

/** 返回门户首页，便于未登录用户浏览公开内容 */
function goPortal() {
  router.push('/portal')
}

/** 登录：先做本地必填与长度校验，再调用 store 登录；成功后按 redirect 回跳 */
async function doLogin() {
  // 前置校验，避免空账号或过短密码发起无效请求
  if (!account.value.trim()) {
    Message.warning('请输入账号')
    return
  }
  if (password.value.length < 6) {
    Message.warning('请输入至少 6 位密码')
    return
  }
  loading.value = true
  try {
    await user.login(account.value, password.value)
    Message.success(`欢迎回来，${user.name}`)
    // 路由守卫会带上 redirect，登录后回跳原目标页；缺省进入首页
    const redirect = (route.query.redirect as string) || '/home'
    router.push(redirect)
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '登录失败，请稍后重试')
    // 失败后清空密码，避免停留在错误凭证上反复重试
    password.value = ''
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  height: 100vh;
  display: grid;
  grid-template-columns: 1.15fr 0.85fr;
  background: #fff;
}
.login-left {
  background: radial-gradient(1000px 600px at 10% 10%, #17356b 0%, #0d1b33 55%, #081326 100%);
  color: #fff;
  padding: 54px 64px;
  display: flex;
  flex-direction: column;
  position: relative;
  overflow: hidden;
}
.login-left::after {
  content: '';
  position: absolute; width: 520px; height: 520px; right: -180px; bottom: -200px;
  background: radial-gradient(circle, rgba(22, 93, 255, 0.4), transparent 65%);
  border-radius: 50%;
}
.brand-row { display: flex; align-items: center; gap: 12px; }
.logo {
  width: 38px; height: 38px; border-radius: 10px;
  background: linear-gradient(135deg, #165dff, #4d8dff);
  display: flex; align-items: center; justify-content: center;
  font-weight: 700; font-size: 18px;
}
.brand-row b { font-size: 17px; letter-spacing: 1px; display: block; }
.brand-row span { font-size: 10px; color: #7f92b3; letter-spacing: 2px; }
.login-left h1 {
  font-size: 38px; line-height: 1.42; margin-top: 64px;
  font-weight: 600; letter-spacing: 0.5px;
}
.login-left .sub {
  margin-top: 20px; max-width: 520px; color: #9fb0cb;
  font-size: 13.5px; line-height: 1.9;
}
.points { margin-top: 34px; display: flex; flex-direction: column; gap: 12px; }
.point { display: flex; align-items: center; gap: 10px; color: #c7d4e8; font-size: 13px; }
.dotp { width: 6px; height: 6px; border-radius: 50%; background: #165dff; box-shadow: 0 0 0 4px rgba(22,93,255,.18); }
.stats-row {
  margin-top: auto; display: grid; grid-template-columns: repeat(4, 1fr);
  gap: 16px; padding-top: 30px; border-top: 1px solid rgba(255,255,255,.08);
}
.stats-row b { font-size: 24px; display: block; }
.stats-row span { font-size: 11px; color: #7f92b3; }

.login-right { display: flex; align-items: center; justify-content: center; padding: 30px; background: #fafbfc; }
.login-card {
  width: 100%; max-width: 400px; background: #fff; border: 1px solid var(--line);
  border-radius: 14px; padding: 30px 30px 24px; box-shadow: 0 10px 40px rgba(20,32,57,.06);
}
.login-card h2 { font-size: 22px; }
.login-help {
  display: flex; align-items: center; justify-content: space-between;
  margin: -2px 0 16px; gap: 12px;
}
.login-card :deep(.arco-input-prefix) { color: var(--ink-3); }
.tip {
  margin-top: 18px; background: #f7f8fa; border-radius: 8px; padding: 10px 12px;
  font-size: 11px; color: var(--ink-3); display: flex; align-items: center; gap: 6px; line-height: 1.6;
}
@media (max-width: 900px) {
  .login-page { grid-template-columns: 1fr; }
  .login-left { display: none; }
}
</style>
