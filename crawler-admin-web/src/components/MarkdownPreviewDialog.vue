<template>
  <el-dialog
    :model-value="visible"
    width="80%"
    top="5vh"
    class="markdown-preview-dialog"
    destroy-on-close
    @update:model-value="(v: boolean) => $emit('update:visible', v)"
    @closed="() => $emit('closed')"
  >
    <template #header>
      <div class="preview-content-header">
        <div class="preview-title-wrap">
          <span class="preview-title-text">{{ title }}</span>
        </div>
        <div class="preview-content-controls">
          <el-switch
            v-model="showSource"
            active-text="源码"
            inactive-text="预览"
          />
        </div>
      </div>
    </template>
    <div v-loading="loading" class="preview-content-body">
      <pre v-if="showSource" class="preview-container detail-text code-text">{{ source || '无内容' }}</pre>
      <!-- eslint-disable-next-line vue/no-v-html -- 渲染结果已经过 DOMPurify 消毒 -->
      <div v-else class="preview-container document-markdown" v-html="renderedHtml"></div>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'

const props = withDefaults(defineProps<{
  visible: boolean
  title: string
  source: string
  loading?: boolean
}>(), {
  loading: false,
})

defineEmits<{
  (e: 'update:visible', v: boolean): void
  (e: 'closed'): void
}>()

const showSource = ref(false)

const markdown = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true,
})

// 关闭 html 开关后仍消毒一次，兜底恶意内容（与知识库文档渲染同一口径）
const renderedHtml = computed(() => DOMPurify.sanitize(markdown.render(props.source || '')))

// 关闭后重置为“预览”模式，下次打开不残留上次的源码视图
watch(() => props.visible, (v) => {
  if (!v) showSource.value = false
})
</script>

<style scoped>
:global(.markdown-preview-dialog .el-dialog__header) {
  padding-bottom: 8px;
}
:global(.markdown-preview-dialog .el-dialog__body) {
  padding-top: 8px;
}
.preview-content-header {
  display: flex;
  flex-direction: column;
  gap: 8px;
  color: var(--ink-950);
  font-size: 20px;
  font-weight: 600;
}
.preview-title-wrap {
  min-width: 0;
  width: 100%;
  text-align: center;
}
/* 标题可换行，不省略 */
.preview-title-wrap .preview-title-text {
  word-break: break-all;
  overflow-wrap: anywhere;
}
/* 宽屏：开关竖排右对齐，与 HTML 预览弹窗一致 */
.preview-content-controls {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
  margin-right: 28px;
}
.preview-content-controls :deep(.el-switch) {
  --el-switch-on-color: var(--teal);
  --el-switch-off-color: #c0c4cc;
  height: 20px;
  font-size: 11px;
}
.preview-content-controls :deep(.el-switch__label) {
  font-size: 10px;
  padding: 0 2px;
  line-height: 20px;
}
.preview-content-controls :deep(.el-switch__core) {
  height: 16px;
  width: 30px;
}
.preview-content-controls :deep(.el-switch__core::after) {
  width: 12px;
  height: 12px;
}
.preview-container {
  max-height: 70vh;
  overflow-x: auto;
  overflow-y: auto;
  border: 1px solid var(--preview-line);
  border-radius: 4px;
  padding: 16px;
  background: var(--preview-bg);
}
.document-markdown { white-space: normal; line-height: 1.8; color: var(--preview-ink); }
.document-markdown :deep(:first-child) { margin-top: 0; }
.document-markdown :deep(:last-child) { margin-bottom: 0; }
.document-markdown :deep(p) { margin: 8px 0 12px; }
.document-markdown :deep(h1), .document-markdown :deep(h2), .document-markdown :deep(h3),
.document-markdown :deep(h4), .document-markdown :deep(h5), .document-markdown :deep(h6) {
  margin: 18px 0 8px;
  color: var(--el-text-color-primary);
  line-height: 1.45;
  font-weight: 700;
}
.document-markdown :deep(h1) { font-size: 1.75em; }
.document-markdown :deep(h2) { font-size: 1.45em; }
.document-markdown :deep(h3) { font-size: 1.25em; }
.document-markdown :deep(h4), .document-markdown :deep(h5), .document-markdown :deep(h6) { font-size: 1.1em; }
.document-markdown :deep(ul), .document-markdown :deep(ol) { margin: 8px 0 12px; padding-left: 24px; }
.document-markdown :deep(li) { margin: 3px 0; }
.document-markdown :deep(li > p) { margin: 4px 0; }
.document-markdown :deep(blockquote) {
  margin: 10px 0;
  padding: 4px 12px;
  border-left: 3px solid var(--el-color-primary);
  color: var(--el-text-color-secondary);
}
.document-markdown :deep(hr) { margin: 16px 0; border: 0; border-top: 1px solid var(--el-border-color); }
.document-markdown :deep(pre) {
  overflow-x: auto;
  margin: 10px 0;
  padding: 12px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  line-height: 1.6;
}
.document-markdown :deep(pre code) { padding: 0; background: transparent; }
.document-markdown :deep(code) {
  padding: 2px 5px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: .92em;
}
.document-markdown :deep(a) { color: var(--el-color-primary); text-decoration: underline; }
.document-markdown :deep(table) { display: block; max-width: 100%; overflow-x: auto; border-collapse: collapse; margin: 10px 0; }
.document-markdown :deep(th), .document-markdown :deep(td) {
  min-width: 100px;
  padding: 6px 10px;
  border: 1px solid var(--el-border-color);
  text-align: left;
}
.document-markdown :deep(th) { background: var(--el-fill-color-light); }
.document-markdown :deep(img) { max-width: 100%; height: auto; }
.code-text {
  white-space: pre-wrap;
  word-break: break-word;
  font-family: "SFMono-Regular", Consolas, "Liberation Mono", Menlo, monospace;
  font-size: 13px;
}
.detail-text {
  line-height: 1.8;
  color: var(--preview-ink);
}

/* 720 断点：开关平铺右对齐，关闭 × 留右上角 */
@media (max-width: 720px) {
  .preview-content-header {
    padding-right: 46px;
  }
  .preview-content-controls {
    width: 100%;
    justify-content: flex-end;
    margin-right: 0;
  }
}
</style>