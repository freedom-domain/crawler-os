import request from './request'
import { useUserStore } from '@/stores/user'

export const login = (data: { username: string; password: string }) =>
  request.post('/user/login', data)

export const getMenu = () => request.get('/user/menu')

export const userPage = (params: any) => request.get('/user/page', { params })
export const userDetail = (id: number) => request.get(`/user/${id}`)
export const userCreate = (data: any) => request.post('/user/register', data)
export const userUpdate = (id: number, data: any) => request.put(`/user/${id}`, data)
export const userDelete = (id: number) => request.delete(`/user/${id}`)
export const userChangePassword = (data: { userId: number; oldPassword: string; newPassword: string }) =>
  request.put('/user/password', data)

export const roleList = () => request.get('/role')
export const roleCreate = (data: any) => request.post('/role', data)
export const roleUpdate = (id: number, data: any) => request.put(`/role/${id}`, data)
export const roleDelete = (id: number) => request.delete(`/role/${id}`)
export const rolePermissions = (id: number) => request.get(`/role/${id}/permissions`)
export const roleAssignPermissions = (data: any) => request.put('/role/permissions', data)

export const permissionTree = () => request.get('/permission')
export const permissionCreate = (data: any) => request.post('/permission', data)
export const permissionUpdate = (id: number, data: any) => request.put(`/permission/${id}`, data)
export const permissionDelete = (id: number) => request.delete(`/permission/${id}`)
export const getRagConfig = () => request.get('/ai/rag/config')
export const updateRagConfig = (data: any) => request.put('/ai/rag/config', data)
export interface AiManagementPageParams {
  page: number
  pageSize: number
  keyword?: string
  provider?: string
  providerId?: string
  providerType?: string
  apiKeyStatus?: string
  sourceType?: string
  enabled?: boolean
}
export interface ModelDiscoveryPayload {
  modelId: string | null
  providerId?: string
  provider?: string
  baseUrl?: string
  apiKey?: string
}
export const getModelProviders = () => request.get('/ai/rag/model-providers')
export const getModelProviderPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/model-providers/page', { params })
export const createModelProvider = (data: any) => request.post('/ai/rag/model-providers', data)
export const updateModelProvider = (id: string, data: any) => request.put(`/ai/rag/model-providers/${id}`, data)
export const deleteModelProvider = (id: string) => request.delete(`/ai/rag/model-providers/${id}`)
export const getModelProviderApiKey = (id: string) => request.get(`/ai/rag/model-providers/${id}/api-key`)
export const updateModelProviderApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/model-providers/${id}/api-key`, { apiKey })
// audio.cpp 模型加载/卸载：加载/卸载耗时可能较长（加载权重、等待在途推理），接口不设超时限制
export const getAudioCppModels = (providerId: string) =>
  request.get('/ai/rag/audio-cpp/models', { params: { providerId } })
/** 在 audio.cpp 服务端新增并加载模型：id/path/family 必填，task/mode 缺省 tts/offline，device 可选 */
export const addAudioCppModel = (data: {
  providerId: string
  id: string
  path: string
  family: string
  task: string
  mode: string
  device?: number
}) => request.post('/ai/rag/audio-cpp/models/add', data, { timeout: 0 })
/** 同步/恢复：把备份中、audio.cpp 服务端已不存在的模型重新注册（服务重启后动态模型丢失时用）；逐个加载耗时可能较长 */
export const syncAudioCppModels = (providerId: string) =>
  request.post('/ai/rag/audio-cpp/models/sync', { providerId }, { timeout: 0 })
export const loadAudioCppModel = (providerId: string, model: string) =>
  request.post('/ai/rag/audio-cpp/models/load', { providerId, model }, { timeout: 0 })
export const unloadAudioCppModel = (providerId: string, model: string) =>
  request.post('/ai/rag/audio-cpp/models/unload', { providerId, model }, { timeout: 0 })
export const unloadAllAudioCppModels = (providerId: string) =>
  request.post('/ai/rag/audio-cpp/models/unload-all', { providerId }, { timeout: 0 })
export const getAssistants = () => request.get('/ai/rag/assistants')
export const getAssistantPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/assistants/page', { params })
export const getAssistantRoles = () => request.get('/ai/rag/assistant-roles')
export const getAssistantRolePage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/assistant-roles/page', { params })
export const getEnabledAssistantRoles = () => request.get('/ai/rag/assistant-roles/enabled')
export const createAssistantRole = (data: any) => request.post('/ai/rag/assistant-roles', data)
export const updateAssistantRole = (id: string, data: any) =>
  request.put(`/ai/rag/assistant-roles/${id}`, data)
export const deleteAssistantRole = (id: string) => request.delete(`/ai/rag/assistant-roles/${id}`)
export const getChatAssistants = () => request.get('/ai/chat/conversations/assistants')
export const createAssistant = (data: any) => request.post('/ai/rag/assistants', data)
export const updateAssistant = (id: string, data: any) => request.put(`/ai/rag/assistants/${id}`, data)
export const deleteAssistant = (id: string) => request.delete(`/ai/rag/assistants/${id}`)
export const getKnowledgeBases = () => request.get('/ai/rag/knowledge-bases')
export const getKnowledgeBasePage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/knowledge-bases/page', { params })
export const createKnowledgeBase = (data: any) => request.post('/ai/rag/knowledge-bases', data)
export const updateKnowledgeBase = (id: string, data: any) => request.put(`/ai/rag/knowledge-bases/${id}`, data)
export const deleteKnowledgeBase = (id: string) => request.delete(`/ai/rag/knowledge-bases/${id}`)
export const getKnowledgeBaseUploadedDocuments = (id: string) =>
  request.get(`/ai/rag/knowledge-bases/${id}/documents`)
export const uploadKnowledgeBaseDocument = (id: string, file: File) => {
  const formData = new FormData()
  formData.append('file', file)
  return request.post(`/ai/rag/knowledge-bases/${id}/documents`, formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 0
  })
}
export const deleteKnowledgeBaseUploadedDocument = (id: string, documentId: string) =>
  request.delete(`/ai/rag/knowledge-bases/${id}/documents/${encodeURIComponent(documentId)}`)
export const getVectorModels = () => request.get('/ai/rag/vector-models')
export const getVectorModelPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/vector-models/page', { params })
export const discoverVectorModels = (data: ModelDiscoveryPayload) =>
  request.post('/ai/rag/vector-models/discover', data)
export const createVectorModel = (data: any) => request.post('/ai/rag/vector-models', data)
export const updateVectorModel = (id: string, data: any) => request.put(`/ai/rag/vector-models/${id}`, data)
export const deleteVectorModel = (id: string) => request.delete(`/ai/rag/vector-models/${id}`)
export const getVectorModelApiKey = (id: string) => request.get(`/ai/rag/vector-models/${id}/api-key`)
export const updateVectorModelApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/vector-models/${id}/api-key`, { apiKey })
export const getChunkStrategies = () => request.get('/ai/rag/chunk-strategies')
export const createChunkStrategy = (data: any) => request.post('/ai/rag/chunk-strategies', data)
export const updateChunkStrategy = (id: string, data: any) =>
  request.put(`/ai/rag/chunk-strategies/${id}`, data)
