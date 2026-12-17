<template>
  <!--
    登录页
    页面职责：账号密码登录入口，登录成功后按 redirect 回跳或进入首页。
    用户场景：企业员工使用管理员开通的账号登录工作台；忘记密码时联系管理员重置。
    数据来源：src/stores/user 的 user.login()，内部调用 src/api 的 api.login 完成校验。
    权限与路由：路由 /login，meta.public = true；已登录用户访问会被重定向到 /home。
    视觉口径：参考阿里云登录页——左侧柔和渐变插画，右侧白底居中表单，不放说明性文案。
  -->
  <div class="login-page">
    <!-- 左侧品牌视觉区：渐变底 + 纯 CSS 悬浮卡片插画，窄屏隐藏 -->
    <div class="login-left">
      <div class="brand-row">
        <img v-if="settings.data.logo" class="logo logo-img" :src="settings.data.logo" alt="平台 LOGO" />
        <div v-else class="logo">{{ settings.logoChar }}</div>
        <b>{{ settings.data.platformName }}</b>
      </div>

      <!-- 系统设置中配置的登录页视觉图片：优先展示，未配置时回退默认 CSS 插画 -->
      <img v-if="settings.data.loginVisual" class="login-visual" :src="settings.data.loginVisual" alt="登录页视觉图片" />
      <div v-else class="art">
        <div class="art-bubble"><i></i><i></i><i></i></div>
        <div class="art-badge"></div>
        <div class="art-card art-code">
          <div class="cl"><i class="a" style="width: 26px"></i><i class="b" style="width: 48px"></i><i class="c" style="width: 30px"></i></div>
          <div class="cl"><i class="b" style="width: 34px"></i><i class="a" style="width: 58px"></i><i class="e" style="width: 22px"></i></div>
          <div class="cl"><i class="c" style="width: 22px"></i><i class="b" style="width: 42px"></i><i class="d" style="width: 26px"></i></div>
          <div class="cl"><i class="e" style="width: 50px"></i><i class="a" style="width: 36px"></i></div>
          <div class="cl"><i class="b" style="width: 44px"></i><i class="c" style="width: 28px"></i><i class="b" style="width: 20px"></i></div>
          <div class="cl"><i class="d" style="width: 30px"></i><i class="e" style="width: 44px"></i></div>
        </div>
        <div class="art-card art-panel">
          <div class="pic"></div>
          <i class="bar" style="width: 72%"></i>
          <i class="bar" style="width: 46%"></i>
        </div>
        <div class="art-card art-panel small">
          <div class="pic green"></div>
          <i class="bar" style="width: 60%"></i>
        </div>
        <div class="art-card art-phone">
          <div class="ph-top"></div>
          <div class="ph-ball"></div>
          <i class="bar" style="width: 64%"></i>
          <i class="bar" style="width: 42%"></i>
        </div>
      </div>
    </div>

    <!-- 登录表单区：标签页切换登录/注册，回车提交 -->
    <div class="login-right">
      <div class="top-bar">
        <a @click="goPortal">返回门户 →</a>
      </div>

      <div class="login-card">
        <h2>欢迎使用 {{ settings.data.platformName }}</h2>
        <div class="mode-tabs">
          <span :class="{ active: !registerMode }" @click="registerMode = false">账号登录</span>
          <span :class="{ active: registerMode }" @click="registerMode = true">自助注册</span>
        </div>

        <template v-if="registerMode">
          <div class="field">
            <a-input v-model="regName" size="large" placeholder="请输入姓名" allow-clear @press-enter="doSubmit" />
          </div>
          <div class="field">
            <a-input v-model="regDepartment" size="large" placeholder="所属部门（选填）" allow-clear @press-enter="doSubmit" />
          </div>
        </template>
        <div class="field">
          <a-input v-model="account" size="large" placeholder="请输入账号" allow-clear @press-enter="doSubmit" />
        </div>
        <div class="field">
          <a-input-password v-model="password" size="large" placeholder="请输入密码" @press-enter="doSubmit" />
        </div>

        <a-button
          class="login-btn"
          type="primary"
          long
          size="large"
          :loading="loading"
          :disabled="!canSubmit"
          @click="doSubmit"
        >
          {{ registerMode ? '注册并进入' : '登录' }}
        </a-button>

        <div class="assist">
          <a @click="forgot">忘记密码</a>
        </div>

        <template v-if="sso.enabled">
          <a-divider>或</a-divider>
          <a-button long size="large" @click="startSso">
            企业 SSO 登录（{{ sso.provider }}）
          </a-button>
        </template>
      </div>

      <div class="foot">© 2026 {{ settings.data.platformName }}</div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 登录页
 * 生产口径：账号 + 密码表单，不在页面暴露任何测试账号或快捷登录入口；
 * 真实环境由 Keycloak / 企业统一身份完成凭证校验，前端只负责接收登录结果。
 * 一期实现：user.login 调用 api.login，由后端校验账号、密码与启用状态并写入 JWT。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import { useSettingsStore } from '@/stores/settings'

