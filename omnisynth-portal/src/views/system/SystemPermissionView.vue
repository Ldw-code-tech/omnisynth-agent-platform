<template>
  <!--
    系统管理 · 权限管理
    仅超级管理员可访问：按角色配置「菜单 / 使用 / 管理」三类权限点。
    生产口径：超级管理员拥有全部权限且不可修改；保存后同步菜单可见性，用户重新登录生效。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>权限管理</h1>
        <div class="desc">按角色分配菜单、使用与管理权限；系统管理权限仅超级管理员拥有。</div>
      </div>
      <div class="acts">
        <span class="chip primary">权限点 {{ permissions.length }} 个</span>
      </div>
    </div>

    <div class="perm-layout">
      <aside class="panel role-panel">
        <div class="panel-h">
          <b>角色</b>
          <span class="small muted">{{ roles.length }} 个</span>
        </div>
        <div class="panel-b role-list">
          <div
            v-for="r in roles"
            :key="r.key"
            class="role-item"
            :class="{ on: r.key === selectedKey }"
            @click="selectRole(r)"
          >
            <div class="ri-main">
              <b>{{ r.name }}</b>
              <span class="small muted">{{ r.permissions.length }} 个权限点</span>
            </div>
            <span v-if="r.key === 'admin'" class="chip purple">超管</span>
          </div>
        </div>
      </aside>

      <div class="panel perm-panel">
        <div class="panel-h">
          <div class="row gap8">
            <b>{{ currentRole?.name || '—' }}</b>
            <span class="chip" :class="locked ? 'purple' : 'primary'">{{ locked ? '全部权限' : `${selected.length} 个已选` }}</span>
          </div>
          <a-button type="primary" :disabled="locked || saving" :loading="saving" @click="save">保存权限</a-button>
        </div>
        <div class="panel-b">
          <div v-if="locked" class="notice warn">
            <icon-lock />
            超级管理员为平台内置最高权限，拥有全部权限且不可修改，避免误锁系统管理入口。
          </div>

          <div v-for="g in groups" :key="g.name" class="perm-group">
            <div class="group-head">
              <b>{{ g.name }}</b>
              <span class="small muted">{{ checkedCount(g.items) }} / {{ g.items.length }}</span>
            </div>
            <div class="perm-grid">
              <label
                v-for="p in g.items"
                :key="p.key"
                class="perm-item"
                :class="{ checked: selected.includes(p.key), disabled: locked }"
              >
                <a-checkbox
                  :model-value="selected.includes(p.key)"
                  :disabled="locked"
                  @change="toggle(p.key, $event)"
                />
                <div class="pi-text">
                  <b>{{ p.name }}</b>
                  <span>{{ p.description }}</span>
                </div>
              </label>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 权限管理
 * 场景：超级管理员为不同角色勾选菜单与操作权限点，控制各角色可见范围与可执行动作。
 * 逻辑：权限目录来自 api.listPermissions()，角色权限来自 api.roles()；
 *      保存调用 api.updateRolePermissions()，同时同步菜单模块并写入审计日志。
 */
import { computed, onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconLock } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { PermissionItem, Role, RoleKey } from '@/types'

const roles = ref<Role[]>([])
const permissions = ref<PermissionItem[]>([])
const selectedKey = ref<RoleKey>('developer')
const selected = ref<string[]>([])
const saving = ref(false)

const currentRole = computed(() => roles.value.find(r => r.key === selectedKey.value))
const locked = computed(() => selectedKey.value === 'admin')

/** 按权限类型分组：菜单 → 使用 → 管理 */
const groups = computed(() =>
  (['菜单', '使用', '管理'] as PermissionItem['type'][]).map(name => ({
    name: name === '菜单' ? '菜单权限' : name === '使用' ? '使用权限' : '管理权限',
    items: permissions.value.filter(p => p.type === name)
  }))
)

function checkedCount(items: PermissionItem[]) {
  return items.filter(p => selected.value.includes(p.key)).length
}

function selectRole(r: Role) {
  selectedKey.value = r.key
  selected.value = [...r.permissions]
}

function toggle(key: string, checked: boolean | (string | number | boolean)[]) {
  const on = checked === true
  if (on) {
    if (!selected.value.includes(key)) selected.value.push(key)
  } else {
    selected.value = selected.value.filter(k => k !== key)
  }
}

async function save() {
  if (locked.value) return
  // 至少保留一个菜单权限，避免角色登录后无任何入口
  if (!selected.value.some(k => k.startsWith('menu:'))) {
    Message.warning('请至少保留一个菜单权限')
    return
  }
  saving.value = true
  try {
    roles.value = await api.updateRolePermissions(selectedKey.value, selected.value)
    const updated = roles.value.find(r => r.key === selectedKey.value)
    if (updated) selected.value = [...updated.permissions]
    Message.success('权限已保存，相关用户重新登录后生效')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  roles.value = api.roles()
  permissions.value = api.listPermissions()
  const role = roles.value.find(r => r.key === selectedKey.value) || roles.value[0]
  if (role) selectRole(role)
})
</script>

<style scoped>
.perm-layout {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}
.role-panel {
  position: sticky;
  top: 0;
}
.role-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.role-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 11px;
  border-radius: 8px;
  border: 1px solid transparent;
  cursor: pointer;
  transition: 0.15s;
}
.role-item:hover {
  background: var(--line-2);
}
.role-item.on {
  background: var(--brand-bg);
  border-color: #c7d6ff;
}
.ri-main b {
  display: block;
  font-size: 13px;
}
.ri-main span {
  display: block;
  margin-top: 2px;
}
.perm-group + .perm-group {
  margin-top: 20px;
  border-top: 1px dashed var(--line);
  padding-top: 18px;
}
.group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}
.group-head b {
  font-size: 13.5px;
}
.perm-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.perm-item {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 11px;
  border: 1px solid var(--line);
  border-radius: 9px;
  cursor: pointer;
  transition: 0.15s;
  background: #fff;
}
.perm-item:hover {
  border-color: #c7d6ff;
}
.perm-item.checked {
  border-color: #c7d6ff;
  background: #f7faff;
}
.perm-item.disabled {
  cursor: not-allowed;
  opacity: 0.72;
}
.pi-text {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.pi-text b {
  font-size: 12.5px;
}
.pi-text span {
  font-size: 11px;
  color: var(--ink-3);
  line-height: 1.5;
}
.notice {
  margin-bottom: 16px;
}
@media (max-width: 1100px) {
  .perm-layout {
    grid-template-columns: 1fr;
  }
  .role-panel {
    position: static;
  }
  .perm-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 720px) {
  .perm-grid {
    grid-template-columns: 1fr;
  }
}
</style>