export const deleteChunkStrategy = (id: string) =>
  request.delete(`/ai/rag/chunk-strategies/${id}`)
export const getChatModels = () => request.get('/ai/rag/chat-models')
export const getChatModelPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/chat-models/page', { params })
export const discoverChatModels = (data: ModelDiscoveryPayload) =>
  request.post('/ai/rag/chat-models/discover', data)
export const getChatModelApiKey = (id: string) => request.get(`/ai/rag/chat-models/${id}/api-key`)
export const updateChatModelApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/chat-models/${id}/api-key`, { apiKey })
export const createChatModel = (data: any) => request.post('/ai/rag/chat-models', data)
export const updateChatModel = (id: string, data: any) => request.put(`/ai/rag/chat-models/${id}`, data)
export const deleteChatModel = (id: string) => request.delete(`/ai/rag/chat-models/${id}`)
export const getRerankModels = () => request.get('/ai/rag/rerank-models')
export const getRerankModelPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/rerank-models/page', { params })
export const discoverRerankModels = (data: ModelDiscoveryPayload) =>
  request.post('/ai/rag/rerank-models/discover', data)
export const getRerankModelApiKey = (id: string) => request.get(`/ai/rag/rerank-models/${id}/api-key`)
export const updateRerankModelApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/rerank-models/${id}/api-key`, { apiKey })
export const createRerankModel = (data: any) => request.post('/ai/rag/rerank-models', data)
export const updateRerankModel = (id: string, data: any) => request.put(`/ai/rag/rerank-models/${id}`, data)
export const deleteRerankModel = (id: string) => request.delete(`/ai/rag/rerank-models/${id}`)
export const getTtsModels = () => request.get('/ai/rag/tts-models')
export const getTtsModelPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/tts-models/page', { params })
export const discoverTtsModels = (data: ModelDiscoveryPayload) =>
  request.post('/ai/rag/tts-models/discover', data)