const router = useRouter()
const route = useRoute()
const user = useUserStore()
const settings = useSettingsStore()

/** 登录账号，提交前会 trim */
const account = ref('')
/** 登录密码，登录失败时会被清空 */
const password = ref('')
/** 登录请求进行中：用于按钮 loading 与防重复提交 */
const loading = ref(false)
/** 账号与至少 6 位密码均填写后才允许提交，减少无效请求 */
const canSubmit = computed(() => !!account.value.trim() && password.value.length >= 6)

/** 自助注册模式：与登录共用账号/密码，额外采集姓名与部门 */
const registerMode = ref(false)
const regName = ref('')
const regDepartment = ref('')

/** SSO 配置：后端未配置时 enabled=false，不展示入口 */
const sso = ref({
  enabled: false, provider: '', authorizeUrl: '', clientId: '', redirectUri: '', scopes: ''
})

async function doSubmit() {
  if (!registerMode.value) {
    await doLogin()
    return
  }
  if (!regName.value.trim()) {
    Message.warning('请输入姓名')
    return
  }
  if (!/^[a-z0-9][a-z0-9_.-]{3,59}$/.test(account.value.trim().toLowerCase())) {
    Message.warning('账号需为 4-60 位小写字母、数字、点、下划线或中划线')
    return
  }
  if (password.value.length < 8) {
    Message.warning('密码至少 8 位')
    return
  }
  loading.value = true
  try {
    await user.register({
      name: regName.value.trim(),
      account: account.value.trim().toLowerCase(),
      password: password.value,
      department: regDepartment.value.trim() || undefined
    })
    Message.success('注册成功，已进入开发者中心')
    router.push('/developer')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '注册失败')
  } finally {
    loading.value = false
  }
}

/** 跳转企业 OIDC 授权页，回调仍回到登录页并携带 code */
function startSso() {
  const redirect = sso.value.redirectUri || `${location.origin}/login`
  const params = new URLSearchParams({
    response_type: 'code',
    client_id: sso.value.clientId,
    redirect_uri: redirect,
    scope: sso.value.scopes || 'openid profile email',
    state: 'omnisynth'
  })
  location.href = `${sso.value.authorizeUrl}?${params.toString()}`
}

/** 忘记密码引导：账号由管理员统一管理 */
function forgot() {
  Message.info('请联系超级管理员重置密码')
}

/**
 * 同步浏览器自动填充的值。
 *
 * 背景：Chrome 的密码自动填充会直接把值写进 DOM 的 <input>，
 * 但不触发 Vue 能收到的 input 事件，受控 v-model 状态仍是空串，
 * 导致「输入框明明有字、登录按钮却是灰色」——用户以为按钮坏了。
 * 处理：定时读取表单里原生 input 的实际值，与状态不一致时手动同步。
 */
function syncAutofill() {
  document.querySelectorAll<HTMLInputElement>('.login-card input').forEach((el) => {
    if (!el.value) return
    if (el.type === 'password') {
      if (password.value !== el.value) password.value = el.value
    } else if (el.placeholder === '请输入账号' && account.value !== el.value) {
      account.value = el.value
    }
  })
}

