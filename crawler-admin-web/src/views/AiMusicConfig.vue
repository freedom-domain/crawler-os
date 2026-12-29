<template>
  <div v-loading="loading" class="music-config-panel">
    <p class="config-hint">管理 ACE music 音乐生成服务的服务地址、模型名称与 API Key；保存后立即生效。</p>

    <el-form label-position="top" class="music-config-form" @submit.prevent>
      <el-form-item label="服务地址">
        <el-input
          v-model="form.baseUrl"
          placeholder="例如 http://192.168.31.2:8989"
          clearable
        />
      </el-form-item>
      <el-form-item label="模型名称">
        <el-input v-model="form.model" placeholder="例如 ace_music" clearable />
      </el-form-item>
      <el-form-item label="API Key">
        <el-input
          v-model="form.apiKey"
          type="password"
          show-password
          :disabled="form.clearApiKey"
          :placeholder="apiKeyConfigured ? '已配置，留空保持不变' : '服务未鉴权时留空'"
        />
        <el-checkbox v-model="form.clearApiKey" :disabled="!apiKeyConfigured">
          清除已保存的 API Key
        </el-checkbox>
      </el-form-item>
    </el-form>

    <div class="form-actions">
      <el-button :disabled="loading || saving" @click="loadConfig">重新加载</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading" @click="saveConfig">
        保存配置
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getMusicConfig, updateMusicConfig } from '@/api'

/** 是否已配置 API Key（Key 本身不返回，仅显示状态） */
const apiKeyConfigured = ref(false)
const loading = ref(false)
const saving = ref(false)
const form = reactive({
  baseUrl: '',
  model: '',
  apiKey: '',
  clearApiKey: false
})

const applyConfig = (data: any) => {
  apiKeyConfigured.value = !!data?.apiKeyConfigured
  form.baseUrl = data?.baseUrl || ''
  form.model = data?.model || ''
  // 密钥不回显：每次加载后输入框为空，留空表示保持不变
  form.apiKey = ''
  form.clearApiKey = false
}

const loadConfig = async () => {
  loading.value = true
  try {
    const response: any = await getMusicConfig()
    if (response) applyConfig(response.data)
  } catch {
    // 请求拦截器已提示错误
  } finally {
    loading.value = false
  }
}

const saveConfig = async () => {
  const baseUrl = form.baseUrl.trim()
  const model = form.model.trim()
  if (!baseUrl) {
    ElMessage.warning('请输入服务地址')
    return
  }
  if (!model) {
    ElMessage.warning('请输入模型名称')
    return
  }
  saving.value = true
  try {
    const payload: Record<string, unknown> = { baseUrl, model }
    if (form.clearApiKey) payload.clearApiKey = true
    else if (form.apiKey.trim()) payload.apiKey = form.apiKey.trim()
    const response: any = await updateMusicConfig(payload)
    if (!response) return
    applyConfig(response.data)
    ElMessage.success('音乐生成接口配置已保存并生效')
  } catch {
    // 请求拦截器已提示错误
  } finally {
    saving.value = false
  }
}

// 抽屉使用 destroy-on-close：每次打开重新挂载即加载最新配置
onMounted(loadConfig)
</script>

<style scoped>
.music-config-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.config-hint {
  margin: 0 0 16px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  line-height: 1.6;
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 4px;
}

.music-config-form :deep(.el-checkbox) {
  display: flex;
  margin-top: 8px;
}
</style>