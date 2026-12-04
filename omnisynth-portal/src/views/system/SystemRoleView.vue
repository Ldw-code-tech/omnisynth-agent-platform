<template>
  <!--
    系统管理 · 角色管理
    仅超级管理员可访问：查看五类内置角色的职责、成员数量与授权范围。
    「超级管理员」为平台内置最高权限，不可编辑；其余角色可调整名称、描述与可见菜单。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>角色管理</h1>
        <div class="desc">维护角色职责与菜单授权；细粒度权限点请前往「权限管理」。</div>
      </div>
      <div class="acts">
        <a-button @click="router.push('/system/permissions')">
          <template #icon><icon-lock /></template>
          权限管理
        </a-button>
      </div>
    </div>

    <div class="role-grid">
      <div v-for="r in roles" :key="r.key" class="role-card" :class="{ admin: r.key === 'admin' }">
        <div class="rc-head">
          <div class="rc-title">
            <div class="rc-icon" :class="r.key">{{ r.name.slice(0, 1) }}</div>
            <div>
              <b>{{ r.name }}</b>
              <div class="small muted">{{ r.key }}</div>
            </div>
          </div>
          <span class="chip" :class="r.key === 'admin' ? 'purple' : 'primary'">
            {{ r.key === 'admin' ? '超级管理员' : `${userCount(r.key)} 人` }}
          </span>
        </div>

        <p class="rc-desc">{{ r.description }}</p>

        <div class="rc-block">
          <span class="rc-label">可见菜单</span>
          <div class="tag-wrap">
            <span v-for="m in r.modules" :key="m" class="chip">{{ moduleName(m) }}</span>
            <span v-if="!r.modules.length" class="small muted">未授权任何菜单</span>
          </div>
        </div>

        <div class="rc-block">
          <span class="rc-label">管理权限</span>
          <div class="tag-wrap">
            <span v-for="m in r.manage.slice(0, 5)" :key="m" class="chip warning">{{ m }}</span>
            <span v-if="r.manage.length > 5" class="chip">+{{ r.manage.length - 5 }}</span>
            <span v-if="!r.manage.length" class="small muted">纯使用角色</span>
          </div>
        </div>

        <div class="rc-foot">
          <span class="small muted">权限点 {{ r.permissions.length }} 个</span>
          <a-button v-if="r.key !== 'admin'" size="small" @click="openEdit(r)">
            <template #icon><icon-edit /></template>
            编辑角色
          </a-button>
          <span v-else class="chip purple">系统管理独占 · 不可编辑</span>
        </div>
      </div>
    </div>

    <a-modal
      v-model:visible="visible"
      title="编辑角色"
      :width="520"
      :on-before-ok="submit"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="角色名称" required>
          <a-input v-model="form.name" :max-length="20" show-word-limit />
        </a-form-item>
        <a-form-item label="角色描述">
          <a-textarea v-model="form.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="120" show-word-limit />
        </a-form-item>
        <a-form-item label="可见菜单" required>
          <a-checkbox-group v-model="form.modules">
            <a-checkbox v-for="m in MODULE_OPTIONS" :key="m.key" :value="m.key" :disabled="m.key === 'system'">
              {{ m.label }}
            </a-checkbox>
          </a-checkbox-group>
        </a-form-item>
        <div class="notice info">
          <icon-info-circle />
          系统管理仅超级管理员可见；保存后将同步该角色的菜单权限点，用户需重新登录生效。
        </div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 角色管理
 * 场景：超级管理员查看五类内置角色的职责边界与成员数量，调整非管理员角色的可见菜单。
 * 逻辑：角色来自 api.roles()，成员数由 api.listUsers() 聚合；
 *      保存时同步 menu:* 权限点，保证菜单裁剪与权限管理页一致。
 */
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconEdit, IconInfoCircle, IconLock } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { Role, RoleKey, User } from '@/types'

const router = useRouter()

const MODULE_OPTIONS = [
  { key: 'home', label: '首页' },
  { key: 'square', label: '智能体广场' },
  { key: 'work', label: '我的工作' },
  { key: 'create', label: '创建中心' },
  { key: 'govern', label: '治理中心' },
  { key: 'operate', label: '运营中心' },
  { key: 'developer', label: '开发者中心' },
  { key: 'system', label: '系统管理（仅超级管理员）' }
]

const roles = ref<Role[]>([])
const users = ref<User[]>([])
const visible = ref(false)
const editingKey = ref<RoleKey | null>(null)
const form = reactive({ name: '', description: '', modules: [] as string[] })

function userCount(key: RoleKey) {
  return users.value.filter(u => u.role === key).length
}

function moduleName(key: string) {
  return MODULE_OPTIONS.find(m => m.key === key)?.label || key
}

async function load() {
  roles.value = api.roles()
  users.value = await api.listUsers()
}

function openEdit(r: Role) {
  if (r.key === 'admin') {
    Message.warning('超级管理员为平台内置角色，不可编辑')
    return
  }
  editingKey.value = r.key
  Object.assign(form, { name: r.name, description: r.description, modules: [...r.modules] })
  visible.value = true
}

async function submit(): Promise<boolean> {
  if (!form.name.trim()) {
    Message.warning('请输入角色名称')
    return false
  }
  if (!form.modules.length) {
    Message.warning('请至少保留一个可见菜单')
    return false
  }
  const target = roles.value.find(r => r.key === editingKey.value)
  if (!target) return false
  const permissions = [
    ...target.permissions.filter(p => !p.startsWith('menu:')),
    ...form.modules.map(m => `menu:${m}`)
  ]
  try {
    roles.value = await api.saveRole({
      ...target,
      name: form.name.trim(),
      description: form.description.trim(),
      modules: [...form.modules],
      permissions
    })
    Message.success('角色已更新，相关用户重新登录后生效')
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

onMounted(load)
</script>

<style scoped>
.role-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
.role-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.role-card.admin {
  border-color: #d9c8ff;
  background: linear-gradient(150deg, #fbf8ff, #fff 60%);
}
.rc-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.rc-title {
  display: flex;
  align-items: center;
  gap: 10px;
}
.rc-title b {
  font-size: 15px;
}
.rc-icon {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-weight: 700;
  background: linear-gradient(135deg, #165dff, #7b61ff);
}
.rc-icon.admin {
  background: linear-gradient(135deg, #7b61ff, #f759ab);
}
.rc-desc {
  color: var(--ink-3);
  font-size: 12.5px;
  line-height: 1.7;
  margin: 0;
  min-height: 42px;
}
.rc-block {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.rc-label {
  font-size: 11.5px;
  color: var(--ink-3);
  letter-spacing: 0.4px;
}
.tag-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.rc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px dashed var(--line);
  padding-top: 12px;
  margin-top: auto;
}
@media (max-width: 1000px) {
  .role-grid {
    grid-template-columns: 1fr;
  }
}
</style>