onMounted(async () => {
  // 登录前即可拉取平台品牌设置（名称 / LOGO / 欢迎语），失败时回退默认值
  settings.load()
  // 自动填充检测：:-webkit-autofill 触发时浏览器会启动下面 CSS 中定义的
  // 0.001s 动画，animationstart 事件一到立即同步一次（比定时器更快点亮按钮）
  document.querySelectorAll<HTMLInputElement>('.login-card input').forEach((el) => {
    el.addEventListener('animationstart', ev => {
      if (ev.animationName === 'omni-autofill-sync') window.setTimeout(syncAutofill, 60)
    })
  })
  // 兜底轮询：部分浏览器不走动画钩子，500ms 轮询保证最终一致；页面卸载即清除
  const autofillTimer = window.setInterval(syncAutofill, 500)
  onUnmounted(() => window.clearInterval(autofillTimer))
  // SSO 回调：授权码换令牌并进入工作台
  const code = route.query.code as string | undefined
  if (code) {
    loading.value = true
    try {
      await user.loginWithSso(code)
      const redirect = (route.query.redirect as string) || '/home'
      router.replace(redirect)
      return
    } catch (e) {
      Message.error(e instanceof Error ? e.message : 'SSO 登录失败')
    } finally {
      loading.value = false
    }
  }
  try {
    sso.value = await api.ssoConfig()
  } catch {
    sso.value.enabled = false
  }
})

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
  grid-template-columns: 1.1fr 0.9fr;
  background: #fff;
}

