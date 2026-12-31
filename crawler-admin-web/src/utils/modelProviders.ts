export interface ModelProvider {
  id: string
  name: string
  providerType: string
  baseUrl: string
  apiKeyConfigured: boolean
  remark?: string
  chatModelCount?: number
  vectorModelCount?: number
  rerankModelCount?: number
  ttsModelCount?: number
  asrModelCount?: number
  musicModelCount?: number
}

export const PROVIDER_TYPE_LABELS: Record<string, string> = {
  openai: 'OpenAI 兼容',
  vllm: 'vLLM（OpenAI 兼容）',
  ollama: 'Ollama 原生 API',
  dashscope: '阿里云 DashScope',
  voyage: 'Voyage AI',
  jina: 'Jina AI',
  cohere: 'Cohere',
  siliconflow: 'SiliconFlow',
  audiocpp: 'audio.cpp（本地音频推理）',
  acestep: 'ACE-Step（音乐生成）'
}

/** audio.cpp 本地推理服务（audiocpp_server）：默认无鉴权，TTS/ASR 模型无需配置 API Key。 */
export const AUDIOCPP_PROVIDER_TYPE = 'audiocpp'

export const isAudioCppProvider = (providerType: string) => providerType === AUDIOCPP_PROVIDER_TYPE

/** ACE-Step 音乐生成服务：由音乐生成协议档案（acestep15 接口风格）调用，仅供音乐生成模型关联。 */
export const ACESTEP_PROVIDER_TYPE = 'acestep'

/** 各类模型可选的供应商类型，与 AI 服务 ModelProviderService 的校验保持一致。 */
export const CHAT_PROVIDER_TYPES = ['openai', 'vllm', 'ollama']
export const VECTOR_PROVIDER_TYPES = ['openai', 'ollama']
export const RERANK_PROVIDER_TYPES = ['openai', 'dashscope', 'voyage', 'jina', 'cohere', 'siliconflow']
export const TTS_PROVIDER_TYPES = ['openai', 'dashscope', 'siliconflow', AUDIOCPP_PROVIDER_TYPE]
export const ASR_PROVIDER_TYPES = ['openai', 'dashscope', 'siliconflow', AUDIOCPP_PROVIDER_TYPE]
export const ALL_PROVIDER_TYPES = [
  'openai', 'vllm', 'ollama', 'dashscope', 'voyage', 'jina', 'cohere', 'siliconflow',
  AUDIOCPP_PROVIDER_TYPE, ACESTEP_PROVIDER_TYPE
]

export const providerTypeLabel = (providerType: string) =>
  PROVIDER_TYPE_LABELS[providerType] || providerType

export const providerTypeOptions = (types: string[] = ALL_PROVIDER_TYPES) =>
  types.map(type => ({ value: type, label: PROVIDER_TYPE_LABELS[type] || type }))

export const providerOptionLabel = (provider: Pick<ModelProvider, 'name' | 'providerType'>) =>
  `${provider.name}（${providerTypeLabel(provider.providerType)}）`

/** 后端主键为 Long 且按字符串下发，这里只做纯数字校验，避免精度丢失。 */
export const exactProviderId = (id: unknown): string => {
  if (typeof id === 'string' && /^\d+$/.test(id)) return id
  if (typeof id === 'number' && Number.isSafeInteger(id) && id > 0) return String(id)
  throw new Error('供应商 ID 精度无效，请刷新页面后重试')
}

/**
 * 复制配置时的默认名称：「<源名称> 副本」，与已占用名称冲突时自动追加序号（副本 2、副本 3…）。
 * 名称上限默认 128 字符（音乐生成模型等上限更小的配置可传 maxLength），源名称过长时先截断再拼接后缀，保证不超过上限。
 * 仅对当前已加载列表去重，最终唯一性仍由后端校验兜底。
 */
export const uniqueCopyName = (sourceName: string, takenNames: Iterable<string>, maxLength = 128): string => {
  const taken = new Set(takenNames)
  const suffix = ' 副本'
  const stem = sourceName.length > maxLength - suffix.length
    ? sourceName.slice(0, maxLength - suffix.length)
    : sourceName
  const base = `${stem}${suffix}`
  if (!taken.has(base)) return base
  for (let index = 2; index < 100; index += 1) {
    const numbered = `${suffix} ${index}`
    const trimmed = stem.length + numbered.length > maxLength
      ? stem.slice(0, maxLength - numbered.length)
      : stem
    const candidate = `${trimmed}${numbered}`
    if (!taken.has(candidate)) return candidate
  }
  return base
}