export const getTtsModelApiKey = (id: string) => request.get(`/ai/rag/tts-models/${id}/api-key`)
export const updateTtsModelApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/tts-models/${id}/api-key`, { apiKey })
export const createTtsModel = (data: any) => request.post('/ai/rag/tts-models', data)
export const updateTtsModel = (id: string, data: any) => request.put(`/ai/rag/tts-models/${id}`, data)
export const deleteTtsModel = (id: string) => request.delete(`/ai/rag/tts-models/${id}`)
// 语音合成：生成、历史、音频与删除
export const ttsGenerate = (data: { modelId: string; text: string; voice?: string }) =>
  request.post('/ai/tts/generate', data, { timeout: 180000 })
export const ttsHistoryPage = (params: { page: number; pageSize: number; keyword?: string }) =>
  request.get('/ai/tts/history', { params })
export const ttsHistoryAudio = (id: string) =>
  request.get(`/ai/tts/history/${id}/audio`, { responseType: 'blob' })
export const deleteTtsHistory = (id: string) => request.delete(`/ai/tts/history/${id}`)
// 音乐生成：生成、历史、音频与删除（生成耗时不可预知，接口不设超时限制）
export const musicGenerate = (data: {
  name?: string
  style?: string
  theme?: string
  mood?: string
  prompt: string
  lyrics?: string
  durationSec?: number
  seed?: number
  steps?: number
  samplerMode?: string
  loopDepth?: number
  language?: string
  protocolId?: number
}) => request.post('/ai/music/generate', data, { timeout: 0 })
/** 音乐生成历史分页：favorite=true 仅返回已收藏曲目（不传/false 不限制） */
export const musicHistoryPage = (params: { page: number; pageSize: number; keyword?: string; style?: string; favorite?: boolean }) =>
  request.get('/ai/music/history', { params })
export const musicHistoryDetail = (id: string) => request.get(`/ai/music/history/${id}`)
export const musicAssist = (data: {
  type: 'name' | 'description' | 'lyrics'
  name?: string
  style?: string
  prompt?: string
  lyrics?: string
  chatModelId?: string
}) => request.post('/ai/music/assist', data)
export const musicAssistAll = (data: {
  name?: string
  theme?: string
  mood?: string
  instrument?: string
  style?: string
  prompt?: string
  lyrics?: string
  chatModelId?: string
}) => request.post('/ai/music/assist-all', data)
/** AI 单独推荐歌曲时长：按名称/风格描述/歌词上下文推荐秒数（仅 1 秒下限，时长不设上限） */
export const musicAssistDuration = (data: {
  name?: string
  prompt?: string
  lyrics?: string
  chatModelId?: string
}) => request.post('/ai/music/assist-duration', data)
export const musicHistoryAudio = (id: string) =>
  request.get(`/ai/music/history/${id}/audio`, { responseType: 'blob', timeout: 0 })
export const musicHistoryLyrics = (id: string) =>
  request.get(`/ai/music/history/${id}/lyrics`)
/** 歌词对齐（异步任务）：engine 可选（whisperx/stars，本次对齐使用的引擎），不传用接口配置所选引擎；提交即返回最新记录（alignStatus=ALIGNING）；完成后轮询详情接口获取 ALIGNED/FAILED */
export const alignMusicLyrics = (id: string, engine?: string) =>
  request.post(`/ai/music/history/${id}/align-lyrics`, {}, engine ? { params: { engine } } : undefined)
/** 默认对齐引擎：接口配置当前所选的歌词对齐引擎（whisperx/stars），对齐引擎选择弹窗默认值 */
export const musicAlignDefaultEngine = () => request.get('/ai/music/align-default-engine')
export const renameMusicHistory = (id: string, name: string) =>
  request.put(`/ai/music/history/${id}/name`, { name })
/** 收藏/取消收藏曲目：已收藏的曲目禁止删除（单条/批量删除均被后端拦截，需先取消收藏） */
export const setMusicHistoryFavorite = (id: string, favorite: boolean) =>
  request.put(`/ai/music/history/${id}/favorite`, null, { params: { favorite } })
export const updateMusicHistory = (id: string, data: {
  name: string
  theme?: string
  mood?: string
  style?: string
  prompt: string
  lyrics?: string
}) => request.put(`/ai/music/history/${id}`, data)
export const deleteMusicHistory = (id: string) => request.delete(`/ai/music/history/${id}`)
export const deleteMusicHistoryBatch = (ids: (string | number)[]) =>
  request.delete('/ai/music/history/batch', { data: { ids } })
// 音乐生成接口配置（ACE music 服务地址/模型/API Key，仅管理员）
export const getMusicConfig = () => request.get('/ai/music/config')
export const updateMusicConfig = (data: Record<string, unknown>) => request.put('/ai/music/config', data)

// 音乐自动生成任务：按配置（间隔/风格描述/时长/语言/协议）周期性自动排队生成音乐，生成记录归属当前用户
export const musicAutoGenTasks = () => request.get('/ai/music/auto-gen-tasks')
export const createMusicAutoGenTask = (data: {
  name?: string
  chatModelId?: string
  theme?: string
  mood?: string
  style?: string
  instrument?: string
  prompt?: string
  durationSec?: number
  language?: string
  protocolId?: string
  intervalMin: number
  enabled?: boolean
}) => request.post('/ai/music/auto-gen-tasks', data)
export const updateMusicAutoGenTask = (id: number, data: {
  name?: string
  chatModelId?: string
  theme?: string
  mood?: string
  style?: string
  instrument?: string
  prompt?: string
  durationSec?: number
  language?: string
  protocolId?: string
  intervalMin: number
  enabled?: boolean
}) => request.put(`/ai/music/auto-gen-tasks/${id}`, data)
export const toggleMusicAutoGenTask = (id: number, enabled: boolean) =>
  request.put(`/ai/music/auto-gen-tasks/${id}/toggle`, null, { params: { enabled } })
/** 立即运行：手动触发一次（异步执行：AI 创作与生成在后台进行，请求立即返回） */
export const runMusicAutoGenTaskNow = (id: number) =>
  request.post(`/ai/music/auto-gen-tasks/${id}/run`)
export const deleteMusicAutoGenTask = (id: number) => request.delete(`/ai/music/auto-gen-tasks/${id}`)
/** 运行记录（分页，按运行时间倒序）：该任务每次运行（定时/立即）快照的全部参数与结果 */
export const musicAutoGenTaskRuns = (id: number, params: { page: number; pageSize: number }) =>
  request.get(`/ai/music/auto-gen-tasks/${id}/runs`, { params })

/** 音乐生成模型（协议档案）：服务地址与默认 API Key 来自所选供应商，生成表单按此选择 */
export const musicProtocols = () => request.get('/ai/music/protocols')
export const createMusicProtocol = (data: {
  name: string
  apiStyle: string
  providerId: string | number
  model: string
  apiKey?: string
  clearApiKey?: boolean
  sortOrder?: number
  enabled?: boolean
  /** true=设为默认音乐生成模型（全局唯一，替换当前默认） */
  defaultModel?: boolean
  /** 生成参数默认（可空=按全局默认 200/600/15/ab3/2/auto 生效） */
  defaultDurationSec?: number
  maxDurationSec?: number
  minDurationSec?: number
  defaultSteps?: number
  defaultSamplerMode?: string
  defaultLoopDepth?: number
  defaultLanguage?: string
  /** 音频格式：mp3/wav，仅 ACE-Step 1.5 生效（可空=不修改） */
  audioFormat?: string
}) => request.post('/ai/music/protocols', data)
export const updateMusicProtocol = (id: number, data: {
  name: string
  apiStyle: string
  providerId: string | number
  model: string
  apiKey?: string
  clearApiKey?: boolean
  sortOrder?: number
  enabled?: boolean
  /** true=设为默认音乐生成模型（全局唯一，替换当前默认） */
  defaultModel?: boolean
  /** 生成参数默认（可空=不修改） */
  defaultDurationSec?: number
  maxDurationSec?: number
  minDurationSec?: number
  defaultSteps?: number
  defaultSamplerMode?: string
  defaultLoopDepth?: number
  defaultLanguage?: string
  /** 音频格式：mp3/wav，仅 ACE-Step 1.5 生效（可空=不修改） */
  audioFormat?: string
}) => request.put(`/ai/music/protocols/${id}`, data)
export const deleteMusicProtocol = (id: number) => request.delete(`/ai/music/protocols/${id}`)
export const getAsrModels = () => request.get('/ai/rag/asr-models')
export const getAsrModelPage = (params: AiManagementPageParams) =>
  request.get('/ai/rag/asr-models/page', { params })
export const discoverAsrModels = (data: ModelDiscoveryPayload) =>
  request.post('/ai/rag/asr-models/discover', data)
export const getAsrModelApiKey = (id: string) => request.get(`/ai/rag/asr-models/${id}/api-key`)
export const updateAsrModelApiKey = (id: string, apiKey: string) =>
  request.put(`/ai/rag/asr-models/${id}/api-key`, { apiKey })
export const createAsrModel = (data: any) => request.post('/ai/rag/asr-models', data)
export const updateAsrModel = (id: string, data: any) => request.put(`/ai/rag/asr-models/${id}`, data)
export const deleteAsrModel = (id: string) => request.delete(`/ai/rag/asr-models/${id}`)
export const syncRagIndex = (knowledgeBaseId?: string) =>
  request.post('/ai/rag/sync', undefined, {
    timeout: 0,
    params: knowledgeBaseId ? { knowledgeBaseId } : undefined
  })
export const syncRagIndexIncremental = (knowledgeBaseId?: string) =>
  request.post('/ai/rag/sync/incremental', undefined, {
    timeout: 0,
    params: knowledgeBaseId ? { knowledgeBaseId } : undefined
  })
export const clearKnowledgeVectorIndex = (knowledgeBaseId: string) =>
  request.post('/ai/rag/vector-index/clear', undefined, {
    timeout: 0,
    params: { knowledgeBaseId }
  })
export const getRagSyncTask = (taskId: string) =>
  request.get(`/ai/rag/sync/tasks/${encodeURIComponent(taskId)}`)
export const getLatestRagSyncTask = (knowledgeBaseId?: string) =>
  request.get('/ai/rag/sync/tasks/latest', {
    params: knowledgeBaseId ? { knowledgeBaseId } : undefined
  })
export const cancelRagSyncTask = (taskId: string) =>
  request.post(`/ai/rag/sync/tasks/${encodeURIComponent(taskId)}/cancel`)
export const getKnowledgeBaseStats = (knowledgeBaseId?: string) =>
  request.get('/ai/rag/knowledge/stats', { params: knowledgeBaseId ? { knowledgeBaseId } : undefined })
export const getKnowledgeBaseDocuments = (params: {
  knowledgeBaseId?: string
  page: number
  pageSize: number
  keyword: string
  includeExcluded: boolean
  vectorized?: boolean
}) => request.get('/ai/rag/knowledge/documents', { params })
export const getKnowledgeBaseDocument = (id: string, knowledgeBaseId?: string, withContent = true) =>
  request.get(`/ai/rag/knowledge/documents/${encodeURIComponent(id)}`, {
    params: {
      ...(knowledgeBaseId ? { knowledgeBaseId } : {}),
      ...(withContent ? {} : { content: false })
    }
  })
/** 按字符偏移分页读取文档原文（服务端切片，页尾对齐换行） */
export const getKnowledgeBaseDocumentContent = (
  id: string,
  offset: number,
  limit = 50000,
  knowledgeBaseId?: string
) =>
  request.get(`/ai/rag/knowledge/documents/${encodeURIComponent(id)}/content`, {
    params: {
      offset,
      limit,
      ...(knowledgeBaseId ? { knowledgeBaseId } : {})
    }
  })
export const getKnowledgeBaseDocumentChunks = (id: string, knowledgeBaseId?: string) =>
  request.get(`/ai/rag/knowledge/documents/${encodeURIComponent(id)}/chunks`, {
    params: knowledgeBaseId ? { knowledgeBaseId } : undefined
  })
export const getKnowledgeBaseDocumentChunk = (
  id: string,
  chunkId: string,
  knowledgeBaseId?: string
) =>
  request.get(
    `/ai/rag/knowledge/documents/${encodeURIComponent(id)}/chunks/${encodeURIComponent(chunkId)}`,
    { params: knowledgeBaseId ? { knowledgeBaseId } : undefined }
  )
export const vectorizeKnowledgeBaseDocument = (
  id: string,
  knowledgeBaseId?: string,
  strategyId?: string
) =>
  request.post(`/ai/rag/knowledge/documents/${encodeURIComponent(id)}/vectorize`, undefined, {
    ...{ timeout: 0 },
    params: {
      ...(knowledgeBaseId ? { knowledgeBaseId } : {}),
      ...(strategyId ? { strategyId } : {})
    }
  })
export const excludeKnowledgeBaseDocument = (id: string, knowledgeBaseId?: string) =>
  request.delete(`/ai/rag/knowledge/documents/${encodeURIComponent(id)}`, {
    params: knowledgeBaseId ? { knowledgeBaseId } : undefined
  })
export const queryRag = (data: { question: string; topK: number }) => request.post('/ai/rag/query', data)
const chatRequestConfig = { timeout: 0 }
export const chatConversationList = (assistantId?: string | number) =>
  request.get('/ai/chat/conversations', {
    ...chatRequestConfig,
    params: assistantId ? { assistantId } : undefined
  })
export const chatContextWindow = () => request.get('/ai/chat/conversations/context-window', chatRequestConfig)
export const generateChatSuggestions = (data: {
  assistantId?: string | number
  chatModelId?: string | number
}) => request.post('/ai/chat/conversations/suggestions', data, chatRequestConfig)
export const chatConversationCreate = (assistantId?: string | number) =>
  request.post('/ai/chat/conversations', undefined, {
    ...chatRequestConfig,
    params: assistantId ? { assistantId } : undefined
  })
export const chatConversationRename = (id: number, title: string) =>
  request.put(`/ai/chat/conversations/${id}`, { title }, chatRequestConfig)
export const chatConversationDelete = (id: number) =>
  request.delete(`/ai/chat/conversations/${id}`, chatRequestConfig)
export const chatMessages = (id: number) =>
  request.get(`/ai/chat/conversations/${id}/messages`, chatRequestConfig)
export const getChatSourceDocument = (
  conversationId: number,
  documentId: string,
  knowledgeBaseId?: string,
  withContent = true
) => request.get(`/ai/chat/conversations/${conversationId}/source`, {
  ...chatRequestConfig,
  params: {
    documentId,
    ...(knowledgeBaseId ? { knowledgeBaseId } : {}),
    ...(withContent ? {} : { content: false })
  }
})
/** 按字符偏移分页读取聊天来源文档原文（与文档详情 /content 接口一致：服务端切片，页尾对齐换行） */
export const getChatSourceDocumentContent = (
  conversationId: number,
  documentId: string,
  offset: number,
  limit = 50000,
  knowledgeBaseId?: string
) => request.get(`/ai/chat/conversations/${conversationId}/source/content`, {
  ...chatRequestConfig,
  params: {
    documentId,
    offset,
    limit,
    ...(knowledgeBaseId ? { knowledgeBaseId } : {})
  }
})
export const getChatSourceDocumentChunks = (
  conversationId: number,
  documentId: string,
  knowledgeBaseId?: string,
  chunkId?: string
) => request.get(`/ai/chat/conversations/${conversationId}/source/chunks`, {
  ...chatRequestConfig,
  params: {
    documentId,
    ...(knowledgeBaseId ? { knowledgeBaseId } : {}),
    ...(chunkId ? { chunkId } : {})
  }
})
export const getChatSourceDocumentChunkCount = (
  conversationId: number,
  documentId: string,
  knowledgeBaseId?: string
) => request.get(`/ai/chat/conversations/${conversationId}/source/chunks/count`, {
  ...chatRequestConfig,
  params: { documentId, ...(knowledgeBaseId ? { knowledgeBaseId } : {}) }
})
export const clearChatMessages = (id: number) =>
  request.delete(`/ai/chat/conversations/${id}/messages`, chatRequestConfig)
export const sendChatMessage = (id: number, data: {
  question: string
  topK: number
  recallTopK: number
  maxChunksPerDocument: number
  /** 检索决策层：省略=跟随服务端；true=按问题意图选路与动态 TopK；false=固定混合召回 */
  strategyAuto?: boolean
  /** 召回意图覆盖：省略=自动识别；chitchat / exact_lookup / aggregate / concept / general */
  retrievalIntent?: string
  /** 召回通道覆盖：省略=由决策层选择；取值 vector / semantic / keyword / structured */
  recallRoutes?: string[]
  /** 相关性阈值：省略=跟随服务端；0=不过滤；0.05~0.30=按该阈值过滤低相关资料 */
  relevanceThreshold?: number
  chatModelId?: string | number
}) =>
  request.post(`/ai/chat/conversations/${id}/messages`, data, chatRequestConfig)
/** SSE 使用原生 fetch，不经过 axios 拦截器，需自行读取响应头中的新 token（后端滑动过期换发） */
const syncStreamToken = (response: Response) => {
  const newToken = response.headers.get('new-access-token')
  if (newToken) useUserStore().updateToken(newToken)
  return response
}

export const streamChatMessage = (id: number, data: {
  question: string
  topK: number
  recallTopK: number
  maxChunksPerDocument: number
  strategyAuto?: boolean
  retrievalIntent?: string
  recallRoutes?: string[]
  relevanceThreshold?: number
  chatModelId?: string | number
}) => {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', Accept: 'text/event-stream' }
  const token = useUserStore().token
  if (token) headers.Authorization = `Bearer ${token}`
  return fetch(`/api/ai/chat/conversations/${id}/messages/stream`, {
    method: 'POST',
    headers,
    body: JSON.stringify(data)
  }).then(syncStreamToken)
}
export const cancelChatMessage = (conversationId: number, messageId: number) =>
  request.post(`/ai/chat/conversations/${conversationId}/messages/${messageId}/cancel`, undefined, chatRequestConfig)
export const resumeChatMessageStream = (
  conversationId: number,
  messageId: number,
  offset: number,
  reasoningOffset: number
) => {
  const headers: Record<string, string> = { Accept: 'text/event-stream' }
  const token = useUserStore().token
  if (token) headers.Authorization = `Bearer ${token}`
  const params = new URLSearchParams({
    offset: String(offset),
    reasoningOffset: String(reasoningOffset)
  })
  return fetch(
    `/api/ai/chat/conversations/${conversationId}/messages/${messageId}/stream?${params}`,
    { headers }
  ).then(syncStreamToken)
}
export const roles = () => request.get('/user/roles')
export const assignRole = (data: any) => request.put('/user/assign-role', data)

export const spiderPage = (params: any) => request.get('/spider/page', { params })
export const spiderDetail = (id: number) => request.get(`/spider/${id}`)
export const spiderCreate = (data: any) => request.post('/spider', data)
export const spiderUpdate = (id: number, data: any) => request.put(`/spider/${id}`, data)
export const spiderDelete = (id: number) => request.delete(`/spider/${id}`)
export const spiderClearContent = (id: number) => request.delete(`/search/spiders/${id}/content`)
export const spiderClearContentBatch = (spiderIds: number[]) => request.post('/search/spiders/clear-content/batch', spiderIds)
export const spiderClearEs = (id: number) => request.delete(`/search/spiders/${id}/es`)
export const spiderStart = (id: number) => request.put(`/spider/${id}/start`)
export const spiderStop = (id: number) => request.put(`/spider/${id}/stop`)
export const spiderRun = (id: number) => request.post(`/spider/${id}/run`)
export const spiderRerun = (id: number, url: string) => request.post(`/spider/${id}/rerun`, { url })
export const spiderRunAllScheduled = () => request.post('/spider/run-scheduled-all')
export const spiderScheduledCount = () => request.get('/spider/scheduled-count')
export const spiderExport = () => request.get('/spider/export', { responseType: 'blob' })
export const spiderImport = (file: File) => {
  const data = new FormData()
  data.append('file', file)
  return request.post('/spider/import', data)
}

export const taskPage = (params: any) => request.get('/spider/task/page', { params })
export const taskConcurrency = () => request.get('/spider/task/concurrency')
export const updateTaskConcurrency = (maxConcurrency: number, urlConcurrency: number, retentionDays: number, cleanupTime: string) =>
  request.put('/spider/task/concurrency', null, { params: { maxConcurrency, urlConcurrency, retentionDays, cleanupTime } })
export const cleanupExpiredTasksNow = () => request.post('/spider/task/cleanup')
export const taskStats = () => request.get('/spider/task/stats')
export const taskActiveCount = () => request.get('/spider/task/active-count')
export const taskDetail = (id: number) => request.get(`/spider/task/${id}`)
export const taskLogs = (id: number, params: any) => request.get(`/spider/task/${id}/logs`, { params })
export const taskCancel = (id: number) => request.put(`/spider/task/${id}/cancel`)
export const taskForceCancel = (id: number) => request.put(`/spider/task/${id}/force-cancel`)
export const taskPause = (id: number) => request.put(`/spider/task/${id}/pause`)
export const taskResume = (id: number) => request.put(`/spider/task/${id}/resume`)
export const taskDelete = (id: number) => request.delete(`/spider/task/${id}`)

export const searchContent = (params: any) => request.get('/search', { params })
export const searchHistory = () => request.get('/search/history')
export const recordImagePreview = (data: any) => request.post('/search/image-history', data)
export const imagePreviewHistoryPage = (params: any) => request.get('/search/image-history', { params })
export const deleteImagePreviewHistory = (id: number) => request.delete(`/search/image-history/${id}`)
export const clearImagePreviewHistory = () => request.delete('/search/image-history')
export const investmentAccount = () => request.get('/investment/account')
export const investmentQuote = (code: string) => request.get('/investment/quote', { params: { code } })
export const investmentTrade = (data: { code: string; side: 'BUY' | 'SELL'; quantity: number }) =>
  request.post('/investment/trade', data)
export const investmentTrades = (code?: string) => request.get('/investment/trades', { params: code ? { code } : undefined })
export const fundHistory = (params: {
  code: string
  startDate?: string
  endDate?: string
  queryAll?: boolean
  frequency: string
  source: 'api' | 'database'
  provider?: string
}) =>
  request.get('/investment/fund/history', { params })
export const simulateFundDca = (data: {
  code: string
  startDate: string
  endDate: string
  amount: number
  weekday: number
}) => request.post('/investment/fund/dca', data)
export const stockHistory = (params: {
  code: string
  startDate?: string
  endDate?: string
  queryAll?: boolean
  source: 'api' | 'database'
  provider?: string
}) => request.get('/investment/stock/history', { params })
export const simulateStockBacktest = (data: {
  code: string
  startDate: string
  endDate: string
  amount: number
  weekday: number
}) => request.post('/investment/stock/backtest', data)
export const offExchangeFundHistory = (params: {
  code: string
  startDate?: string
  endDate?: string
  queryAll?: boolean
  source: 'api' | 'database'
}) =>
  request.get('/investment/off-exchange-fund/history', { params })
export const simulateOffExchangeFundDca = (data: {
  code: string
  startDate: string
  endDate: string
  amount: number
  weekday: number
  subscriptionFeeRate: number
  redemptionFeeRate: number
}) => request.post('/investment/off-exchange-fund/dca', data)
export const fundManagementList = () => request.get('/investment/fund-management')
export const fundRefreshScheduleGet = () => request.get('/investment/fund-management/refresh-schedule')
export const fundRefreshScheduleUpdate = (frequency: 'HOURLY' | 'DAILY' | 'WEEKLY', triggerTime: string) =>
  request.put('/investment/fund-management/refresh-schedule', { frequency, triggerTime })
export const fundCatalogPage = (params: {
  keyword?: string
  fundType?: 'ONSHORE' | 'OFFSHORE'
  watched?: boolean
  page: number
  pageSize: number
}) => request.get('/investment/fund-management/catalog', { params })
export const fundCatalogDetail = (params: { fundType: 'ONSHORE' | 'OFFSHORE'; code: string }) =>
  request.get('/investment/fund-management/catalog/detail', { params })
export const fundCatalogProfileRefresh = (params: { fundType: 'ONSHORE' | 'OFFSHORE'; code: string }) =>
  request.post('/investment/fund-management/catalog/profile/refresh', null, { params })
export const fundCatalogSync = () => request.post('/investment/fund-management/catalog/sync')
export const fundHistorySyncSingle = (params: { fundType: 'ONSHORE' | 'OFFSHORE'; code: string }) =>
  request.post('/investment/fund-management/history-sync', null, { params })
export const stockCatalogPage = (params: {
  keyword?: string
  market?: '上海' | '深圳' | '北京'
  watched?: boolean
  page: number
  pageSize: number
}) => request.get('/investment/stock-management/catalog', { params })
export const stockCatalogDetail = (code: string) =>
  request.get('/investment/stock-management/catalog/detail', { params: { code } })
export const stockCatalogProfileRefresh = (code: string) =>
  request.post('/investment/stock-management/catalog/profile/refresh', null, { params: { code } })
export const stockCatalogSync = () => request.post('/investment/stock-management/catalog/sync')
export const stockWatchlistList = () => request.get('/investment/stock-management/watchlist')
export const stockWatchlistAdd = (code: string) =>
  request.post('/investment/stock-management/watchlist', null, { params: { code } })
export const stockWatchlistRemove = (code: string) =>
  request.delete('/investment/stock-management/watchlist', { params: { code } })
export const stockWatchlistRefresh = (code: string) =>
  request.post('/investment/stock-management/watchlist/refresh', null, { params: { code } })
export const stockRefreshScheduleGet = () => request.get('/investment/stock-management/refresh-schedule')
export const stockRefreshScheduleUpdate = (frequency: 'HOURLY' | 'DAILY' | 'WEEKLY', triggerTime: string) =>
  request.put('/investment/stock-management/refresh-schedule', { frequency, triggerTime })
export const historySyncTaskStart = (instrumentType: 'FUND' | 'STOCK') =>
  request.post('/investment/history-sync', null, { params: { instrumentType } })
export const historySyncTaskStartBatch = (data: {
  instrumentType: 'FUND' | 'STOCK'
  items: Array<{ fundType?: 'ONSHORE' | 'OFFSHORE'; code: string }>
}) => request.post('/investment/history-sync/batch', data)
export const historySyncTaskLatest = (instrumentType: 'FUND' | 'STOCK', page = 1, pageSize = 10, status = '', keyword = '') =>
  request.get('/investment/history-sync/latest', { params: { instrumentType, status, keyword, page, pageSize } })
export const historySyncTaskGet = (id: number, page = 1, pageSize = 10, status = '', keyword = '') =>
  request.get(`/investment/history-sync/${id}`, { params: { page, pageSize, status, keyword } })
export const historySyncTaskCancel = (id: number, page = 1, pageSize = 10, status = '', keyword = '') =>
  request.put(`/investment/history-sync/${id}/cancel`, null, { params: { page, pageSize, status, keyword } })
export const historySyncTaskResume = (id: number, page = 1, pageSize = 10, status = '', keyword = '') =>
  request.put(`/investment/history-sync/${id}/resume`, null, { params: { page, pageSize, status, keyword } })
export const historySyncTaskRetry = (id: number, page = 1, pageSize = 10, status = '', keyword = '') =>
  request.put(`/investment/history-sync/${id}/retry`, null, { params: { page, pageSize, status, keyword } })
export const historySyncTaskForceResume = (id: number, page = 1, pageSize = 10, status = '', keyword = '') =>
  request.put(`/investment/history-sync/${id}/force-resume`, null, { params: { page, pageSize, status, keyword } })
export const historySyncConcurrencyGet = () => request.get('/investment/history-sync/concurrency')
export const historySyncConcurrencyUpdate = (
  concurrency: number,
  providers: string[],
  requestIntervalMillis: number,
  chunkDays: number
) => request.put('/investment/history-sync/concurrency', null, {
  params: { concurrency, providers: providers.join(','), requestIntervalMillis, chunkDays }
})
export const fundWatchlistAdd = (data: { fundType: 'ONSHORE' | 'OFFSHORE'; code: string; frequency: string }) =>
  request.post('/investment/fund-management/watchlist', data)
export const fundWatchlistRemove = (params: { fundType: string; code: string; frequency?: string }) =>
  request.delete('/investment/fund-management/watchlist', { params })
export const fundHistoryRefresh = (params: { fundType: string; code: string; frequency: string }) =>
  request.post('/investment/fund-management/refresh', null, { params })
export const fundHistoryCacheClear = (params: { fundType: string; code: string; frequency: string }) =>
  request.delete('/investment/fund-management/cache', { params })
export const syncSearchHistory = (keywords: string[]) => request.post('/search/history/sync', keywords)
export const clearSearchHistory = () => request.delete('/search/history')
export const deleteSearchHistory = (keyword: string) => request.delete('/search/history/item', { params: { keyword } })
export const searchDetail = (id: string) => request.get(`/search/${id}`)
export const searchDeleteImage = (id: string, objectName: string) =>
  request.delete(`/search/${id}/images`, { params: { objectName } })
export const searchDelete = (id: string) => request.delete(`/search/${id}`)
export const searchUpdateTags = (id: string, tags: string[]) => request.put(`/search/${id}/tags`, tags)
export const favoritePage = (params: any) => request.get('/search/favorites', { params })
export const favoriteDelete = (contentId: string) => request.delete(`/search/favorites/${contentId}`)
export const favoriteAdd = (contentId: string) => request.post(`/search/favorites/${contentId}`)

export const dictTree = (params?: { includeDisabled?: boolean }) => request.get('/dict', { params })
export const dictChildren = (parentValue: string) => request.get(`/dict/children/${parentValue}`)
export const dictCreate = (data: any) => request.post('/dict', data)
export const dictUpdate = (id: number, data: any) => request.put(`/dict/${id}`, data)
export const dictDelete = (id: number) => request.delete(`/dict/${id}`)

export const filePage = (params: any) => request.get('/file/page', { params })

export const fileUpload = (
  file: File,
  params: { category?: string; spiderId?: number | null }
) => {
  const data = new FormData()
  data.append('file', file)
  if (params.category) data.append('category', params.category)
  if (params.spiderId != null) data.append('spiderId', String(params.spiderId))
  return request.post('/file/upload', data, {
    headers: { 'Content-Type': 'multipart/form-data' },
    // 大文件上传耗时较长，放宽默认 15s 超时
    timeout: 300_000
  })
}

export const cfIpList = () => request.get('/cf-ip/')
export const cfIpPage = (params: any) => request.get('/cf-ip/page', { params })
export const cfIpSummary = () => request.get('/cf-ip/summary')
export const cfIpFilters = () => request.get('/cf-ip/filters')
export const cfIpCandidateIds = (status?: string) => request.get('/cf-ip/ids', { params: { status } })
export const cfIpAvailableAddresses = () => request.get('/cf-ip/available/ips')
export const cfIpAdd = (ips: string) => request.post('/cf-ip/', { ips })
export const cfIpProbe = (ids: number[], tlsServerName: string) =>
  request.post('/cf-ip/probe', { ids, tlsServerName }, { timeout: 180_000 })
export const cfIpDelete = (id: number) => request.delete(`/cf-ip/${id}`)
export const cfIpDeleteBatch = (ids: number[]) => request.delete('/cf-ip/batch', { data: { ids } })
export const cfIpRanges = () => request.get('/cf-ip/ranges')
export const cfIpRangePage = (params: any) => request.get('/cf-ip/ranges/page', { params })
export const cfIpInitializeRanges = () => request.post('/cf-ip/ranges/initialize')
export const cfIpUpdateRangeRegion = (id: number, region: string) =>
  request.put(`/cf-ip/ranges/${id}/region`, { region })
export const cfIpUpdateRangeEnabled = (id: number, enabled: boolean) =>
  request.put(`/cf-ip/ranges/${id}/enabled`, { enabled })
export const cfIpImportEnabledIpv4 = () =>
  request.post('/cf-ip/ranges/import-enabled-ipv4', {}, { timeout: 600_000 })
export const cfIpProbeRanges = (samplesPerRange: number, tlsServerName: string) =>
  request.post('/cf-ip/ranges/probe', { samplesPerRange, tlsServerName }, { timeout: 180_000 })
export const cfIpRangeProbeSchedule = () => request.get('/cf-ip/ranges/probe-schedule')
export const cfIpUpdateRangeProbeSchedule = (data: {
  enabled: boolean
  frequency: 'EVERY_5_MINUTES' | 'EVERY_15_MINUTES' | 'EVERY_30_MINUTES' | 'HOURLY' | 'DAILY' | 'WEEKLY'
  samplesPerRange: number
  tlsServerName: string
}) => request.put('/cf-ip/ranges/probe-schedule', data)