/* ---------------- 左侧插画区 ---------------- */
.login-left {
  position: relative;
  overflow: hidden;
  padding: 40px 52px;
  background: linear-gradient(135deg, #fdeef4 0%, #ece6ff 32%, #dfe9ff 56%, #d8f1fa 78%, #dbf5e6 100%);
}
.brand-row { display: flex; align-items: center; gap: 10px; position: relative; z-index: 2; }
.logo {
  width: 36px; height: 36px; border-radius: 10px;
  background: linear-gradient(135deg, #165dff, #7b5cff);
  display: flex; align-items: center; justify-content: center;
  color: #fff; font-weight: 700; font-size: 17px;
}
/* 自定义 LOGO 图片：占满品牌位并保持比例 */
.logo-img { object-fit: contain; background: transparent; }
.brand-row b { font-size: 16px; color: #1d2129; letter-spacing: 0.5px; }

.art { position: absolute; inset: 0; z-index: 1; }
/* 自定义登录页视觉图片：铺满左侧区域并保持比例裁切 */
.login-visual {
  position: absolute; inset: 0; z-index: 1;
  width: 100%; height: 100%; object-fit: cover;
}
/* 想法气泡：三个圆点代替文字 */
.art-bubble {
  position: absolute; left: 15%; top: 17%;
  background: #fff; border-radius: 16px; padding: 12px 16px;
  display: flex; gap: 6px;
  box-shadow: 0 10px 28px rgba(93, 63, 211, 0.14);
}
.art-bubble i { width: 7px; height: 7px; border-radius: 50%; background: #c9b8f4; }
.art-bubble i:nth-child(2) { background: #9f85ee; }
.art-bubble i:nth-child(3) { background: #7b5cff; }
/* 徽章：白色圆盘 + 紫色圆环 */
.art-badge {
  position: absolute; left: 9%; top: 34%;
  width: 76px; height: 76px; border-radius: 50%;
  background: #fff; box-shadow: 0 12px 32px rgba(93, 63, 211, 0.16);
}
.art-badge::before {
  content: ''; position: absolute; left: 50%; top: 50%; transform: translate(-50%, -50%);
  width: 46px; height: 46px; border-radius: 50%;
  border: 4px solid #7b5cff;
}
.art-badge::after {
  content: ''; position: absolute; left: 50%; top: 50%; transform: translate(-50%, -50%);
  width: 16px; height: 16px; border-radius: 50%;
  background: linear-gradient(135deg, #7b5cff, #165dff);
}
/* 悬浮卡片通用 */
.art-card {
  position: absolute;
  background: #fff; border-radius: 14px;
  box-shadow: 0 18px 44px rgba(40, 60, 120, 0.14);
}
/* 代码卡片：彩色 token 条代替真实代码 */
.art-code { right: 9%; top: 11%; width: 252px; padding: 16px; transform: rotate(6deg); }
.cl { display: flex; gap: 8px; margin-bottom: 10px; align-items: center; }
.cl:last-child { margin-bottom: 0; }
.cl i { height: 7px; border-radius: 4px; display: block; }
.cl .a { background: #7b5cff; }
.cl .b { background: #4d8dff; }
.cl .c { background: #00b42a; }
.cl .d { background: #ff7d00; }
.cl .e { background: #d9dce2; }
/* 界面卡片 */
.art-panel { left: 13%; top: 44%; width: 232px; padding: 14px; transform: rotate(-5deg); }
.art-panel .pic { height: 72px; border-radius: 10px; background: linear-gradient(120deg, #b8f0d2, #a9d8ff); margin-bottom: 4px; }
.art-panel .pic.green { background: linear-gradient(120deg, #a9f0e4, #c8f0b0); height: 52px; }
.art-panel.small { left: 41%; top: 60%; width: 150px; transform: rotate(4deg); }
.bar { display: block; height: 7px; border-radius: 4px; background: #e5e6eb; margin-top: 9px; }
/* 手机卡片 */
.art-phone { right: 15%; top: 42%; width: 152px; padding: 14px; transform: rotate(8deg); }
.ph-top { height: 46px; border-radius: 10px; background: linear-gradient(135deg, #165dff, #7b5cff); margin-bottom: 12px; }
.ph-ball {
  width: 62px; height: 62px; border-radius: 50%;
  margin: 0 auto 2px;
  background: radial-gradient(circle at 30% 30%, #b3c7ff, #7b5cff 72%);
}

/* ---------------- 右侧表单区 ---------------- */
.login-right {
  position: relative;
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 0 32px; background: #fff;
}
.top-bar { position: absolute; top: 20px; right: 38px; display: flex; justify-content: flex-end; }
.top-bar a { font-size: 13px; color: #7b5cff; cursor: pointer; text-decoration: none; }
.top-bar a:hover { opacity: 0.8; }

.login-card { width: 100%; max-width: 360px; }
.login-card h2 {
  font-size: 24px; font-weight: 600; color: #1d2129;
  letter-spacing: 0.3px; line-height: 1.4;
}
/* 登录 / 注册切换标签 */
.mode-tabs { display: flex; gap: 28px; margin: 20px 0 18px; }
.mode-tabs span {
  font-size: 15px; color: #86909c; cursor: pointer;
  padding-bottom: 7px; position: relative; user-select: none;
}
.mode-tabs span.active { color: #1d2129; font-weight: 600; }
.mode-tabs span.active::after {
  content: ''; position: absolute; left: 50%; transform: translateX(-50%); bottom: 0;
  width: 22px; height: 3px; border-radius: 2px; background: #165dff;
}

/* 输入框：浅灰圆角底，聚焦转白并亮起品牌描边 */
.field { margin-bottom: 14px; }
.field :deep(.arco-input-wrapper) {
  height: 46px; border-radius: 10px;
  background: #f5f6f7; border: 1px solid transparent;
}
.field :deep(.arco-input-wrapper:hover) { background: #f0f1f4; }
.field :deep(.arco-input-wrapper:focus-within),
.field :deep(.arco-input-wrapper.arco-input-focus) {
  background: #fff; border-color: #165dff;
}
/* 自动填充底色与浅灰输入框保持一致，避免黄色突兀 */
.field :deep(input:-webkit-autofill) {
  -webkit-box-shadow: 0 0 0 1000px #f5f6f7 inset;
  -webkit-text-fill-color: #1d2129;
}
/* 自动填充检测钩子：:-webkit-autofill 生效时启动 0.001s 动画，
   JS 侧监听 animationstart（omni-autofill-sync）即时同步填充值到 v-model */
.field :deep(input:-webkit-autofill) {
  animation-name: omni-autofill-sync;
  animation-duration: 0.001s;
}

/* 登录按钮：大圆角、加高 */
.login-btn { margin-top: 6px; height: 46px; border-radius: 10px; font-size: 15px; }

/* 按钮下方小链接 */
.assist { margin-top: 14px; display: flex; justify-content: center; gap: 18px; font-size: 12.5px; }
.assist a { color: #86909c; cursor: pointer; text-decoration: none; }
.assist a:hover { color: #165dff; }

/* 底部版权 */
.foot { position: absolute; bottom: 16px; font-size: 11.5px; color: #b4bac2; }

@media (max-width: 900px) {
  .login-page { grid-template-columns: 1fr; }
  .login-left { display: none; }
}
</style>
