<script setup>
import { computed, onMounted, ref } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { isAdministrator } from '@/utils/adminAccess'
import { IDENTITY_ROLES } from '@/utils/teachingIdentity'

const props = defineProps({ blocked: Boolean })
const auth = useAuthStore()
const displayName = computed(() => auth.user?.nickname || auth.user?.username || '我的账户')
const avatarLetter = computed(() => Array.from(displayName.value)[0]?.toLocaleUpperCase() || '我')
const busy = ref(false), checked = ref(false), error = ref(''), updated = ref('')
const roleLabel = computed(() => ({ ...IDENTITY_ROLES, ADMIN: '学校管理员', STUDENT: '校园用户' })[auth.user?.role] || '待核验')
async function verify() {
  if (busy.value || props.blocked) return
  busy.value = true; error.value = ''; checked.value = false
  try {
    await auth.loadCurrentUser()
    checked.value = true
    updated.value = new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
  } catch { error.value = '身份核验未完成，暂不展示后台入口。请检查连接后重试' }
  finally { busy.value = false }
}
onMounted(verify)
defineExpose({ busy })
</script>

<template>
  <section class="identity-panel" aria-labelledby="account-identity-title" :aria-busy="busy">
    <span class="identity-avatar" aria-hidden="true">{{ avatarLetter }}</span>
    <div class="identity-copy">
      <h2 id="account-identity-title">{{ displayName }}</h2>
      <div class="identity-meta">
        <span>@{{ auth.user?.username || '未读取' }}</span>
        <span class="identity-sep" aria-hidden="true">·</span>
        <span class="identity-role" :title="checked ? `服务器身份已核验 · ${updated}` : '身份以服务器核验结果为准'">{{ busy ? '核验中' : checked ? roleLabel : '待核验' }}</span>
      </div>
    </div>
    <div v-if="error || (checked && isAdministrator(auth.user))" class="identity-actions">
      <RouterLink v-if="checked && isAdministrator(auth.user)" to="/admin" class="identity-admin-link">管理后台</RouterLink>
      <button v-if="error" type="button" :disabled="busy || blocked" @click="verify">重试核验</button>
    </div>
    <p v-if="error" class="identity-error" role="alert">{{ error }}</p>
  </section>
</template>

<style scoped>
.identity-panel {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px 16px;
  margin: 0;
  padding: 18px 20px;
  border: 1px solid rgba(0, 0, 0, 0.06);
  border-radius: 16px;
  background: #ffffff;
}
.identity-avatar {
  display: grid;
  place-items: center;
  flex: none;
  width: 52px;
  height: 52px;
  border-radius: 999px;
  background: #f2f2f7;
  color: #1d1d1f;
  font-size: 20px;
  font-weight: 640;
}
.identity-copy {
  flex: 1 1 180px;
  min-width: 0;
  display: grid;
  gap: 3px;
}
.identity-copy h2 {
  margin: 0;
  font-size: 19px;
  line-height: 1.3;
  font-weight: 650;
  letter-spacing: -0.02em;
  color: #1d1d1f;
  overflow-wrap: anywhere;
}
.identity-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 13px;
  color: #6e6e73;
}
.identity-sep {
  color: #aeaeb2;
}
.identity-role {
  color: #6e6e73;
}
.identity-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-left: auto;
}
.identity-actions button,
.identity-admin-link {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid rgba(0, 0, 0, 0.1);
  border-radius: 999px;
  background: #ffffff;
  color: #1d1d1f;
  font: inherit;
  font-size: 13px;
  font-weight: 560;
  text-decoration: none;
  cursor: pointer;
  transition: background-color 140ms ease, border-color 140ms ease;
}
.identity-actions button:hover:not(:disabled),
.identity-admin-link:hover {
  background: #f5f5f7;
  border-color: rgba(0, 0, 0, 0.16);
}
.identity-actions :focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 2px;
}
.identity-actions button:disabled {
  opacity: 0.55;
  cursor: wait;
}
.identity-error {
  flex-basis: 100%;
  margin: 0;
  color: #d70015;
  font-size: 13px;
  line-height: 1.5;
}
@media (max-width: 600px) {
  .identity-panel { padding: 16px; gap: 12px; }
  .identity-avatar { width: 46px; height: 46px; font-size: 18px; }
  .identity-actions { margin-left: 0; }
}
</style>
