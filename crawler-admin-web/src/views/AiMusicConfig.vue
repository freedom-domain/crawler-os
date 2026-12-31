<template>
  <div v-loading="loading" class="music-config-panel">
    <p class="config-hint">配置音乐 AI 辅助生成的 Token 预算与 whisperX 歌词对齐服务，保存后立即生效；音乐生成模型（供应商、服务地址、模型、API Key 与生成参数默认值）在模型管理页「音乐生成」标签维护。</p>

    <el-form label-position="top" class="music-config-form" @submit.prevent>
      <el-divider content-position="left">AI 辅助 Token 预算</el-divider>
      <div class="token-budget-grid">
        <el-form-item label="AI 名称">
          <el-input-number v-model="form.musicAssistNameTokens" :min="128" :max="32768" :step="100" controls-position="right" />
        </el-form-item>
        <el-form-item label="AI 描述">
          <el-input-number v-model="form.musicAssistDescriptionTokens" :min="128" :max="32768" :step="100" controls-position="right" />
        </el-form-item>
        <el-form-item label="AI 歌词">
          <el-input-number v-model="form.musicAssistLyricsTokens" :min="128" :max="32768" :step="100" controls-position="right" />
        </el-form-item>
        <el-form-item label="一键生成">
          <el-input-number v-model="form.musicAssistAllTokens" :min="128" :max="32768" :step="100" controls-position="right" />
        </el-form-item>
        <el-form-item label="时长推荐">
          <el-input-number v-model="form.musicAssistDurationTokens" :min="128" :max="32768" :step="100" controls-position="right" />
        </el-form-item>
      </div>

      <el-divider content-position="left">whisperX 歌词对齐</el-divider>
      <div class="token-budget-grid">
        <el-form-item label="服务地址">
          <el-input v-model="form.whisperxBaseUrl" maxlength="512" clearable placeholder="例如 http://192.168.31.2:8200" />
          <small class="field-hint">whisperX 对齐服务基础地址；留空保存即停用歌词对齐功能</small>
        </el-form-item>
        <el-form-item label="默认语言">
          <el-input v-model="form.whisperxLanguage" maxlength="32" clearable placeholder="如 zh / en；留空由服务端自动检测" />
        </el-form-item>
        <el-form-item label="对齐超时（秒）">
          <el-input-number v-model="form.whisperxTimeoutSeconds" :min="10" :max="7200" :step="30" controls-position="right" />
          <small class="field-hint">CPU 转写+对齐可达分钟级，建议保留较大超时</small>
        </el-form-item>
      </div>
    </el-form>

    <div class="form-actions">
      <el-button :disabled="loading || saving" @click="loadAll">重新加载</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading" @click="saveConfig">
        保存配置
      </el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getMusicConfig,
  updateMusicConfig
} from '@/api'

const loading = ref(false)
const saving = ref(false)

const form = reactive({
  musicAssistNameTokens: 1000,
  musicAssistDescriptionTokens: 1500,
  musicAssistLyricsTokens: 3000,
  musicAssistAllTokens: 8000,
  musicAssistDurationTokens: 1000,
  whisperxBaseUrl: '',
  whisperxLanguage: '',
  whisperxTimeoutSeconds: 600
})

const applyConfig = (data: any) => {
  form.musicAssistNameTokens = data?.musicAssistNameTokens ?? 1000
  form.musicAssistDescriptionTokens = data?.musicAssistDescriptionTokens ?? 1500
  form.musicAssistLyricsTokens = data?.musicAssistLyricsTokens ?? 3000
  form.musicAssistAllTokens = data?.musicAssistAllTokens ?? 8000
  form.musicAssistDurationTokens = data?.musicAssistDurationTokens ?? 1000
  form.whisperxBaseUrl = data?.whisperxBaseUrl ?? ''
  form.whisperxLanguage = data?.whisperxLanguage ?? ''
  form.whisperxTimeoutSeconds = data?.whisperxTimeoutSeconds ?? 600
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
  saving.value = true
  try {
    const payload: Record<string, unknown> = {
      musicAssistNameTokens: form.musicAssistNameTokens,
      musicAssistDescriptionTokens: form.musicAssistDescriptionTokens,
      musicAssistLyricsTokens: form.musicAssistLyricsTokens,
      musicAssistAllTokens: form.musicAssistAllTokens,
      musicAssistDurationTokens: form.musicAssistDurationTokens,
      whisperxBaseUrl: form.whisperxBaseUrl,
      whisperxLanguage: form.whisperxLanguage,
      whisperxTimeoutSeconds: form.whisperxTimeoutSeconds
    }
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

const loadAll = () => {
  loadConfig()
}

// 抽屉使用 destroy-on-close：每次打开重新挂载即加载最新配置
onMounted(loadAll)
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

/* AI 辅助 Token 预算：两列网格 */
.token-budget-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}

.field-hint {
  display: block;
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 4px;
}
</style>
