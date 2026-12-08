<template>
  <!--
    系统管理 · 系统设置
    页面职责：维护平台品牌与合规类全局配置——名称、副标题、LOGO、登录欢迎语、
              版权文案、备案号与联系邮箱；保存后全站生效（控制台 / 登录页 / 门户 / 浏览器标题）。
    数据来源：src/stores/settings（内部调用 api.settings / api.updateSettings）。
    权限与路由：路由 /system/settings，meta.module = 'system'；仅超级管理员可访问。
    一期边界：LOGO 为 data URI 存储（前端压缩到 128px）；未含登录安全策略等高级配置。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>系统设置</h1>
        <div class="small muted">平台名称与 LOGO 修改后立即全站生效</div>
      </div>
      <div class="acts">
        <a-button type="primary" :loading="saving" @click="save">
          <template #icon><icon-save /></template>
          保存设置
        </a-button>
      </div>
    </div>

    <div class="set-grid">
      <!-- 品牌设置 -->
      <div class="panel">
        <div class="panel-head">
          <b>品牌设置</b>
          <span class="small muted">应用于控制台侧栏、登录页、门户导航与浏览器标题</span>
        </div>

        <div class="frow">
          <label>平台名称</label>
          <a-input v-model="form.platformName" :max-length="40" placeholder="如：万象智合" allow-clear />
        </div>
        <div class="frow">
          <label>平台副标题</label>
          <a-input v-model="form.platformSubtitle" :max-length="60" placeholder="如：OmniSynth" allow-clear />
        </div>
        <div class="frow">
          <label>平台 LOGO</label>
          <div class="logo-row">
            <div class="logo-preview">
              <img v-if="logo" :src="logo" alt="平台 LOGO" />
              <span v-else>{{ form.platformName.slice(0, 1) || '万' }}</span>
            </div>
            <div class="logo-ops">
              <div class="row gap6">
                <a-button size="small" @click="logoInput?.click()">上传图片</a-button>
                <a-button v-if="logo" size="small" status="danger" @click="removeLogo">移除</a-button>
              </div>
              <span class="small muted">PNG / JPG / SVG，自动压缩到 128px；未上传时显示名称首字</span>
            </div>
            <input
              ref="logoInput"
              type="file"
              accept="image/*"
              style="display: none"
              @change="onLogoChange"
            />
          </div>
        </div>
        <div class="frow">
          <label>登录欢迎语</label>
          <a-textarea
            v-model="form.loginSlogan"
            :max-length="200"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            placeholder="展示在登录页品牌介绍区的欢迎文案，留空时使用默认文案"
          />
        </div>
      </div>

      <!-- 页脚与联系 -->
      <div class="panel">
        <div class="panel-head">
          <b>页脚与联系</b>
          <span class="small muted">门户页脚版权、备案号与平台联系邮箱</span>
        </div>

        <div class="frow">
          <label>版权文案</label>
          <a-input v-model="form.footerText" :max-length="120" placeholder="留空时使用默认文案" allow-clear />
        </div>
        <div class="frow">
          <label>ICP 备案号</label>
          <a-input v-model="form.beianNo" :max-length="60" placeholder="如：京ICP备2026xxxxxx号-1" allow-clear />
        </div>
        <div class="frow">
          <label>联系邮箱</label>
          <a-input v-model="form.contactEmail" :max-length="80" placeholder="如：support@omnisynth.cn" allow-clear />
        </div>

        <!-- 实时预览：按当前表单内容渲染页脚效果，保存前即可核对 -->
        <div class="preview-box">
          <span class="small muted">页脚预览</span>
          <div class="preview-line">{{ previewCopy }}</div>
          <div v-if="form.beianNo" class="preview-line muted">{{ form.beianNo }}</div>
        </div>
      </div>
    </div>

    <div class="panel meta-line">
      <span class="small muted">最近更新：{{ settings.data.updatedAt || '从未修改，当前为内置默认配置' }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconSave } from '@arco-design/web-vue/es/icon'
import { useSettingsStore } from '@/stores/settings'

const settings = useSettingsStore()
const saving = ref(false)
const logo = ref('')
const logoInput = ref<HTMLInputElement>()

const form = reactive({
  platformName: '',
  platformSubtitle: '',
  loginSlogan: '',
  footerText: '',
  beianNo: '',
  contactEmail: ''
})

onMounted(async () => {
  // 强制拉取最新配置回填表单；后端不可用时 store 回退默认值
  await settings.load(true)
  form.platformName = settings.data.platformName
  form.platformSubtitle = settings.data.platformSubtitle
  form.loginSlogan = settings.data.loginSlogan
  form.footerText = settings.data.footerText
  form.beianNo = settings.data.beianNo
  form.contactEmail = settings.data.contactEmail
  logo.value = settings.data.logo
})

/** 页脚版权预览：与门户页脚的取值逻辑保持一致 */
const previewCopy = computed(() =>
  form.footerText ||
  `© 2026 ${form.platformName || '万象智合'} ${form.platformSubtitle || 'OmniSynth'} · 智能体研发应用管理平台`
)

/** 选择 LOGO：校验类型与大小，等比压缩到最长边 128px 后转 data URI */
function onLogoChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    Message.warning('请选择图片文件')
    return
  }
  if (file.size > 8 * 1024 * 1024) {
    Message.warning('图片不能超过 8MB')
    return
  }
  const reader = new FileReader()
  reader.onload = () => {
    const img = new Image()
    img.onload = () => {
      const scale = 128 / Math.max(img.width, img.height)
      const w = Math.max(1, Math.round(img.width * scale))
      const h = Math.max(1, Math.round(img.height * scale))
      const canvas = document.createElement('canvas')
      canvas.width = w
      canvas.height = h
      const ctx = canvas.getContext('2d')
      if (!ctx) {
        Message.error('图片处理失败')
        return
      }
      ctx.drawImage(img, 0, 0, w, h)
      logo.value = canvas.toDataURL('image/jpeg', 0.85)
      Message.success('LOGO 已就绪，点击右上角「保存设置」生效')
    }
    img.onerror = () => Message.error('图片解析失败')
    img.src = reader.result as string
  }
  reader.readAsDataURL(file)
}

function removeLogo() {
  logo.value = ''
}

async function save() {
  if (!form.platformName.trim()) {
    Message.warning('平台名称不能为空')
    return
  }
  saving.value = true
  try {
    await settings.update({ ...form, logo: logo.value })
    Message.success('设置已保存并全站生效')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败，请稍后重试')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.set-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}

.panel {
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 20px;
}

.panel-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 16px;
}

.frow {
  margin-bottom: 14px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.frow > label {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-2);
}

.logo-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.logo-preview {
  width: 56px;
  height: 56px;
  flex-shrink: 0;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--fill-1);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  font-size: 22px;
  font-weight: 700;
  color: var(--ink-1);
}

.logo-preview img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.logo-ops {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.preview-box {
  margin-top: 16px;
  padding: 12px 14px;
  border: 1px dashed var(--line);
  border-radius: 8px;
  background: var(--fill-1);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.preview-line {
  font-size: 13px;
  color: var(--ink-1);
}

.meta-line {
  margin-top: 16px;
}

@media (max-width: 960px) {
  .set-grid {
    grid-template-columns: 1fr;
  }
}
</style>
