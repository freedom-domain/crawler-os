package com.collect.ai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.collect.ai.entity.AiRagExcludedDocument;
import com.collect.ai.entity.AiRagChunkStrategy;
import com.collect.ai.entity.AiKnowledgeBase;
import com.collect.ai.entity.AiRagChatModel;
import com.collect.ai.entity.AiRagVectorModel;
import com.collect.ai.entity.AiRagRerankModel;
import com.collect.ai.entity.Spider;
import com.collect.ai.mapper.AiRagExcludedDocumentMapper;
import com.collect.ai.mapper.AiKnowledgeBaseMapper;
import com.collect.ai.mapper.AiRagChatModelMapper;
import com.collect.ai.mapper.AiRagVectorModelMapper;
import com.collect.ai.mapper.AiRagRerankModelMapper;
import com.collect.ai.entity.AiKnowledgeDocument;
import com.collect.ai.mapper.AiKnowledgeDocumentMapper;
import com.collect.ai.mapper.SpiderMapper;
import com.collect.ai.rag.chunk.AstChunker;
import com.collect.ai.rag.chunk.IntelligentChunker;
import com.collect.ai.rag.chunk.SemanticChunker;
import com.collect.ai.rag.config.RagProperties;
import com.collect.ai.rag.config.MusicProperties;
import com.collect.ai.rag.config.RetrievalStrategyProperties;
import com.collect.ai.rag.retrieval.QueryIntent;
import com.collect.ai.rag.retrieval.QueryPlanner;
import com.collect.ai.rag.retrieval.RecallRoute;
import com.collect.ai.rag.retrieval.RetrievalPlan;
import com.collect.ai.rag.dto.AiAssistantDtos;
import com.collect.ai.rag.dto.KnowledgeBaseDtos;
import com.collect.ai.rag.dto.RagDtos;
import com.collect.ai.rag.dto.AiKnowledgeDocumentDtos;
import com.collect.ai.rag.dto.MusicAssistAllResponse;
import com.collect.common.exception.BizException;
import com.collect.common.security.LoginUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.xml.sax.helpers.DefaultHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.function.BooleanSupplier;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private static final int EMBEDDING_BATCH_SIZE = 16;
    /** 删除向量分块时 doc_id terms 查询单批文档数：超过 index.max_terms_count（默认 65536）ES 直接报 400 */
    private static final int VECTOR_DELETE_BATCH_SIZE = 1000;
    private static final HttpClient EMBEDDING_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final HttpClient ELASTICSEARCH_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final String NO_RETRIEVED_RECORDS_ANSWER =
            "当前知识库中没有检索到相关记录，请调整问题或先添加相关知识库文档。";

    /** 重排最大候选数：按 RRF 顺序取前 N 条送重排，避免 payload 过大拖慢重排 */
    private static final int RERANK_MAX_CANDIDATES = 50;
    /** 送重排的单条文档最大字符数（标题 + 摘要开头），完整父块仅在最终上下文组装时使用 */
    private static final int RERANK_DOC_MAX_CHARS = 500;
    /** 语义召回改写调用超时：改写是增强项，超时应快速退化为无改写召回 */
    private static final Duration REWRITE_TIMEOUT = Duration.ofSeconds(10);
    /** 改写上下文单条历史消息最大字符数，防止长回答撑大上下文或超出模型 num_ctx */
    private static final int REWRITE_HISTORY_MSG_MAX_CHARS = 500;

    /** auto 模式确认索引不支持 knn 后的回退窗口：期内该索引直接走 script_score，到期后重试 knn */
    private static final long KNN_FALLBACK_RETRY_MILLIS = 5 * 60 * 1000L;
    /** 确认不支持 knn 的向量索引：key=索引/向量字段，value=可重试 knn 的时间戳 */
    private final Map<String, Long> knnUnsupportedUntil = new ConcurrentHashMap<>();

    private record StreamingChatResult(
            String answer, long waitDurationMs, Long thinkingDurationMs, long generationDurationMs) {
    }

    private record KnowledgeVectorChunk(
            String documentId, int chunkIndex, String title, String heading, String content,
            String parentText, Long strategyId, String strategyName, String contentHash) {
    }

    /** 父块（small-to-big）最大长度：检索命中子块后，用父块给 LLM 提供更完整上下文 */
    private static final int PARENT_CHUNK_MAX_LENGTH = 4000;

    /** INTELLIGENT 策略：每批送模型的段落正文最大字符数（不含编号标记与提示词） */
    private static final int LLM_CHUNK_BATCH_MAX_CHARS = 6000;
    /** INTELLIGENT 策略：带入下一批作为“上文回顾”的上一批末尾段数，保持跨批主题连续 */
    private static final int LLM_CHUNK_CONTEXT_SEGMENTS = 2;
    /** INTELLIGENT 策略：上文回顾的单段最大字符数 */
    private static final int LLM_CHUNK_CONTEXT_PREVIEW_CHARS = 200;
    /** INTELLIGENT 策略：单次边界判定超时，失败退化不阻断向量化任务 */
    private static final Duration LLM_CHUNK_TIMEOUT = Duration.ofSeconds(60);

    private record ChunkingResult(List<String> chunks, AiRagChunkStrategy strategy,
                                  List<String> headings, List<String> parentTexts) {
    }

    /** 按 Markdown 标题层级切出的文本段，heading 为标题路径（如 "一级 / 二级"） */
    private record HeadingSection(String heading, String text) {
    }

    private static final Pattern MARKDOWN_HEADING_PATTERN =
            Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*\\s*$");

    private final RagProperties properties;
    private final MusicProperties musicProperties;
    private final ObjectMapper objectMapper;
    private final SpiderMapper spiderMapper;
    private final AiRagExcludedDocumentMapper excludedDocumentMapper;
    private final ChunkStrategyService chunkStrategyService;
    private final AiKnowledgeBaseMapper knowledgeBaseMapper;
    private final AiRagVectorModelMapper vectorModelMapper;
    private final AiRagRerankModelMapper rerankModelMapper;
    private final AiRagChatModelMapper chatModelMapper;
    private final RerankService rerankService;
    private final AiKnowledgeDocumentMapper knowledgeDocumentMapper;
    private final MinioClient minioClient;
    /** 检索决策层参数（app.ai.retrieval.*） */
    private final RetrievalStrategyProperties retrievalStrategy;

    @Value("${spring.elasticsearch.uris:http://127.0.0.1:9200}")
    private String elasticsearchUris;

    @Value("${spring.elasticsearch.username:}")
    private String elasticsearchUsername;

    @Value("${spring.elasticsearch.password:}")
    private String elasticsearchPassword;
    @Value("${minio.bucket:crawler-knowledge}")
    private String uploadBucket;

    /** 向量索引重建被取消时抛出（协作式取消） */
    public static class SyncCancelledException extends RuntimeException {
        public SyncCancelledException() {
            super("向量索引重建已取消");
        }
    }

    public RagDtos.SyncResult syncContentIndex(Long knowledgeBaseId) {
        return syncContentIndex(knowledgeBaseId, () -> false);
    }

    /**
     * 按知识库重建向量索引。
     * cancelChecker 在分块循环的检查点（每个文档、每批 embedding）被调用，
     * 返回 true 时抛出 SyncCancelledException 中断重建。
     */
    public RagDtos.SyncResult syncContentIndex(Long knowledgeBaseId, BooleanSupplier cancelChecker) {
        if (knowledgeBaseId == null) return syncContentIndex();
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        List<AiRagChunkStrategy> chunkStrategies = chunkStrategyService.all();
        String vectorIndex = resolveKnowledgeVectorIndex(model);
        boolean uploadKnowledgeBase = "UPLOAD".equalsIgnoreCase(base.getSourceType());
        Long ownerKnowledgeBaseId = uploadKnowledgeBase ? base.getId() : null;
        // 批量重建只操作当前知识库的文档：UPLOAD 类型仅取本知识库上传的文档；
        // ES_INDEX 类型排除已归属其他知识库的上传文档（带 knowledgeBaseId 标记），
        // 并只取知识库选定爬虫的文档（未选定时收录全部爬虫）。
        List<JsonNode> documents = fetchContentDocuments(properties.resolveSourceIndex(),
                ownerKnowledgeBaseId, !uploadKnowledgeBase, true,
                uploadKnowledgeBase ? null : base.getSpiderIds());
        ensureKnowledgeVectorIndex(base, model);
        deleteKnowledgeVectors(vectorIndex, base.getId());
        long chunks = indexKnowledgeBaseDocuments(base, model, documents,
                chunkStrategies, cancelChecker);
        refreshIndex(vectorIndex);
        RagDtos.SyncResult result = new RagDtos.SyncResult();
        result.setSourceDocuments(documents.size());
        result.setChunks(chunks);
        result.setVectorDocuments(chunks);
        return result;
    }

    /**
     * 增量向量化：内容索引（爬虫写入的 ES 源索引）中，
     * ① 尚未写入该知识库向量索引的新文档；
     * ② 已向量化但源内容发生变更（爬虫重新抓取覆盖内容，内容哈希不一致）的文档；
     * 两类文档分块、生成 embedding 并写入知识库向量索引（变更文档先清除旧分块），
     * 内容未变化的文档不重复处理，源索引中被删除文档的旧向量不清理（由全量重建负责）。
     */
    public RagDtos.SyncResult syncNewContentDocuments(Long knowledgeBaseId, BooleanSupplier cancelChecker) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        return syncNewContentDocuments(base, cancelChecker);
    }

    public RagDtos.SyncResult syncNewContentDocuments(AiKnowledgeBase base, BooleanSupplier cancelChecker) {
        if (base == null) throw new BizException("知识库不存在");
        if ("UPLOAD".equalsIgnoreCase(base.getSourceType())) {
            throw new BizException("上传知识库不支持增量同步，请使用批量重建");
        }
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        List<AiRagChunkStrategy> chunkStrategies = chunkStrategyService.all();
        String sourceIndex = properties.resolveSourceIndex();
        String vectorIndex = resolveKnowledgeVectorIndex(model);
        ensureKnowledgeVectorIndex(base, model);
        Set<String> vectorized = findAllVectorizedDocumentIds(base);
        // 与全量重建相同的过滤：排除已排除文档 + 已归属其他知识库的上传文档 + 仅取选定爬虫
        List<String> scopedDocumentIds = fetchContentDocuments(sourceIndex, null, true, false,
                        base.getSpiderIds()).stream()
                .map(document -> document.path("_id").asText())
                .filter(id -> !id.isBlank())
                .toList();
        // ① 新文档：尚无向量分块
        List<String> newDocumentIds = scopedDocumentIds.stream()
                .filter(id -> !vectorized.contains(id))
                .toList();
        // ② 变更文档：已有向量，但爬虫重新抓取后源内容哈希与分块上存的不一致
        List<String> updatedDocumentIds = findUpdatedDocumentIds(sourceIndex, vectorIndex,
                base, vectorized, scopedDocumentIds);
        RagDtos.SyncResult result = new RagDtos.SyncResult();
        if (newDocumentIds.isEmpty() && updatedDocumentIds.isEmpty()) {
            return result;
        }
        // 变更文档的旧分块先删除，避免内容变短后残留过期分块
        deleteKnowledgeDocumentVectors(vectorIndex, base.getId(), updatedDocumentIds);
        List<String> documentIds = new ArrayList<>(newDocumentIds.size() + updatedDocumentIds.size());
        documentIds.addAll(newDocumentIds);
        documentIds.addAll(updatedDocumentIds);
        List<JsonNode> documents = fetchSourceDocumentsByIds(sourceIndex, documentIds);
        long chunks = indexKnowledgeBaseDocuments(base, model, documents,
                chunkStrategies, cancelChecker);
        refreshIndex(vectorIndex);
        result.setSourceDocuments(documents.size());
        result.setUpdatedDocuments(updatedDocumentIds.size());
        result.setChunks(chunks);
        result.setVectorDocuments(chunks);
        return result;
    }

    /**
     * 在“已向量化且仍在当前来源范围内”的文档中，比对源文档内容哈希与分块上存储的哈希，
     * 返回内容已变更的文档 ID 列表。分块上无存储哈希（历史数据）的文档视为变更，
     * 触发一次重新向量化以回填哈希。
     */
    private List<String> findUpdatedDocumentIds(
            String sourceIndex, String vectorIndex, AiKnowledgeBase base,
            Set<String> vectorized, List<String> scopedDocumentIds) {
        List<String> candidateIds = scopedDocumentIds.stream()
                .filter(vectorized::contains)
                .toList();
        if (candidateIds.isEmpty()) {
            return List.of();
        }
        Map<String, String> storedHashes = fetchStoredContentHashes(vectorIndex, base.getId(), candidateIds);
        Map<String, String> currentHashes = new HashMap<>();
        for (JsonNode document : fetchSourceDocumentsByIds(sourceIndex, candidateIds)) {
            String id = document.path("_id").asText();
            if (!id.isBlank()) {
                currentHashes.put(id, contentHashOf(document.path("_source")));
            }
        }
        return candidateIds.stream()
                .filter(id -> {
                    String current = currentHashes.get(id);
                    // 源文档已不在（比对间隙被删除）时不处理，留给全量重建清理
                    return current != null && !current.equals(storedHashes.get(id));
                })
                .toList();
    }

    /**
     * 批量读取文档首个分块（chunk_id = 文档ID:0）上存储的内容哈希，
     * 返回 文档ID -> content_hash；无存储哈希的文档不出现在结果中（视为需要重新向量化）。
     */
    private Map<String, String> fetchStoredContentHashes(
            String vectorIndex, Long knowledgeBaseId, List<String> documentIds) {
        Map<String, String> hashes = new HashMap<>();
        for (int start = 0; start < documentIds.size(); start += 500) {
            List<String> batch = documentIds.subList(start, Math.min(start + 500, documentIds.size()));
            Map<String, String> documentIdByChunkId = new HashMap<>(batch.size());
            ArrayNode idArray = objectMapper.createArrayNode();
            for (String documentId : batch) {
                String chunkDocumentId = knowledgeBaseChunkDocumentId(knowledgeBaseId, documentId + ":0");
                documentIdByChunkId.put(chunkDocumentId, documentId);
                idArray.add(chunkDocumentId);
            }
            ObjectNode body = objectMapper.createObjectNode().set("ids", idArray);
            try {
                HttpResponse<String> response = elasticsearchRequest(
                        "POST", "/" + vectorIndex + "/_mget", toJson(body));
                if (response.statusCode() >= 300) {
                    throw new IllegalStateException("读取文档分块内容哈希失败: "
                            + response.statusCode() + " " + response.body());
                }
                JsonNode root = objectMapper.readTree(response.body());
                for (JsonNode document : root.path("docs")) {
                    if (!document.path("found").asBoolean(false)) continue;
                    String documentId = documentIdByChunkId.get(document.path("_id").asText(""));
                    if (documentId == null) continue;
                    String hash = document.path("_source").path("content_hash").asText("");
                    if (!hash.isBlank()) {
                        hashes.put(documentId, hash);
                    }
                }
            } catch (Exception e) {
                if (e instanceof IllegalStateException state) throw state;
                throw new IllegalStateException("读取文档分块内容哈希失败: " + e.getMessage(), e);
            }
        }
        return hashes;
    }

    /**
     * 删除知识库内指定文档的全部向量分块（增量同步中内容变更文档的旧分块清理）。
     * doc_id 列表分批提交删除：单个 terms 查询的文档数超过 index.max_terms_count
     * （默认 65536）时 ES 会以 400 拒绝，大批量变更文档需按小批循环删除。
     */
    private void deleteKnowledgeDocumentVectors(
            String vectorIndex, Long knowledgeBaseId, List<String> documentIds) {
        if (documentIds.isEmpty()) return;
        if (documentIds.size() > VECTOR_DELETE_BATCH_SIZE) {
            log.info("删除变更文档旧向量：{} 篇文档分 {} 批删除（每批最多 {} 篇，规避 ES max_terms_count 限制）",
                    documentIds.size(),
                    (documentIds.size() + VECTOR_DELETE_BATCH_SIZE - 1) / VECTOR_DELETE_BATCH_SIZE,
                    VECTOR_DELETE_BATCH_SIZE);
        }
        for (int start = 0; start < documentIds.size(); start += VECTOR_DELETE_BATCH_SIZE) {
            List<String> batch = documentIds.subList(start,
                    Math.min(start + VECTOR_DELETE_BATCH_SIZE, documentIds.size()));
            ObjectNode bool = objectMapper.createObjectNode();
            appendTo(bool, "filter").add(knowledgeBaseOwnerQuery(knowledgeBaseId));
            appendTo(bool, "filter").add(objectMapper.createObjectNode()
                    .set("terms", objectMapper.createObjectNode()
                            .set("doc_id", objectMapper.valueToTree(batch))));
            ObjectNode body = objectMapper.createObjectNode()
                    .set("query", objectMapper.createObjectNode().set("bool", bool));
            try {
                HttpResponse<String> response = elasticsearchRequest("POST",
                        "/" + vectorIndex + "/_delete_by_query?refresh=true&conflicts=proceed",
                        toJson(body));
                if (response.statusCode() >= 300 && response.statusCode() != 404) {
                    throw new IllegalStateException("删除变更文档旧向量失败: "
                            + response.statusCode() + " " + response.body());
                }
            } catch (Exception e) {
                if (e instanceof IllegalStateException state) throw state;
                throw new IllegalStateException("删除变更文档旧向量失败: " + e.getMessage(), e);
            }
        }
    }

    /** 把源文档逐篇分块、embedding 并写入知识库向量索引，返回写入分块数 */
    private long indexKnowledgeBaseDocuments(AiKnowledgeBase base, AiRagVectorModel model,
            List<JsonNode> documents, List<AiRagChunkStrategy> chunkStrategies,
            BooleanSupplier cancelChecker) {
        List<ObjectNode> operations = new ArrayList<>();
        List<KnowledgeVectorChunk> embeddingBatch = new ArrayList<>(EMBEDDING_BATCH_SIZE);
        long chunks = 0;
        for (JsonNode document : documents) {
            if (cancelChecker.getAsBoolean()) {
                throw new SyncCancelledException();
            }
            JsonNode source = document.path("_source");
            String id = document.path("_id").asText();
            String title = source.path("title").asText("");
            String content = source.path("content").asText("");
            String contentHash = contentHashOf(source);
            ChunkingResult chunking = splitText(documentText(title, content), documentTypes(source),
                    chunkStrategies, model);
            List<String> parts = chunking.chunks();
            for (int i = 0; i < parts.size(); i++) {
                embeddingBatch.add(new KnowledgeVectorChunk(id, i, title,
                        chunking.headings().get(i), parts.get(i),
                        chunking.parentTexts().get(i),
                        chunking.strategy().getId(), chunking.strategy().getName(),
                        contentHash));
                if (embeddingBatch.size() == EMBEDDING_BATCH_SIZE) {
                    if (cancelChecker.getAsBoolean()) {
                        throw new SyncCancelledException();
                    }
                    chunks += indexKnowledgeBaseChunkBatch(
                            base, model, embeddingBatch, operations);
                    embeddingBatch.clear();
                }
            }
        }
        if (!embeddingBatch.isEmpty()) {
            chunks += indexKnowledgeBaseChunkBatch(base, model, embeddingBatch, operations);
        }
        if (!operations.isEmpty()) {
            bulkOperations(operations, false);
        }
        return chunks;
    }

    private long indexKnowledgeBaseChunkBatch(
            AiKnowledgeBase base,
            AiRagVectorModel model,
            List<KnowledgeVectorChunk> batch,
            List<ObjectNode> operations) {
        List<String> texts = batch.stream().map(KnowledgeVectorChunk::content).toList();
        List<List<Double>> embeddings = createEmbeddings(texts, model, model.getDimensions());
        for (int i = 0; i < batch.size(); i++) {
            KnowledgeVectorChunk chunk = batch.get(i);
            String chunkId = chunk.documentId() + ":" + chunk.chunkIndex();
            operations.add(objectMapper.createObjectNode()
                    .set("index", objectMapper.createObjectNode()
                            .put("_index", resolveKnowledgeVectorIndex(model))
                            .put("_id", knowledgeBaseChunkDocumentId(base.getId(), chunkId))));
            ObjectNode row = objectMapper.createObjectNode();
            row.put("doc_id", chunk.documentId()).put("chunk_id", chunkId)
                    .put("title", chunk.title()).put("heading", chunk.heading())
                    .put("content", chunk.content()).put("parent_text", chunk.parentText())
                    .put("url", "").put("spiderName", "上传文档")
                    .put("knowledgeBaseId", base.getId())
                    .put("embedding_model", model.getEmbeddingModel())
                    .put("chunk_strategy_id", chunk.strategyId())
                    .put("chunk_strategy_name", chunk.strategyName())
                    .put("content_hash", chunk.contentHash());
            ArrayNode vector = row.putArray(properties.resolveVectorField());
            embeddings.get(i).forEach(vector::add);
            operations.add(row);
        }
        if (operations.size() >= 200) {
            bulkOperations(operations, false);
            operations.clear();
        }
        return batch.size();
    }

    public RagDtos.SyncResult syncContentIndex() {
        RagProperties.Rag rag = properties.getRag();
        AiRagVectorModel chunkModel = vectorModelFromProperties(rag);
        List<AiRagChunkStrategy> chunkStrategies = chunkStrategyService.all();
        List<JsonNode> documents = fetchContentDocuments();
        deleteExistingVectors();

        List<ObjectNode> operations = new ArrayList<>();
        long chunks = 0;
        for (JsonNode document : documents) {
            String id = document.path("_id").asText();
            JsonNode source = document.path("_source");
            String title = source.path("title").asText("");
            String content = source.path("content").asText("");
            String url = source.path("url").asText("");
            String spiderName = source.path("spiderName").asText("");
            long spiderId = source.path("spiderId").asLong(-1);
            ChunkingResult chunking = splitText(documentText(title, content), documentTypes(source),
                    chunkStrategies, chunkModel);
            List<String> parts = chunking.chunks();
            for (int start = 0; start < parts.size(); start += EMBEDDING_BATCH_SIZE) {
                List<String> batch = parts.subList(start,
                        Math.min(start + EMBEDDING_BATCH_SIZE, parts.size()));
                List<List<Double>> embeddings = createEmbeddings(batch);
                for (int i = 0; i < batch.size(); i++) {
                    String chunkId = id + ":" + (start + i);
                    ObjectNode action = objectMapper.createObjectNode();
                    action.set("index", objectMapper.createObjectNode()
                            .put("_index", properties.resolveVectorIndex())
                            .put("_id", chunkId));
                    operations.add(action);

                    ObjectNode row = objectMapper.createObjectNode();
                    row.put("doc_id", id);
                    row.put("chunk_id", chunkId);
                    row.put("title", title);
                    row.put("heading", chunking.headings().get(start + i));
                    row.put("content", batch.get(i));
                    row.put("parent_text", chunking.parentTexts().get(start + i));
                    row.put("url", url);
                    row.put("spiderName", spiderName);
                    row.put("embedding_model", rag.getEmbeddingModel());
                    row.put("chunk_strategy_id", chunking.strategy().getId());
                    row.put("chunk_strategy_name", chunking.strategy().getName());
                    if (spiderId >= 0) row.put("spiderId", spiderId);
                    ArrayNode vector = row.putArray(properties.resolveVectorField());
                    embeddings.get(i).forEach(vector::add);
                    operations.add(row);
                    chunks++;
                }
                if (operations.size() >= 200) {
                    bulkOperations(operations, false);
                    operations.clear();
                }
            }
        }

        if (!operations.isEmpty()) {
            bulkOperations(operations, false);
        }
        refreshIndex(properties.resolveVectorIndex());

        RagDtos.SyncResult result = new RagDtos.SyncResult();
        result.setSourceDocuments(documents.size());
        result.setChunks(chunks);
        result.setVectorDocuments(chunks);
        return result;
    }

    public java.util.List<AiKnowledgeDocumentDtos.Response> listKnowledgeDocuments(Long knowledgeBaseId) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        if (knowledgeBaseMapper.selectById(knowledgeBaseId) == null)
            throw new BizException("知识库不存在");
        return knowledgeDocumentMapper.selectList(new LambdaQueryWrapper<AiKnowledgeDocument>()
                        .eq(AiKnowledgeDocument::getKnowledgeBaseId, knowledgeBaseId)
                        .orderByDesc(AiKnowledgeDocument::getCreateTime))
                .stream().map(record -> {
                    AiKnowledgeDocumentDtos.Response response = new AiKnowledgeDocumentDtos.Response();
                    response.setId(record.getId());
                    response.setKnowledgeBaseId(record.getKnowledgeBaseId());
                    response.setTitle(record.getTitle());
                    response.setOriginalName(record.getOriginalName());
                    response.setContentType(record.getContentType());
                    response.setFileSize(record.getFileSize());
                    response.setMinioBucket(record.getMinioBucket());
                    response.setObjectName(record.getObjectName());
                    response.setSourceDocumentId(record.getSourceDocumentId());
                    response.setVectorized(record.getVectorized());
                    response.setCreateTime(record.getCreateTime());
                    return response;
                }).toList();
    }

    public AiKnowledgeDocumentDtos.Response uploadKnowledgeDocument(
            Long knowledgeBaseId, MultipartFile file) {
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        if (!"UPLOAD".equalsIgnoreCase(base.getSourceType()))
            throw new BizException("该知识库不是直接上传类型");
        if (file == null || file.isEmpty()) throw new BizException("请选择要上传的文档");

        String originalName = file.getOriginalFilename();
        if (!StringUtils.hasText(originalName)) originalName = "未命名文档";
        String title = originalName.replaceFirst("\\.[^.]+$", "");
        String content;
        try (java.io.InputStream input = file.getInputStream()) {
            content = isMarkdownDocument(originalName, file.getContentType())
                    ? decodeMarkdown(input)
                    : extractTextWithTika(input, originalName);
        } catch (Exception e) {
            throw new IllegalStateException("文档解析失败: " + e.getMessage(), e);
        }
        if (!StringUtils.hasText(content)) throw new BizException("文档没有可解析的文本内容");

        String bucket = StringUtils.hasText(uploadBucket)
                ? uploadBucket.trim().toLowerCase(java.util.Locale.ROOT) : "crawler-knowledge";
        String objectName = "knowledge/" + knowledgeBaseId + "/"
                + java.util.UUID.randomUUID().toString().replace("-", "") + "_" + originalName;
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            try (java.io.InputStream input = file.getInputStream()) {
                minioClient.putObject(PutObjectArgs.builder()
                        .bucket(bucket).object(objectName).stream(input, file.getSize(), -1)
                        .contentType(file.getContentType()).build());
            }
        } catch (Exception e) {
            throw new IllegalStateException("文件上传到 MinIO 失败: " + e.getMessage(), e);
        }

        String sourceDocumentId = "upload_" + java.util.UUID.randomUUID().toString().replace("-", "");
        ObjectNode source = objectMapper.createObjectNode();
        source.put("title", title).put("content", content).put("url", objectName)
                .put("originalName", originalName)
                .put("contentType", file.getContentType() == null ? "" : file.getContentType())
                .put("spiderName", "上传文档").put("knowledgeBaseId", knowledgeBaseId);
        try {
            HttpResponse<String> indexed = elasticsearchRequest("PUT",
                    "/" + properties.resolveSourceIndex() + "/_doc/" + sourceDocumentId, toJson(source));
            if (indexed.statusCode() >= 300)
                throw new IllegalStateException("写入知识库源索引失败: " + indexed.statusCode());
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("写入知识库源索引失败: " + e.getMessage(), e);
        }

        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        try {
            vectorizeUploadedDocument(base, model, sourceDocumentId, source);
        } catch (RuntimeException e) {
            throw new IllegalStateException("文档向量化失败: " + e.getMessage(), e);
        }

        AiKnowledgeDocument record = new AiKnowledgeDocument();
        record.setKnowledgeBaseId(knowledgeBaseId);
        record.setTitle(title);
        record.setOriginalName(originalName);
        record.setContentType(file.getContentType() == null ? "" : file.getContentType());
        record.setFileSize(file.getSize());
        record.setMinioBucket(bucket);
        record.setObjectName(objectName);
        record.setSourceDocumentId(sourceDocumentId);
        record.setVectorized(true);
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(record.getCreateTime());
        if (knowledgeDocumentMapper.insert(record) != 1)
            throw new IllegalStateException("保存上传文档记录失败");

        AiKnowledgeDocumentDtos.Response response = new AiKnowledgeDocumentDtos.Response();
        response.setId(record.getId());
        response.setKnowledgeBaseId(record.getKnowledgeBaseId());
        response.setTitle(record.getTitle());
        response.setOriginalName(record.getOriginalName());
        response.setContentType(record.getContentType());
        response.setFileSize(record.getFileSize());
        response.setMinioBucket(record.getMinioBucket());
        response.setObjectName(record.getObjectName());
        response.setSourceDocumentId(record.getSourceDocumentId());
        response.setVectorized(record.getVectorized());
        response.setCreateTime(record.getCreateTime());
        return response;
    }

    /** 彻底删除上传文档：MinIO 原始文件、向量分块、源文档记录及排除状态，不可恢复 */
    public void deleteKnowledgeDocument(Long knowledgeBaseId, String sourceDocumentId) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        if (!"UPLOAD".equalsIgnoreCase(base.getSourceType()))
            throw new BizException("仅上传类型知识库的文档支持删除");
        if (!StringUtils.hasText(sourceDocumentId)) throw new BizException("文档 ID 不能为空");
        AiKnowledgeDocument record = knowledgeDocumentMapper.selectOne(
                new LambdaQueryWrapper<AiKnowledgeDocument>()
                        .eq(AiKnowledgeDocument::getKnowledgeBaseId, knowledgeBaseId)
                        .eq(AiKnowledgeDocument::getSourceDocumentId, sourceDocumentId));
        if (record == null) throw new BizException("找不到对应的知识库上传文档");

        // 先删 MinIO 文件：失败则整体报错保留数据可重试；文件已不存在时忽略
        String bucket = StringUtils.hasText(record.getMinioBucket())
                ? record.getMinioBucket() : uploadBucket;
        try {
            minioClient.removeObject(RemoveObjectArgs.builder()
                    .bucket(bucket).object(record.getObjectName()).build());
        } catch (ErrorResponseException e) {
            String code = e.errorResponse() == null ? "" : e.errorResponse().code();
            if (!"NoSuchKey".equals(code) && !"NoSuchBucket".equals(code)) {
                throw new IllegalStateException("删除 MinIO 文件失败: " + e.getMessage(), e);
            }
        } catch (Exception e) {
            throw new IllegalStateException("删除 MinIO 文件失败: " + e.getMessage(), e);
        }

        deleteDocumentVectorsExcept(
                resolveKnowledgeVectorIndex(base), sourceDocumentId, List.of(), base.getId());
        try {
            String encodedId = URLEncoder.encode(sourceDocumentId, StandardCharsets.UTF_8)
                    .replace("+", "%20");
            HttpResponse<String> response = elasticsearchRequest("DELETE",
                    "/" + properties.resolveSourceIndex() + "/_doc/" + encodedId + "?refresh=true", null);
            if (response.statusCode() >= 300 && response.statusCode() != 404)
                throw new IllegalStateException("删除知识库源文档失败: " + response.statusCode());
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("删除知识库源文档失败: " + e.getMessage(), e);
        }
        excludedDocumentMapper.delete(new LambdaQueryWrapper<AiRagExcludedDocument>()
                .eq(AiRagExcludedDocument::getSourceIndex, properties.resolveSourceIndex())
                .eq(AiRagExcludedDocument::getDocumentId, sourceDocumentId));
        if (knowledgeDocumentMapper.deleteById(record.getId()) != 1)
            throw new IllegalStateException("删除上传文档记录失败");
    }

    /** 清除知识库全部文档的向量分块：源文档与 MinIO 文件保留，之后可通过重建或重新向量化恢复 */
    public void clearKnowledgeVectorIndex(Long knowledgeBaseId) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        // 索引不存在时 _delete_by_query 返回 404，deleteKnowledgeVectors 已按成功处理
        deleteKnowledgeVectors(resolveKnowledgeVectorIndex(model), base.getId());
        // 上传文档记录回写为未向量化，保持列表向量状态一致
        knowledgeDocumentMapper.update(null, new LambdaUpdateWrapper<AiKnowledgeDocument>()
                .eq(AiKnowledgeDocument::getKnowledgeBaseId, knowledgeBaseId)
                .set(AiKnowledgeDocument::getVectorized, false)
                .set(AiKnowledgeDocument::getUpdateTime, LocalDateTime.now()));
    }

    private int vectorizeUploadedDocument(
            AiKnowledgeBase base, AiRagVectorModel model, String sourceDocumentId, JsonNode source) {
        return vectorizeUploadedDocument(base, model, sourceDocumentId, source, null);
    }

    private int vectorizeUploadedDocument(
            AiKnowledgeBase base, AiRagVectorModel model, String sourceDocumentId,
            JsonNode source, Long strategyId) {
        ensureKnowledgeVectorIndex(base, model);
        String title = source.path("title").asText("");
        String content = source.path("content").asText("");
        List<AiRagChunkStrategy> chunkStrategies = chunkStrategyService.all();
        List<ObjectNode> operations = new ArrayList<>();
        ChunkingResult chunking = splitText(documentText(title, content), documentTypes(source),
                chunkStrategies, model, strategyId);
        List<String> parts = chunking.chunks();
        List<String> chunkIds = new ArrayList<>(parts.size());
        for (int start = 0; start < parts.size(); start += EMBEDDING_BATCH_SIZE) {
            List<String> batch = parts.subList(start,
                    Math.min(start + EMBEDDING_BATCH_SIZE, parts.size()));
            List<List<Double>> embeddings = createEmbeddings(batch, model, model.getDimensions());
            for (int i = 0; i < batch.size(); i++) {
                String chunkId = sourceDocumentId + ":" + (start + i);
                chunkIds.add(chunkId);
                operations.add(objectMapper.createObjectNode()
                        .set("index", objectMapper.createObjectNode()
                                .put("_index", resolveKnowledgeVectorIndex(model))
                                .put("_id", knowledgeBaseChunkDocumentId(base.getId(), chunkId))));
                ObjectNode row = objectMapper.createObjectNode();
                row.put("doc_id", sourceDocumentId).put("chunk_id", chunkId)
                        .put("title", title).put("heading", chunking.headings().get(start + i))
                        .put("content", batch.get(i))
                        .put("parent_text", chunking.parentTexts().get(start + i))
                        .put("url", "").put("spiderName", "上传文档")
                        .put("knowledgeBaseId", base.getId())
                        .put("embedding_model", model.getEmbeddingModel())
                        .put("chunk_strategy_id", chunking.strategy().getId())
                        .put("chunk_strategy_name", chunking.strategy().getName())
                        .put("content_hash", contentHashOf(source));
                ArrayNode vector = row.putArray(properties.resolveVectorField());
                embeddings.get(i).forEach(vector::add);
                operations.add(row);
            }
        }
        if (!operations.isEmpty()) {
            bulkOperations(operations);
            deleteDocumentVectorsExcept(
                    resolveKnowledgeVectorIndex(base), sourceDocumentId, chunkIds, base.getId());
        }
        return parts.size();
    }

    /**
     * 确保知识库向量索引可用。
     * 仅当索引不存在（404）时按完整 mapping 初始化创建；
     * 索引已存在则直接复用，禁止删除重建或变更既有映射。
     */
    private void ensureKnowledgeVectorIndex(AiKnowledgeBase base, AiRagVectorModel model) {
        String vectorIndex = resolveKnowledgeVectorIndex(model);
        ObjectNode mapping = objectMapper.createObjectNode();
        ObjectNode properties = mapping.putObject("mappings").putObject("properties");
        properties.putObject(this.properties.resolveVectorField())
                .put("type", "dense_vector")
                .put("dims", model.getDimensions())
                .put("index", true)
                .put("similarity", "cosine");
        properties.putObject("doc_id").put("type", "keyword");
        properties.putObject("chunk_id").put("type", "keyword");
        properties.putObject("title").put("type", "text")
                .put("analyzer", "ik_max_word").put("search_analyzer", "ik_smart");
        properties.putObject("heading").put("type", "text")
                .put("analyzer", "ik_max_word").put("search_analyzer", "ik_smart");
        properties.putObject("content").put("type", "text")
                .put("analyzer", "ik_max_word").put("search_analyzer", "ik_smart");
        // 父块文本（small-to-big）：不建倒排索引，仅用于检索后补充上下文
        properties.putObject("parent_text").put("type", "text").put("index", false);
        properties.putObject("url").put("type", "keyword");
        properties.putObject("spiderName").put("type", "keyword");
        properties.putObject("knowledgeBaseId").put("type", "long");
        properties.putObject("embedding_model").put("type", "keyword");
        properties.putObject("chunk_strategy_id").put("type", "long");
        properties.putObject("chunk_strategy_name").put("type", "keyword");
        try {
            HttpResponse<String> existing = elasticsearchRequest("HEAD",
                    "/" + vectorIndex, null);
            if (existing.statusCode() == 404) {
                HttpResponse<String> created = elasticsearchRequest("PUT",
                        "/" + vectorIndex, toJson(mapping));
                if (created.statusCode() >= 300)
                    throw new IllegalStateException("创建知识库向量索引失败: " + created.statusCode());
            } else if (existing.statusCode() >= 300) {
                throw new IllegalStateException("检查知识库向量索引失败: " + existing.statusCode());
            }
            // 索引已存在则直接复用，不重复初始化映射
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("初始化知识库向量索引失败: " + e.getMessage(), e);
        }
    }

    public KnowledgeBaseDtos.Stats getKnowledgeBaseStats(Long knowledgeBaseId) {
        if (knowledgeBaseId == null) return getKnowledgeBaseStats();
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        ensureKnowledgeVectorIndex(base, model);
        KnowledgeBaseDtos.Stats stats = new KnowledgeBaseDtos.Stats();
        stats.setSourceIndex(properties.resolveSourceIndex());
        String vectorIndex = resolveKnowledgeVectorIndex(model);
        stats.setVectorIndex(vectorIndex);
        List<String> excludedIds = getExcludedDocumentIds(properties.resolveSourceIndex());
        stats.setSourceDocuments(countDocuments(properties.resolveSourceIndex(),
                sourceDocumentQuery(null, true, List.of(), base)));
        ObjectNode excludedQuery = excludedDocumentIdsQuery(excludedIds);
        if (!excludedIds.isEmpty()) {
            ObjectNode bool = objectMapper.createObjectNode();
            applyKnowledgeBaseScope(bool, base);
            appendTo(bool, "must").add(excludedQuery);
            excludedQuery = objectMapper.createObjectNode().set("bool", bool);
        }
        stats.setExcludedDocuments(excludedIds.isEmpty() ? 0
                : countDocuments(properties.resolveSourceIndex(), excludedQuery));
        stats.setIncludedDocuments(Math.max(0,
                stats.getSourceDocuments() - stats.getExcludedDocuments()));
        stats.setVectorDocuments(countVectorDocuments(vectorIndex, base.getId()));
        return stats;
    }

    public KnowledgeBaseDtos.Stats getKnowledgeBaseStats() {
        RagProperties.Rag rag = properties.getRag();
        KnowledgeBaseDtos.Stats stats = new KnowledgeBaseDtos.Stats();
        stats.setSourceIndex(rag.getSourceIndex());
        stats.setVectorIndex(properties.resolveVectorIndex());
        List<String> excludedIds = getExcludedDocumentIds();
        stats.setSourceDocuments(countDocuments(rag.getSourceIndex(), matchAllQuery()));
        stats.setExcludedDocuments(excludedIds.isEmpty() ? 0
                : countDocuments(rag.getSourceIndex(), excludedDocumentIdsQuery(excludedIds)));
        stats.setIncludedDocuments(Math.max(0,
                stats.getSourceDocuments() - stats.getExcludedDocuments()));
        stats.setVectorDocuments(countVectorDocuments(properties.resolveVectorIndex()));
        return stats;
    }

    public KnowledgeBaseDtos.DocumentPage listKnowledgeBaseDocuments(
            Long knowledgeBaseId, int page, int pageSize, String keyword,
            boolean includeExcluded, Boolean vectorized) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        if (page < 1 || pageSize < 1 || pageSize > 100 || (long) (page - 1) * pageSize >= 10_000) {
            throw new BizException("分页参数不合法");
        }
        List<String> excludedIds = getExcludedDocumentIds(properties.resolveSourceIndex());
        ObjectNode query = sourceDocumentQuery(keyword, includeExcluded, excludedIds, base);
        if (vectorized != null) {
            Set<String> vectorizedDocumentIds = findAllVectorizedDocumentIds(base);
            if (Boolean.TRUE.equals(vectorized) && vectorizedDocumentIds.isEmpty()) {
                KnowledgeBaseDtos.DocumentPage emptyPage = new KnowledgeBaseDtos.DocumentPage();
                emptyPage.setRecords(List.of());
                emptyPage.setTotal(0);
                emptyPage.setPage(page);
                emptyPage.setPageSize(pageSize);
                return emptyPage;
            }
            if (!vectorizedDocumentIds.isEmpty()) {
                ObjectNode bool = objectMapper.createObjectNode();
                bool.putArray("filter").add(query);
                ObjectNode idFilter = objectMapper.createObjectNode().set("terms",
                        objectMapper.createObjectNode()
                                .set("_id", objectMapper.valueToTree(vectorizedDocumentIds)));
                if (Boolean.TRUE.equals(vectorized)) {
                    bool.withArray("filter").add(idFilter);
                } else {
                    bool.putArray("must_not").add(idFilter);
                }
                query = objectMapper.createObjectNode().set("bool", bool);
            }
        }
        ObjectNode body = objectMapper.createObjectNode()
                .put("from", (page - 1) * pageSize)
                .put("size", pageSize);
        body.putArray("sort").add("_doc");
        body.putArray("_source").add("title").add("content").add("url")
                .add("spiderName").add("spiderId");
        body.set("query", query);
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + properties.resolveSourceIndex() + "/_search", toJson(body));
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取知识库文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode totalNode = root.path("hits").path("total");
            long total = totalNode.isNumber() ? totalNode.asLong() : totalNode.path("value").asLong();
            List<KnowledgeBaseDtos.Document> records = new ArrayList<>();
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                KnowledgeBaseDtos.Document document = new KnowledgeBaseDtos.Document();
                document.setId(hit.path("_id").asText());
                document.setTitle(source.path("title").asText(""));
                document.setSnippet(snippet(source.path("content").asText(""), 240));
                document.setUrl(source.path("url").asText(""));
                document.setSpiderName(source.path("spiderName").asText(""));
                document.setSpiderId(source.path("spiderId").isNumber()
                        ? source.path("spiderId").asLong() : null);
                document.setExcluded(excludedIds.contains(document.getId()));
                records.add(document);
            }
            Map<String, Long> chunkCounts = findVectorChunkCounts(base, records);
            records.forEach(document -> {
                long chunkCount = chunkCounts.getOrDefault(document.getId(), 0L);
                document.setChunkCount(chunkCount);
                document.setVectorized(chunkCount > 0);
            });
            KnowledgeBaseDtos.DocumentPage result = new KnowledgeBaseDtos.DocumentPage();
            result.setRecords(records);
            result.setTotal(total);
            result.setPage(page);
            result.setPageSize(pageSize);
            return result;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取知识库文档失败: " + e.getMessage(), e);
        }
    }

    private Map<String, Long> findVectorChunkCounts(
            AiKnowledgeBase base, List<KnowledgeBaseDtos.Document> documents) {
        if (documents.isEmpty()) return Map.of();
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");

        ArrayNode documentIds = objectMapper.createArrayNode();
        documents.forEach(document -> documentIds.add(document.getId()));
        ObjectNode filters = objectMapper.createObjectNode();
        // 先限定本页文档，再叠加知识库归属；两者必须同时生效，否则聚合会退化为整个知识库
        appendTo(filters, "filter")
                .add(objectMapper.createObjectNode().set("terms",
                        objectMapper.createObjectNode().set("doc_id", documentIds)));
        applyKnowledgeBaseVectorScope(filters, base);
        ObjectNode body = objectMapper.createObjectNode().put("size", 0);
        body.set("query", objectMapper.createObjectNode().set("bool", filters));
        body.putObject("aggs").putObject("documents").putObject("terms")
                .put("field", "doc_id").put("size", documents.size());

        String vectorIndex = resolveKnowledgeVectorIndex(model);
        try {
            HttpResponse<String> response = elasticsearchRequest(
                    "POST", "/" + vectorIndex + "/_search", toJson(body));
            if (response.statusCode() == 404) return Map.of();
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取文档分块数量失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode buckets = objectMapper.readTree(response.body())
                    .path("aggregations").path("documents").path("buckets");
            Map<String, Long> chunkCounts = new java.util.HashMap<>();
            for (JsonNode bucket : buckets) {
                chunkCounts.put(bucket.path("key").asText(), bucket.path("doc_count").asLong());
            }
            return chunkCounts;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取文档分块数量失败: " + e.getMessage(), e);
        }
    }

    private Set<String> findAllVectorizedDocumentIds(AiKnowledgeBase base) {
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        String vectorIndex = resolveKnowledgeVectorIndex(model);
        Set<String> documentIds = new HashSet<>();
        ObjectNode body = objectMapper.createObjectNode().put("size", 0);
        ObjectNode scope = objectMapper.createObjectNode();
        applyKnowledgeBaseVectorScope(scope, base);
        body.set("query", objectMapper.createObjectNode().set("bool", scope));
        ObjectNode composite = body.putObject("aggs").putObject("documents")
                .putObject("composite").put("size", 1000);
        composite.putArray("sources").addObject()
                .putObject("document_id").putObject("terms").put("field", "doc_id");

        try {
            while (true) {
                HttpResponse<String> response = elasticsearchRequest(
                        "POST", "/" + vectorIndex + "/_search", toJson(body));
                if (response.statusCode() == 404) return Set.of();
                if (response.statusCode() >= 300) {
                    throw new IllegalStateException("读取文档向量状态失败: " + response.statusCode()
                            + " " + response.body());
                }
                JsonNode aggregations = objectMapper.readTree(response.body())
                        .path("aggregations").path("documents");
                JsonNode buckets = aggregations.path("buckets");
                for (JsonNode bucket : buckets) {
                    documentIds.add(bucket.path("key").path("document_id").asText());
                }
                JsonNode afterKey = aggregations.path("after_key");
                if (!afterKey.isObject() || buckets.isEmpty()) break;
                composite.set("after", afterKey.deepCopy());
            }
            return documentIds;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取文档向量状态失败: " + e.getMessage(), e);
        }
    }

    public KnowledgeBaseDtos.DocumentPage listKnowledgeBaseDocuments(
            int page, int pageSize, String keyword, boolean includeExcluded) {
        if (page < 1 || pageSize < 1 || pageSize > 100 || (long) (page - 1) * pageSize >= 10_000) {
            throw new BizException("分页参数不合法");
        }
        List<String> excludedIds = getExcludedDocumentIds();
        ObjectNode query = sourceDocumentQuery(keyword, includeExcluded, excludedIds, null);
        ObjectNode body = objectMapper.createObjectNode()
                .put("from", (page - 1) * pageSize)
                .put("size", pageSize);
        body.putArray("sort").add("_doc");
        body.putArray("_source").add("title").add("content").add("url")
                .add("spiderName").add("spiderId");
        body.set("query", query);
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + properties.resolveSourceIndex() + "/_search", toJson(body));
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取知识库文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode totalNode = root.path("hits").path("total");
            long total = totalNode.isNumber() ? totalNode.asLong() : totalNode.path("value").asLong();
            List<KnowledgeBaseDtos.Document> records = new ArrayList<>();
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                KnowledgeBaseDtos.Document document = new KnowledgeBaseDtos.Document();
                document.setId(hit.path("_id").asText());
                document.setTitle(source.path("title").asText(""));
                document.setSnippet(snippet(source.path("content").asText(""), 240));
                document.setUrl(source.path("url").asText(""));
                document.setSpiderName(source.path("spiderName").asText(""));
                document.setSpiderId(source.path("spiderId").isNumber()
                        ? source.path("spiderId").asLong() : null);
                document.setExcluded(excludedIds.contains(document.getId()));
                records.add(document);
            }
            KnowledgeBaseDtos.DocumentPage result = new KnowledgeBaseDtos.DocumentPage();
            result.setRecords(records);
            result.setTotal(total);
            result.setPage(page);
            result.setPageSize(pageSize);
            return result;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取知识库文档失败: " + e.getMessage(), e);
        }
    }

    private List<KnowledgeBaseDtos.Document> sampleRandomKnowledgeBaseDocuments(
            Long knowledgeBaseId, int sampleSize) {
        if (knowledgeBaseId == null) throw new BizException("请选择知识库");
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");

        List<String> excludedIds = getExcludedDocumentIds(properties.resolveSourceIndex());
        ObjectNode randomQuery = objectMapper.createObjectNode();
        randomQuery.set("query", sourceDocumentQuery(null, false, excludedIds, base));
        randomQuery.putObject("random_score");
        ObjectNode body = objectMapper.createObjectNode().put("size", sampleSize);
        body.putArray("sort").addObject().put("_score", "desc");
        body.putArray("_source").add("title").add("content");
        body.set("query", objectMapper.createObjectNode().set("function_score", randomQuery));

        try {
            HttpResponse<String> response = elasticsearchRequest(
                    "POST", "/" + properties.resolveSourceIndex() + "/_search", toJson(body));
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("随机读取知识库文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            List<KnowledgeBaseDtos.Document> documents = new ArrayList<>();
            JsonNode root = objectMapper.readTree(response.body());
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                KnowledgeBaseDtos.Document document = new KnowledgeBaseDtos.Document();
                document.setId(hit.path("_id").asText());
                document.setTitle(source.path("title").asText(""));
                document.setSnippet(snippet(source.path("content").asText(""), 240));
                documents.add(document);
            }
            return documents;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("随机读取知识库文档失败: " + e.getMessage(), e);
        }
    }

    public KnowledgeBaseDtos.DocumentDetail getKnowledgeBaseDocument(
            Long knowledgeBaseId, String documentId) {
        if (knowledgeBaseId == null) return getKnowledgeBaseDocument(documentId);
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        assertKnowledgeBaseOwnsDocument(base, documentId);
        JsonNode hit = findSourceDocument(properties.resolveSourceIndex(), documentId,
                "title", "content", "url", "spiderName", "spiderId", "images");
        JsonNode source = hit.path("_source");
        KnowledgeBaseDtos.DocumentDetail detail = new KnowledgeBaseDtos.DocumentDetail();
        detail.setId(hit.path("_id").asText());
        detail.setTitle(source.path("title").asText(""));
        detail.setContent(source.path("content").asText(""));
        detail.setUrl(source.path("url").asText(""));
        detail.setSpiderName(source.path("spiderName").asText(""));
        detail.setSpiderId(source.path("spiderId").isNumber()
                ? source.path("spiderId").asLong() : null);
        detail.setImages(readDocumentImages(source));
        detail.setExcluded(excludedDocumentMapper.selectCount(
                new LambdaQueryWrapper<AiRagExcludedDocument>()
                        .eq(AiRagExcludedDocument::getSourceIndex, properties.resolveSourceIndex())
                        .eq(AiRagExcludedDocument::getDocumentId, documentId)) > 0);
        return detail;
    }

    public KnowledgeBaseDtos.DocumentDetail getKnowledgeBaseDocument(String documentId) {
        JsonNode hit = findSourceDocument(properties.resolveSourceIndex(), documentId,
                "title", "content", "url", "spiderName", "spiderId", "images");
        JsonNode source = hit.path("_source");
        KnowledgeBaseDtos.DocumentDetail detail = new KnowledgeBaseDtos.DocumentDetail();
        detail.setId(hit.path("_id").asText());
        detail.setTitle(source.path("title").asText(""));
        detail.setContent(source.path("content").asText(""));
        detail.setUrl(source.path("url").asText(""));
        detail.setSpiderName(source.path("spiderName").asText(""));
        detail.setSpiderId(source.path("spiderId").isNumber()
                ? source.path("spiderId").asLong() : null);
        detail.setImages(readDocumentImages(source));
        detail.setExcluded(isDocumentExcluded(documentId));
        return detail;
    }

    /**
     * 按字符偏移分页读取文档原文。
     * ES 的 text 字段不支持子串读取，服务端整篇取出后切片：
     * 页尾对齐换行（最多回退 1000 字符，避免切断 Markdown 语法），且不切开代理对（emoji）。
     */
    public KnowledgeBaseDtos.DocumentContentPage getKnowledgeBaseDocumentContent(
            Long knowledgeBaseId, String documentId, int offset, int limit) {
        if (limit <= 0) limit = 50000;
        if (limit > 200000) limit = 200000;
        if (offset < 0) offset = 0;
        if (knowledgeBaseId != null) {
            AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
            if (base == null) throw new BizException("知识库不存在");
            assertKnowledgeBaseOwnsDocument(base, documentId);
        }
        JsonNode hit = findSourceDocument(properties.resolveSourceIndex(), documentId, "content");
        String content = hit.path("_source").path("content").asText("");
        int total = content.length();
        int end = Math.min(total, offset + limit);
        if (end < total) {
            int searchFrom = Math.max(offset, end - 1000);
            int newline = content.lastIndexOf('\n', end - 1);
            if (newline >= searchFrom) end = newline + 1;
        }
        if (end < total && Character.isHighSurrogate(content.charAt(end - 1))) end--;
        KnowledgeBaseDtos.DocumentContentPage page = new KnowledgeBaseDtos.DocumentContentPage();
        page.setContent(content.substring(Math.min(offset, total), end));
        page.setTotalLength(total);
        page.setHasMore(end < total);
        return page;
    }

    private List<String> readDocumentImages(JsonNode source) {
        List<String> images = new ArrayList<>();
        JsonNode imageNodes = source.path("images");
        if (imageNodes.isArray()) {
            for (JsonNode image : imageNodes) {
                if (image.isTextual() && StringUtils.hasText(image.asText())) {
                    images.add(image.asText());
                }
            }
        }
        return images;
    }

    /** 聊天侧来源分块预览仍需在列表中携带正文，保持 includeContent=true */
    public java.util.List<KnowledgeBaseDtos.VectorChunk> getKnowledgeBaseDocumentChunks(
            Long knowledgeBaseId, String documentId) {
        return getKnowledgeBaseDocumentChunks(knowledgeBaseId, documentId, true);
    }

    public java.util.List<KnowledgeBaseDtos.VectorChunk> getKnowledgeBaseDocumentChunks(
            Long knowledgeBaseId, String documentId, boolean includeContent) {
        String vectorIndex;
        if (knowledgeBaseId == null) {
            vectorIndex = properties.resolveVectorIndex();
        } else {
            AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
            if (base == null) throw new BizException("知识库不存在");
            assertKnowledgeBaseOwnsDocument(base, documentId);
            vectorIndex = resolveKnowledgeVectorIndex(base);
        }
        ObjectNode body = objectMapper.createObjectNode()
                .put("size", 10000)
                .put("track_total_hits", false);
        body.putArray("sort").add("_doc");
        body.set("query", knowledgeBaseDocumentChunkQuery(knowledgeBaseId, documentId));
        body.set("_source", objectMapper.createArrayNode()
                .add("doc_id").add("chunk_id").add("knowledgeBaseId").add("title")
                .add("heading").add("content").add("embedding_model")
                .add("chunk_strategy_id").add("chunk_strategy_name"));
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + vectorIndex + "/_search", toJson(body));
            if (response.statusCode() == 404) return java.util.List.of();
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取文档向量分块失败: " + response.statusCode()
                        + " " + response.body());
            }
            java.util.List<KnowledgeBaseDtos.VectorChunk> chunks = new java.util.ArrayList<>();
            JsonNode root = objectMapper.readTree(response.body());
            AiKnowledgeBase chunkBase = knowledgeBaseId == null
                    ? null : knowledgeBaseMapper.selectById(knowledgeBaseId);
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                if (!documentId.equals(source.path("doc_id").asText())) continue;
                if (chunkBase != null && !belongsToKnowledgeBaseVectorChunk(chunkBase, source)) continue;
                String chunkId = source.path("chunk_id").asText(hit.path("_id").asText());
                // includeContent=false 时列表不返回分块正文（文档详情前端展开后经单分块接口按需加载）
                String content = source.path("content").asText("");
                KnowledgeBaseDtos.VectorChunk chunk = new KnowledgeBaseDtos.VectorChunk();
                chunk.setChunkId(chunkId);
                chunk.setIndex(parseChunkIndex(chunkId));
                chunk.setTitle(source.path("title").asText(""));
                chunk.setHeading(source.path("heading").asText(""));
                if (includeContent) chunk.setContent(content);
                chunk.setCharacterCount(content.length());
                chunk.setEmbeddingModel(source.path("embedding_model").asText(""));
                chunk.setChunkStrategyId(source.path("chunk_strategy_id").asText(""));
                chunk.setChunkStrategyName(source.path("chunk_strategy_name").asText(""));
                chunks.add(chunk);
            }
            chunks.sort(java.util.Comparator.comparingInt(KnowledgeBaseDtos.VectorChunk::getIndex));
            return chunks;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取文档向量分块失败: " + e.getMessage(), e);
        }
    }

    public long getKnowledgeBaseDocumentChunkCount(Long knowledgeBaseId, String documentId) {
        String vectorIndex;
        if (knowledgeBaseId == null) {
            vectorIndex = properties.resolveVectorIndex();
        } else {
            AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
            if (base == null) throw new BizException("知识库不存在");
            assertKnowledgeBaseOwnsDocument(base, documentId);
            vectorIndex = resolveKnowledgeVectorIndex(base);
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.set("query", knowledgeBaseDocumentChunkQuery(knowledgeBaseId, documentId));
        try {
            HttpResponse<String> response = elasticsearchRequest(
                    "POST", "/" + vectorIndex + "/_count", toJson(body));
            if (response.statusCode() == 404) return 0;
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取文档分块数量失败: " + response.statusCode()
                        + " " + response.body());
            }
            return objectMapper.readTree(response.body()).path("count").asLong();
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取文档分块数量失败: " + e.getMessage(), e);
        }
    }

    public java.util.List<KnowledgeBaseDtos.VectorChunk> getKnowledgeBaseDocumentChunk(
            Long knowledgeBaseId, String documentId, String chunkId) {
        if (!chunkId.startsWith(documentId + ":")
                || parseChunkIndex(chunkId) == Integer.MAX_VALUE) {
            throw new BizException("文档分块 ID 不合法");
        }
        String vectorIndex;
        if (knowledgeBaseId == null) {
            vectorIndex = properties.resolveVectorIndex();
        } else {
            AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
            if (base == null) throw new BizException("知识库不存在");
            assertKnowledgeBaseOwnsDocument(base, documentId);
            vectorIndex = resolveKnowledgeVectorIndex(base);
        }
        // 分块文档 _id 带知识库前缀，因此按 chunk_id 字段检索而不是直接 GET _id
        ObjectNode bool = objectMapper.createObjectNode();
        appendTo(bool, "filter").add(objectMapper.createObjectNode()
                .set("term", objectMapper.createObjectNode().put("doc_id", documentId)));
        appendTo(bool, "filter").add(objectMapper.createObjectNode()
                .set("term", objectMapper.createObjectNode().put("chunk_id", chunkId)));
        if (knowledgeBaseId != null) {
            appendTo(bool, "filter").add(knowledgeBaseOwnerQuery(knowledgeBaseId));
        } else {
            appendTo(bool, "must_not").add(knowledgeBaseDocumentExistsQuery());
        }
        ObjectNode body = objectMapper.createObjectNode().put("size", 1);
        body.putArray("sort").add("_doc");
        body.set("query", objectMapper.createObjectNode().set("bool", bool));
        body.set("_source", objectMapper.createArrayNode()
                .add("chunk_id").add("title").add("heading").add("content")
                .add("embedding_model").add("chunk_strategy_id").add("chunk_strategy_name"));
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + vectorIndex + "/_search", toJson(body));
            if (response.statusCode() == 404) return java.util.List.of();
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取文档向量分块失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                String resolvedChunkId = source.path("chunk_id").asText(chunkId);
                String content = source.path("content").asText("");
                KnowledgeBaseDtos.VectorChunk chunk = new KnowledgeBaseDtos.VectorChunk();
                chunk.setChunkId(resolvedChunkId);
                chunk.setIndex(parseChunkIndex(resolvedChunkId));
                chunk.setTitle(source.path("title").asText(""));
                chunk.setHeading(source.path("heading").asText(""));
                chunk.setContent(content);
                chunk.setCharacterCount(content.length());
                chunk.setEmbeddingModel(source.path("embedding_model").asText(""));
                chunk.setChunkStrategyId(source.path("chunk_strategy_id").asText(""));
                chunk.setChunkStrategyName(source.path("chunk_strategy_name").asText(""));
                return java.util.List.of(chunk);
            }
            return java.util.List.of();
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取文档向量分块失败: " + e.getMessage(), e);
        }
    }

    private int parseChunkIndex(String chunkId) {
        int separator = chunkId.lastIndexOf(':');
        if (separator >= 0) {
            try {
                return Integer.parseInt(chunkId.substring(separator + 1));
            } catch (NumberFormatException ignored) {
                // Keep the original ES hit order when the chunk ID is not numeric.
            }
        }
        return Integer.MAX_VALUE;
    }

    public RagDtos.DocumentVectorizationResult vectorizeDocument(
            Long knowledgeBaseId, String documentId) {
        return vectorizeDocument(knowledgeBaseId, documentId, null);
    }

    /**
     * 重新向量化单篇文档。strategyId 非空时强制使用该分块策略，
     * 为空时按文档长度和类型自动匹配。
     */
    public RagDtos.DocumentVectorizationResult vectorizeDocument(
            Long knowledgeBaseId, String documentId, Long strategyId) {
        if (knowledgeBaseId == null) return vectorizeDocument(documentId, strategyId);
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        assertKnowledgeBaseOwnsDocument(base, documentId);
        JsonNode hit = findSourceDocument(properties.resolveSourceIndex(), documentId);
        JsonNode source = hit.path("_source");
        int chunks = vectorizeUploadedDocument(base, model, documentId, source, strategyId);
        setDocumentExcluded(properties.resolveSourceIndex(), documentId, false);
        RagDtos.DocumentVectorizationResult result = new RagDtos.DocumentVectorizationResult();
        result.setDocumentId(documentId);
        result.setChunks(chunks);
        return result;
    }

    public RagDtos.DocumentVectorizationResult vectorizeDocument(String documentId) {
        return vectorizeDocument(documentId, null);
    }

    public RagDtos.DocumentVectorizationResult vectorizeDocument(String documentId, Long strategyId) {
        JsonNode hit = findSourceDocument(documentId);
        JsonNode source = hit.path("_source");
        List<ObjectNode> operations = createDocumentVectorOperations(documentId, source, strategyId);
        if (operations.isEmpty()) {
            throw new BizException("文档没有可向量化的标题或正文内容");
        }
        for (int i = 0; i < operations.size(); i += 200) {
            bulkOperations(operations.subList(i, Math.min(i + 200, operations.size())));
        }
        deleteDocumentVectorsExcept(documentId, chunkIds(operations));
        setDocumentExcluded(documentId, false);

        RagDtos.DocumentVectorizationResult result = new RagDtos.DocumentVectorizationResult();
        result.setDocumentId(documentId);
        result.setChunks(operations.size() / 2);
        return result;
    }

    public void excludeKnowledgeBaseDocument(Long knowledgeBaseId, String documentId) {
        if (knowledgeBaseId == null) {
            excludeKnowledgeBaseDocument(documentId);
            return;
        }
        AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
        if (base == null) throw new BizException("知识库不存在");
        assertKnowledgeBaseOwnsDocument(base, documentId);
        deleteDocumentVectorsExcept(
                resolveKnowledgeVectorIndex(base), documentId, List.of(), base.getId());
        setDocumentExcluded(properties.resolveSourceIndex(), documentId, true);
    }

    public void excludeKnowledgeBaseDocument(String documentId) {
        findSourceDocument(documentId);
        deleteDocumentVectorsExcept(documentId, List.of());
        setDocumentExcluded(documentId, true);
    }

    private List<ObjectNode> createDocumentVectorOperations(String documentId, JsonNode source) {
        return createDocumentVectorOperations(documentId, source, null);
    }

    private List<ObjectNode> createDocumentVectorOperations(
            String documentId, JsonNode source, Long strategyId) {
        RagProperties.Rag rag = properties.getRag();
        AiRagVectorModel chunkModel = vectorModelFromProperties(rag);
        String title = source.path("title").asText("");
        String content = source.path("content").asText("");
        String text = documentText(title, content);
        ChunkingResult chunking = splitText(text, documentTypes(source),
                chunkStrategyService.all(), chunkModel, strategyId);
        List<String> chunks = chunking.chunks();
        List<ObjectNode> operations = new ArrayList<>(chunks.size() * 2);
        for (int start = 0; start < chunks.size(); start += EMBEDDING_BATCH_SIZE) {
            List<String> batch = chunks.subList(start,
                    Math.min(start + EMBEDDING_BATCH_SIZE, chunks.size()));
            List<List<Double>> embeddings = createEmbeddings(batch);
            for (int i = 0; i < batch.size(); i++) {
                String chunkId = documentId + ":" + (start + i);
                ObjectNode action = objectMapper.createObjectNode();
                action.set("index", objectMapper.createObjectNode()
                        .put("_index", properties.resolveVectorIndex())
                        .put("_id", knowledgeBaseChunkDocumentId(null, chunkId)));
                operations.add(action);

                ObjectNode row = objectMapper.createObjectNode();
                row.put("doc_id", documentId);
                row.put("chunk_id", chunkId);
                row.put("title", title);
                row.put("heading", chunking.headings().get(start + i));
                row.put("content", batch.get(i));
                row.put("parent_text", chunking.parentTexts().get(start + i));
                row.put("url", source.path("url").asText(""));
                row.put("spiderName", source.path("spiderName").asText(""));
                row.put("embedding_model", properties.getRag().getEmbeddingModel());
                row.put("chunk_strategy_id", chunking.strategy().getId());
                row.put("chunk_strategy_name", chunking.strategy().getName());
                if (source.path("spiderId").isNumber()) {
                    row.put("spiderId", source.path("spiderId").asLong());
                }
                ArrayNode vector = row.putArray(properties.resolveVectorField());
                embeddings.get(i).forEach(vector::add);
                operations.add(row);
            }
        }
        return operations;
    }

    private List<String> chunkIds(List<ObjectNode> operations) {
        List<String> chunkIds = new ArrayList<>(operations.size() / 2);
        for (int i = 1; i < operations.size(); i += 2) {
            chunkIds.add(operations.get(i).path("chunk_id").asText());
        }
        return chunkIds;
    }

    private void deleteDocumentVectorsExcept(String documentId, List<String> chunkIds) {
        deleteDocumentVectorsExcept(properties.resolveVectorIndex(), documentId, chunkIds, null);
    }

    /** 向量分块文档 _id 按知识库命名，避免同一向量索引下不同知识库互相覆盖分块 */
    private static String knowledgeBaseChunkDocumentId(Long knowledgeBaseId, String chunkId) {
        return (knowledgeBaseId == null ? "global:" : "kb" + knowledgeBaseId + ":") + chunkId;
    }

    private String resolveKnowledgeVectorIndex(AiKnowledgeBase base) {
        AiRagVectorModel model = vectorModelMapper.selectById(base.getVectorModelId());
        if (model == null) throw new BizException("知识库向量模型不存在");
        return resolveKnowledgeVectorIndex(model);
    }

    private String resolveKnowledgeVectorIndex(AiRagVectorModel model) {
        if (model == null) throw new BizException("知识库向量模型不存在");
        return properties.resolveVectorIndex(model.getEmbeddingModel());
    }

    private String resolveKnowledgeVectorIndexes(List<AiKnowledgeBase> knowledgeBases) {
        if (knowledgeBases == null || knowledgeBases.isEmpty()) {
            return properties.resolveVectorIndex();
        }
        return String.join(",", knowledgeBases.stream()
                .map(this::resolveKnowledgeVectorIndex)
                .distinct()
                .toList());
    }

    private void deleteKnowledgeVectors(String vectorIndex, Long knowledgeBaseId) {
        ObjectNode body = objectMapper.createObjectNode()
                .set("query", objectMapper.createObjectNode()
                        .set("term", objectMapper.createObjectNode()
                                .put("knowledgeBaseId", knowledgeBaseId)));
        try {
            HttpResponse<String> response = elasticsearchRequest(
                    "POST",
                    "/" + vectorIndex + "/_delete_by_query?refresh=true&conflicts=proceed",
                    toJson(body));
            if (response.statusCode() >= 300 && response.statusCode() != 404) {
                throw new IllegalStateException("删除知识库旧向量数据失败: " + response.statusCode()
                        + " " + response.body());
            }
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("删除知识库旧向量数据失败: " + e.getMessage(), e);
        }
    }

    private void deleteDocumentVectorsExcept(
            String vectorIndex, String documentId, List<String> chunkIds, Long knowledgeBaseId) {
        ObjectNode bool = objectMapper.createObjectNode();
        appendTo(bool, "filter").add(objectMapper.createObjectNode()
                .set("term", objectMapper.createObjectNode().put("doc_id", documentId)));
        if (knowledgeBaseId != null) {
            appendTo(bool, "filter").add(knowledgeBaseOwnerQuery(knowledgeBaseId));
        } else {
            appendTo(bool, "must_not").add(knowledgeBaseDocumentExistsQuery());
        }
        if (!chunkIds.isEmpty()) {
            appendTo(bool, "must_not").add(objectMapper.createObjectNode()
                    .set("terms", objectMapper.createObjectNode()
                            .set("chunk_id", objectMapper.valueToTree(chunkIds))));
        }
        ObjectNode body = objectMapper.createObjectNode()
                .set("query", objectMapper.createObjectNode().set("bool", bool));
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + vectorIndex
                            + "/_delete_by_query?refresh=true&conflicts=proceed",
                    toJson(body));
            if (response.statusCode() >= 300 && response.statusCode() != 404) {
                throw new IllegalStateException("清理文档向量失败: " + response.statusCode()
                        + " " + response.body());
            }
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("清理文档向量失败: " + e.getMessage(), e);
        }
    }

    private void setDocumentExcluded(String documentId, boolean excluded) {
        setDocumentExcluded(properties.resolveSourceIndex(), documentId, excluded);
    }

    private void setDocumentExcluded(
            String sourceIndex, String documentId, boolean excluded) {
        LambdaQueryWrapper<AiRagExcludedDocument> query = new LambdaQueryWrapper<AiRagExcludedDocument>()
                .eq(AiRagExcludedDocument::getSourceIndex, sourceIndex)
                .eq(AiRagExcludedDocument::getDocumentId, documentId);
        if (excluded) {
            if (excludedDocumentMapper.selectCount(query) > 0) return;
            AiRagExcludedDocument record = new AiRagExcludedDocument();
            record.setSourceIndex(sourceIndex);
            record.setDocumentId(documentId);
            record.setCreateTime(LocalDateTime.now());
            try {
                if (excludedDocumentMapper.insert(record) != 1) {
                    throw new IllegalStateException("保存知识库排除状态失败");
                }
            } catch (DuplicateKeyException ignored) {
                if (!isDocumentExcluded(documentId)) {
                    throw new IllegalStateException("保存知识库排除状态失败");
                }
            }
        } else {
            excludedDocumentMapper.delete(query);
        }
    }

    private boolean isDocumentExcluded(String documentId) {
        return excludedDocumentMapper.selectCount(new LambdaQueryWrapper<AiRagExcludedDocument>()
                .eq(AiRagExcludedDocument::getSourceIndex, properties.resolveSourceIndex())
                .eq(AiRagExcludedDocument::getDocumentId, documentId)) > 0;
    }

    private List<String> getExcludedDocumentIds() {
        return getExcludedDocumentIds(properties.resolveSourceIndex());
    }

    private List<String> getExcludedDocumentIds(String sourceIndex) {
        return excludedDocumentMapper.selectList(new LambdaQueryWrapper<AiRagExcludedDocument>()
                        .eq(AiRagExcludedDocument::getSourceIndex, sourceIndex)
                        .select(AiRagExcludedDocument::getDocumentId))
                .stream().map(AiRagExcludedDocument::getDocumentId).toList();
    }

    private JsonNode findSourceDocument(String documentId) {
        return findSourceDocument(properties.resolveSourceIndex(), documentId);
    }

    private JsonNode findSourceDocument(String sourceIndex, String documentId) {
        return findSourceDocument(sourceIndex, documentId, new String[0]);
    }

    private JsonNode findSourceDocument(String sourceIndex, String documentId, String... sourceFields) {
        if (documentId == null || documentId.isBlank()) {
            throw new BizException("文档 ID 不能为空");
        }
        String encodedDocumentId = URLEncoder.encode(documentId, StandardCharsets.UTF_8)
                .replace("+", "%20");
        String path = "/" + sourceIndex + "/_doc/" + encodedDocumentId;
        if (sourceFields.length > 0) {
            path += "?_source_includes=" + String.join(",", sourceFields);
        }
        try {
            HttpResponse<String> response = elasticsearchRequest("GET", path, null);
            if (response.statusCode() == 404) {
                throw new BizException("爬虫源文档不存在或已被移除");
            }
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取爬虫源文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode hit = objectMapper.readTree(response.body());
            if (!hit.path("found").asBoolean(false)) {
                throw new BizException("爬虫源文档不存在或已被移除");
            }
            return hit;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            if (e instanceof BizException business) throw business;
            throw new IllegalStateException("读取爬虫源文档失败: " + e.getMessage(), e);
        }
    }

    private long countDocuments(String index, ObjectNode query) {
        ObjectNode body = objectMapper.createObjectNode().set("query", query);
        try {
            HttpResponse<String> response = elasticsearchRequest("POST", "/" + index + "/_count", toJson(body));
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("统计知识库文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            return objectMapper.readTree(response.body()).path("count").asLong();
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("统计知识库文档失败: " + e.getMessage(), e);
        }
    }

    private long countVectorDocuments(String index) {
        return countVectorDocuments(index, null);
    }

    private long countVectorDocuments(String index, Long knowledgeBaseId) {
        ObjectNode query = knowledgeBaseId == null
                ? matchAllQuery()
                : objectMapper.createObjectNode().set("term",
                        objectMapper.createObjectNode().put("knowledgeBaseId", knowledgeBaseId));
        ObjectNode body = objectMapper.createObjectNode().set("query", query);
        try {
            HttpResponse<String> response = elasticsearchRequest("POST", "/" + index + "/_count", toJson(body));
            if (response.statusCode() == 404) return 0;
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("统计知识库向量文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            return objectMapper.readTree(response.body()).path("count").asLong();
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("统计知识库向量文档失败: " + e.getMessage(), e);
        }
    }

    private ObjectNode sourceDocumentQuery(
            String keyword, boolean includeExcluded, List<String> excludedIds,
            AiKnowledgeBase base) {
        ObjectNode bool = objectMapper.createObjectNode();
        applyKnowledgeBaseScope(bool, base);
        if (keyword != null && !keyword.isBlank()) {
            ObjectNode multiMatch = objectMapper.createObjectNode().put("query", keyword.trim());
            multiMatch.putArray("fields").add("title^3").add("content").add("url").add("spiderName");
            appendTo(bool, "must").add(objectMapper.createObjectNode()
                    .set("multi_match", multiMatch));
        }
        if (!includeExcluded && !excludedIds.isEmpty()) {
            appendTo(bool, "must_not").add(excludedDocumentIdsQuery(excludedIds));
        }
        return bool.isEmpty() ? matchAllQuery()
                : objectMapper.createObjectNode().set("bool", bool);
    }

    private ObjectNode knowledgeBaseOwnerQuery(Long knowledgeBaseId) {
        return objectMapper.createObjectNode().set("term",
                objectMapper.createObjectNode().put("knowledgeBaseId", knowledgeBaseId));
    }

    /**
     * 向量分块按写入知识库归属：无论 UPLOAD 还是 ES_INDEX 类型，
     * 分块都带写入时的 knowledgeBaseId，只允许看到本知识库的分块。
     */
    private boolean belongsToKnowledgeBaseVectorChunk(AiKnowledgeBase base, JsonNode source) {
        JsonNode ownerId = source.path("knowledgeBaseId");
        return ownerId.isNumber() && ownerId.asLong() == base.getId();
    }

    /**
     * 向 bool 查询的子句数组追加条件。
     *
     * <p>Jackson 的 {@code putArray(name)} 会覆盖同名字段，重复调用会静默丢掉先前的条件，
     * 导致查询范围被放大（例如向量状态统计退化为整个知识库、删除向量时误删其他文档），
     * 因此所有组合查询统一通过本方法追加。
     */
    private static ArrayNode appendTo(ObjectNode bool, String key) {
        JsonNode existing = bool.get(key);
        return existing instanceof ArrayNode array ? array : bool.putArray(key);
    }

    private void applyKnowledgeBaseVectorScope(ObjectNode bool, AiKnowledgeBase base) {
        appendTo(bool, "filter").add(knowledgeBaseOwnerQuery(base.getId()));
    }

    /**
     * 知识库与源文档一对一可见：UPLOAD 类型仅可见本知识库上传的文档；
     * ES_INDEX 类型仅可见未归属任何知识库的源文档，其他知识库上传的文档不可见；
     * 限定了爬虫的 ES_INDEX 知识库只可见所选爬虫抓取的文档。
     */
    private void applyKnowledgeBaseScope(ObjectNode bool, AiKnowledgeBase base) {
        if (base == null) return;
        if ("UPLOAD".equalsIgnoreCase(base.getSourceType())) {
            appendTo(bool, "filter").add(knowledgeBaseOwnerQuery(base.getId()));
        } else {
            appendTo(bool, "must_not").add(knowledgeBaseDocumentExistsQuery());
            appendSpiderScopeFilter(bool, base);
        }
    }

    /**
     * ES 来源知识库限定了爬虫时追加 spiderId 过滤；未选定时收录全部爬虫的文档。
     */
    private void appendSpiderScopeFilter(ObjectNode bool, AiKnowledgeBase base) {
        List<Long> spiderIds = base.getSpiderIds();
        if (spiderIds == null || spiderIds.isEmpty()) return;
        appendTo(bool, "filter").add(spiderIdsTermsQuery(spiderIds));
    }

    private ObjectNode spiderIdsTermsQuery(List<Long> spiderIds) {
        return objectMapper.createObjectNode().set("terms",
                objectMapper.createObjectNode()
                        .set("spiderId", objectMapper.valueToTree(spiderIds)));
    }

    /** 校验源文档在该知识库的可见范围内，防止跨知识库读取或操作其他知识库的文档 */
    private void assertKnowledgeBaseOwnsDocument(AiKnowledgeBase base, String documentId) {
        JsonNode hit = findSourceDocument(properties.resolveSourceIndex(), documentId,
                "knowledgeBaseId", "spiderId");
        JsonNode source = hit.path("_source");
        JsonNode ownerId = source.path("knowledgeBaseId");
        boolean visible;
        if ("UPLOAD".equalsIgnoreCase(base.getSourceType())) {
            visible = ownerId.isNumber() && ownerId.asLong() == base.getId();
        } else {
            visible = !ownerId.isNumber();
            // 限定了爬虫的知识库：文档必须来自所选爬虫之一
            if (visible) {
                List<Long> spiderIds = base.getSpiderIds();
                if (spiderIds != null && !spiderIds.isEmpty()) {
                    JsonNode spiderId = source.path("spiderId");
                    visible = spiderId.isNumber()
                            && spiderIds.contains(spiderId.asLong());
                }
            }
        }
        if (!visible) {
            throw new BizException("该文档不属于当前知识库");
        }
    }

    /** 知识库文档向量分块查询：指定知识库时只返回该知识库写入的分块 */
    private ObjectNode knowledgeBaseDocumentChunkQuery(Long knowledgeBaseId, String documentId) {
        ObjectNode bool = objectMapper.createObjectNode();
        appendTo(bool, "filter").add(objectMapper.createObjectNode()
                .set("term", objectMapper.createObjectNode().put("doc_id", documentId)));
        if (knowledgeBaseId != null) {
            AiKnowledgeBase base = knowledgeBaseMapper.selectById(knowledgeBaseId);
            if (base == null) throw new BizException("知识库不存在");
            applyKnowledgeBaseVectorScope(bool, base);
        }
        return objectMapper.createObjectNode().set("bool", bool);
    }

    /** 归属知识库的上传文档都带 knowledgeBaseId 字段，用于在批量重建时排除其他知识库的文档 */
    private ObjectNode knowledgeBaseDocumentExistsQuery() {
        return objectMapper.createObjectNode().set("exists",
                objectMapper.createObjectNode().put("field", "knowledgeBaseId"));
    }

    private ObjectNode excludedDocumentIdsQuery(List<String> excludedIds) {
        return objectMapper.createObjectNode().set("terms",
                objectMapper.createObjectNode().set("_id", objectMapper.valueToTree(excludedIds)));
    }

    private ObjectNode matchAllQuery() {
        return objectMapper.createObjectNode().set("match_all", objectMapper.createObjectNode());
    }

    private static String snippet(String content, int maxLength) {
        String normalized = content.replaceAll("\\s+", " ").trim();
        return normalized.length() <= maxLength
                ? normalized : normalized.substring(0, maxLength) + "…";
    }

    public RagDtos.QueryResponse query(RagDtos.QueryRequest request) {
        return query(request, isLoggedIn(), List.of(), null, null);
    }

    public List<String> generateSuggestedQuestions(
            AiAssistantDtos.Response assistant, Long chatModelId) {
        RagProperties.Rag rag = properties.getRag().copy();
        if (chatModelId != null) {
            AiRagChatModel chatModel = chatModelMapper.selectById(chatModelId);
            if (chatModel == null) throw new BizException("聊天模型不存在");
            rag.setChatProvider(chatModel.getChatProvider());
            rag.setChatBaseUrl(chatModel.getChatBaseUrl());
            rag.setApiKey(chatModel.getApiKey());
            rag.setChatModel(chatModel.getChatModel());
            rag.setContextLength(chatModel.getContextLength() == null ? 8192 : chatModel.getContextLength());
        }

        ObjectNode profile = objectMapper.createObjectNode();
        if (assistant != null) {
            profile.put("name", assistant.getName());
            profile.put("description", assistant.getDescription());
            profile.put("welcomeMessage", assistant.getWelcomeMessage());
            profile.put("systemPrompt", assistant.getEffectiveSystemPrompt());
            ArrayNode knowledgeBases = profile.putArray("knowledgeBases");
            if (assistant.getKnowledgeBaseNames() != null) {
                assistant.getKnowledgeBaseNames().forEach(knowledgeBases::add);
            }
            ArrayNode knowledgeSamples = profile.putArray("knowledgeBaseSamples");
            if (assistant.getKnowledgeBaseIds() != null) {
                for (Long knowledgeBaseId : assistant.getKnowledgeBaseIds().stream().limit(5).toList()) {
                    try {
                        List<KnowledgeBaseDtos.Document> documents =
                                sampleRandomKnowledgeBaseDocuments(knowledgeBaseId, 5);
                        ObjectNode sample = knowledgeSamples.addObject()
                                .put("knowledgeBaseId", knowledgeBaseId);
                        ArrayNode documentSamples = sample.putArray("documents");
                        for (KnowledgeBaseDtos.Document document : documents) {
                            documentSamples.addObject()
                                    .put("title", document.getTitle())
                                    .put("snippet", document.getSnippet());
                        }
                    } catch (RuntimeException e) {
                        log.warn("读取推荐问题知识库样本失败: assistantId={}, knowledgeBaseId={}",
                                assistant.getId(), knowledgeBaseId, e);
                    }
                }
            }
        }

        try {
            int variationSeed = ThreadLocalRandom.current().nextInt(100000);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            messages.addObject()
                    .put("role", "system")
                    .put("content", "根据用户提供的智能体和知识库信息，生成 3 个适合用户点击提问的简短中文问题。"
                            + "问题应具体、彼此不同，并贴合智能体用途。"
                            + "结合本次随机种子自由联想，避免每次都生成最明显、最套路化的问题。"
                            + "只输出合法 JSON 数组，数组元素为字符串；不要输出 Markdown 或解释。");
            messages.addObject()
                    .put("role", "user")
                    .put("content", "本次随机种子：" + variationSeed + "\n智能体信息：\n" + profile);
            if ("ollama".equalsIgnoreCase(rag.getChatProvider())) {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength())
                        .put("num_predict", 500)
                        .put("temperature", 1.0);
            } else {
                body.put("temperature", 1.0);
                body.put("max_tokens", 500);
            }

            String path = "ollama".equalsIgnoreCase(rag.getChatProvider())
                    ? "/api/chat"
                    : "/chat/completions";
            HttpResponse<String> response = openAiRequest(path, body, rag);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("聊天模型返回错误状态: " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
            JsonNode contentNode = ollama
                    ? root.path("message").path("content")
                    : root.path("choices").path(0).path("message").path("content");
            String content = readChatContent(contentNode);
            String json = content.trim();
            int arrayStart = json.indexOf('[');
            int arrayEnd = json.lastIndexOf(']');
            if (arrayStart >= 0 && arrayEnd > arrayStart) {
                json = json.substring(arrayStart, arrayEnd + 1);
            } else {
                json = json.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "").trim();
            }
            List<String> result = new ArrayList<>();
            if (json.startsWith("[") || json.startsWith("{")) {
                try {
                    JsonNode generated = objectMapper.readTree(json);
                    JsonNode questions = generated.isArray()
                            ? generated
                            : firstArray(generated, "questions", "suggested_questions", "suggestions", "items");
                    if (questions.isArray()) {
                        for (JsonNode question : questions) {
                            String value = question.isTextual()
                                    ? question.asText()
                                    : firstSuggestedText(question, "question", "text", "content");
                            addSuggestedQuestion(result, value);
                            if (result.size() == 3) break;
                        }
                    }
                } catch (Exception parseException) {
                    log.warn("解析聊天模型推荐问题JSON失败，尝试提取已生成的完整问题: assistantId={}, model={}",
                            assistant == null ? null : assistant.getId(),
                            safeLogValue(rag.getChatModel(), 128));
                    extractCompleteJsonStrings(json, result);
                }
            }
            if (result.isEmpty()) {
                for (String line : content.split("\\R")) {
                    String trimmedLine = line.trim();
                    boolean listItem = trimmedLine.matches("^(?:[-*•]\\s*|\\d+[.)、．]\\s*).+");
                    String value = trimmedLine
                            .replaceFirst("^(?:[-*•]\\s*|\\d+[.)、．]\\s*)", "")
                            .replaceAll("^[\"'“”‘’]+|[\"'“”‘’]+$", "")
                            .trim();
                    if (listItem || value.contains("?") || value.contains("？")) {
                        addSuggestedQuestion(result, value);
                        if (result.size() == 3) break;
                    }
                }
            }
            if (result.isEmpty()) {
                log.warn("聊天模型未返回有效推荐问题: assistantId={}, model={}",
                        assistant == null ? null : assistant.getId(), safeLogValue(rag.getChatModel(), 128));
                return List.of();
            }
            return result;
        } catch (Exception e) {
            log.warn("生成聊天默认问题失败: assistantId={}, model={}",
                    assistant == null ? null : assistant.getId(), safeLogValue(rag.getChatModel(), 128), e);
            throw new IllegalStateException("生成默认问题失败，请稍后重试", e);
        }
    }

    /**
     * 音乐辅助 token 预算钳制：不超过「配置的上下文长度 - 1024 预留」，避免 prompt+预算
     * 超出模型上下文导致 API 报错；预算本身边际放大，给推理模型留出思考空间
     * （思考 token 同样计入 max_tokens/num_predict，预算过小会思考耗满导致 content 为空或输出截断）。
     */
    private static int assistMaxTokens(RagProperties.Rag rag, int desired) {
        int context = rag.getContextLength() > 0 ? rag.getContextLength() : 8192;
        return Math.min(desired, Math.max(512, context - 1024));
    }

    /**
     * AI 辅助生成音乐文本（歌词 / 风格描述 / 名称）：复用 RAG 聊天模型配置，
     * 结合表单已有上下文（名称/描述/歌词）生成目标字段内容，供音乐生成表单使用。
     */
    public String generateMusicAssistText(String type, String name, String style, String prompt, String lyrics, Long chatModelId) {
        String task = type == null ? "" : type.trim().toLowerCase();
        RagProperties.Rag rag = assistRagConfig(chatModelId);
        String systemPrompt;
        String taskHint;
        int maxTokens;
        switch (task) {
            case "lyrics" -> {
                if (assistHasText(lyrics)) {
                    // 歌词已有内容：文字保持不变，只改编编排（段落结构/行序/重复/断句），不创作新词
                    systemPrompt = "你是一位专业的中文歌词编排助手。用户已提供完整的歌词内容："
                            + "保持全部歌词文字（字词、句子的内容）不变，不新增、不删除、不改写任何词句；"
                            + "只调整编排：用 [前奏]、[主歌]、[副歌]、[Bridge]、[尾奏] 等段落标记组织结构，"
                            + "按风格描述隐含的情绪与节奏调整行序、重复与断句；"
                            + "只输出改编编排后的歌词正文，不要输出任何解释、标题或 Markdown 标记。";
                    taskHint = "以下歌词已有内容：保持文字不变，只改编编排（段落结构、行序、重复、断句）后输出。";
                } else {
                    systemPrompt = "你是一位专业的中文歌词创作助手。请根据用户提供的音乐风格、音乐风格描述和歌曲名称创作歌词。"
                            + "要求：用 [前奏]、[主歌]、[副歌]、[Bridge]、[尾奏] 等段落标记组织结构；"
                            + "歌词贴合风格描述的情绪与意境，语言优美、有画面感；"
                            + "只输出歌词正文，不要输出任何解释、标题或 Markdown 标记。";
                    taskHint = "请据此创作一首完整的歌词。";
                }
                maxTokens = musicProperties.getMusicAssistLyricsTokens();
            }
            case "description" -> {
                systemPrompt = "你是一位音乐风格描述专家，为 AI 音乐生成模型撰写详细的音乐风格提示词。"
                        + "若用户指定了音乐风格，描述须以该风格为核心展开；"
                        + "要求：涵盖曲风/流派、情绪氛围、主要乐器、节奏速度、人声类型等要素；"
                        + "描述具体、专业、富有画面感，风格术语可中英混合；"
                        + "除详细描述外，另起一行以「Suno格式描述：」开头，附一段 Suno 风格标签"
                        + "（英文、逗号分隔，按曲风/情绪/乐器/人声/节奏速度排列，例如："
                        + "pop, melancholic, piano, female vocals, 90 BPM）；"
                        + "只输出风格描述文本（含上述 Suno 格式描述），不要输出解释或 Markdown 标记。";
                taskHint = "请据此生成一段用于 AI 音乐生成的风格描述，并附带 Suno 格式描述。";
                maxTokens = musicProperties.getMusicAssistDescriptionTokens();
            }
            case "name" -> {
                systemPrompt = "你是一位歌曲命名助手。请根据用户提供的音乐风格、音乐风格描述和歌词，"
                        + "为歌曲起一个简洁、贴切、有意境的中文名称（不超过 20 字）。"
                        + "只输出名称本身，不要引号、书名号或任何解释。";
                taskHint = "请为这首歌起一个名称。";
                maxTokens = musicProperties.getMusicAssistNameTokens();
            }
            default -> throw new BizException("不支持的生成类型: " + type);
        }

        StringBuilder user = new StringBuilder();
        if (assistHasText(style)) user.append("音乐风格：").append(style.trim()).append('\n');
        if (assistHasText(prompt)) user.append("音乐风格描述：").append(prompt.trim()).append('\n');
        if (assistHasText(name)) user.append("歌曲名称：").append(name.trim()).append('\n');
        if (assistHasText(lyrics)) user.append("歌词：\n").append(lyrics.trim()).append('\n');
        if (user.isEmpty()) user.append("（用户未提供更多信息，请自由创作）\n");
        user.append(taskHint);

        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", systemPrompt);
            messages.addObject().put("role", "user").put("content", user.toString());
            boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
            int tokens = assistMaxTokens(rag, maxTokens);
            if (ollama) {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength())
                        .put("num_predict", tokens).put("temperature", 0.9);
            } else {
                body.put("temperature", 0.9);
                body.put("max_tokens", tokens);
            }

            String path = ollama ? "/api/chat" : "/chat/completions";
            HttpResponse<String> response = openAiRequest(path, body, rag);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("聊天模型返回错误状态: " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode contentNode = ollama
                    ? root.path("message").path("content")
                    : root.path("choices").path(0).path("message").path("content");
            String content = readChatContent(contentNode);
            if (!assistHasText(content)) {
                // 不回退到 reasoning_content：那是模型的思考过程，直接返回会把思考内容带进表单
                logAssistEmptyContent("assist", root, rag);
                throw new BizException("AI 未生成有效内容，请重试");
            }
            return cleanAssistContent(content);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("AI 辅助生成音乐文本失败: type={}, model={}", task,
                    safeLogValue(properties.getRag().getChatModel(), 128), e);
            throw new BizException("AI 生成失败，请稍后重试");
        }
    }

    /**
     * AI 单独推荐时长：根据风格描述/歌词/名称等上下文推荐合适的歌曲时长（秒）。
     * 模型只输出整数；提取首个整数后按歌词区间钳制（仅 1 秒下限，时长不设上限）。
     */
    public Integer generateMusicDurationRecommend(String name, String prompt, String lyrics, Long chatModelId) {
        String systemPrompt = "你是一位音乐制作顾问，为 AI 音乐生成推荐合适的歌曲时长。"
                + "时长必须与歌词篇幅恰好匹配：短于歌词所需会压缩歌词，"
                + "长于歌词所需会让模型用重复段落填充、导致歌曲内容重复；"
                + "请根据歌词篇幅与风格节奏给出恰好匹配的时长，常规歌曲一般在 60-300 秒之间。"
                + "只输出一个整数（秒），不要输出单位、解释或 Markdown 标记。";

        StringBuilder user = new StringBuilder();
        if (assistHasText(prompt)) user.append("音乐风格描述：").append(prompt.trim()).append('\n');
        if (assistHasText(name)) user.append("歌曲名称：").append(name.trim()).append('\n');
        if (assistHasText(lyrics)) user.append("歌词：\n").append(lyrics.trim()).append('\n');
        if (user.isEmpty()) user.append("（用户未提供更多信息，请给出常规歌曲时长）\n");
        user.append("请推荐这首歌的时长（秒，整数）。");

        try {
            RagProperties.Rag rag = assistRagConfig(chatModelId);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", systemPrompt);
            messages.addObject().put("role", "user").put("content", user.toString());
            boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
            int tokens = assistMaxTokens(rag, musicProperties.getMusicAssistDurationTokens());
            if (ollama) {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength())
                        .put("num_predict", tokens).put("temperature", 0.7);
            } else {
                // 数值型输出用较低温度，减少多余文字；预算放宽到 1000：
                // 推理模型思考先耗 token，预算过小会思考耗满导致 content 为空（同 assist 历史问题）
                body.put("temperature", 0.7);
                body.put("max_tokens", tokens);
            }

            String path = ollama ? "/api/chat" : "/chat/completions";
            HttpResponse<String> response = openAiRequest(path, body, rag);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("聊天模型返回错误状态: " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode contentNode = ollama
                    ? root.path("message").path("content")
                    : root.path("choices").path(0).path("message").path("content");
            String content = readChatContent(contentNode);
            if (!assistHasText(content)) {
                // 不回退到 reasoning_content：那是模型的思考过程
                logAssistEmptyContent("assist-duration", root, rag);
                throw new BizException("AI 未返回内容，请重试");
            }
            String cleaned = cleanAssistContent(content);
            // 单位感知提取：优先「280秒」/「4分30秒」，避免歌词字数等前置数字被误当作时长
            Integer seconds = extractDurationSeconds(cleaned);
            if (seconds == null) {
                // 记录模型实际返回内容，便于定位无数字输出（如中文数字/答非所问）
                log.warn("AI 推荐时长返回内容未找到数字: model={}, content={}",
                        safeLogValue(rag.getChatModel(), 128), safeLogValue(cleaned, 200));
                throw new BizException("AI 未返回有效时长，请重试");
            }
            // 区间钳制：不低于完整演唱下限（防截断），不高于歌词自然时长上限（防重复填充）
            return MusicDurationEstimator.clampToLyricsRange(seconds, lyrics);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("AI 推荐音乐时长失败: model={}",
                    safeLogValue(properties.getRag().getChatModel(), 128), e);
            throw new BizException("AI 推荐时长失败，请稍后重试");
        }
    }

    /**
     * AI 一键生成：根据用户指定的音乐风格（可附补充描述），单次调用聊天模型同时产出
     * 歌曲名称、推荐时长、风格描述与歌词（保证风格一致），供音乐生成表单一次性填充。
     */
    public MusicAssistAllResponse generateMusicAssistAll(String name, String theme, String mood, String instrument, String style, String prompt, String lyrics, Long chatModelId) {
        return generateMusicAssistAll(name, theme, mood, instrument, style, prompt, lyrics, chatModelId, true);
    }

    /** 一键生成变体：withLyrics=false 本次不创作歌词（自动生成任务的预置歌词走 generateMusicAssistText 仅改编排，避免重复创作）。 */
    public MusicAssistAllResponse generateMusicAssistAll(String name, String theme, String mood, String instrument, String style, String prompt, String lyrics, Long chatModelId, boolean withLyrics) {
        if (!assistHasText(prompt) && !assistHasText(style) && !assistHasText(theme) && !assistHasText(mood)
                && !assistHasText(instrument)) {
            throw new BizException("请先选择音乐主题/情绪/乐器/风格或输入风格描述");
        }
        StringBuilder sys = new StringBuilder("你是一位音乐创作助手。根据用户指定的歌曲主题（若有）、情绪基调（若有）、主导乐器（若有）与音乐风格（可附补充描述），一次性创作一首完整的歌曲。"
                + "输出一个合法 JSON 对象，且仅输出该 JSON（不要 Markdown 代码围栏、不要任何解释），包含以下字段："
                + "name=简洁贴切的中文歌曲名称（不超过20字）；");
        sys.append(withLyrics
                ? "duration=歌曲推荐时长（秒，整数，60-300 之间，必须与本次歌词的篇幅恰好匹配："
                        + "过长会让歌曲内容重复填充，过短会压缩歌词）；"
                : "duration=歌曲推荐时长（秒，整数，60-300 之间）；");
        sys.append("description=详细的音乐风格描述（涵盖曲风/流派、情绪氛围、主要乐器、节奏速度、人声类型，"
                + "用于 AI 音乐生成，风格术语可中英混合；若用户指定了音乐风格，须以该风格为核心展开，"
                + "若指定了情绪，情绪氛围须与之一致；若指定了主导乐器，配器须以该乐器为核心；"
                + "并在末尾另起一行以「Suno格式描述：」开头，附一段 Suno 风格标签：英文、逗号分隔，"
                + "按曲风/情绪/乐器/人声/节奏速度排列，例如：pop, melancholic, piano, female vocals, 90 BPM）");
        sys.append(withLyrics
                ? "；lyrics=完整歌词（用 [前奏]、[主歌]、[副歌]、[Bridge]、[尾奏] 等段落标记，贴合主题、情绪与风格意境；"
                        + "若为纯音乐则返回空字符串）。"
                : "。");
        String systemPrompt = sys.toString();

        StringBuilder user = new StringBuilder();
        if (assistHasText(theme)) user.append("歌曲主题：").append(theme.trim()).append('\n');
        if (assistHasText(mood)) user.append("情绪基调：").append(mood.trim()).append('\n');
        if (assistHasText(style)) user.append("音乐风格：").append(style.trim()).append('\n');
        if (assistHasText(instrument)) user.append("主导乐器：").append(instrument.trim()).append('\n');
        if (assistHasText(prompt)) user.append("音乐风格描述：").append(prompt.trim()).append('\n');
        if (assistHasText(name)) user.append("歌曲名称参考：").append(name.trim()).append('\n');
        if (assistHasText(lyrics)) user.append("歌词参考：\n").append(lyrics.trim()).append('\n');
        user.append(withLyrics
                ? "请据此创作这首歌的名称、推荐时长、风格描述与歌词。"
                : "请据此创作这首歌的名称、推荐时长与风格描述（不要输出歌词字段）。");

        try {
            RagProperties.Rag rag = assistRagConfig(chatModelId);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", systemPrompt);
            messages.addObject().put("role", "user").put("content", user.toString());
            boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
            // 一键生成预算可在 RAG 配置调整（含推理模型思考预算），按上下文长度钳制
            int tokens = assistMaxTokens(rag, musicProperties.getMusicAssistAllTokens());
            if (ollama) {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength())
                        .put("num_predict", tokens).put("temperature", 0.9);
            } else {
                body.put("temperature", 0.9);
                body.put("max_tokens", tokens);
            }

            String path = ollama ? "/api/chat" : "/chat/completions";
            HttpResponse<String> response = openAiRequest(path, body, rag);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("聊天模型返回错误状态: " + response.statusCode());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode contentNode = ollama
                    ? root.path("message").path("content")
                    : root.path("choices").path(0).path("message").path("content");
            String content = readChatContent(contentNode);
            if (!assistHasText(content)) {
                // 不回退到 reasoning_content：那是模型的思考过程，直接返回会把思考内容带进表单
                logAssistEmptyContent("assist-all", root, rag);
                throw new BizException("AI 未生成有效内容，请重试");
            }
            MusicAssistAllResponse result = parseMusicAssistAll(content);
            // 区间钳制：不低于完整演唱下限（防截断），不高于歌词自然时长上限（防重复填充），以本次生成的歌词为准
            if (result.getDurationSec() != null) {
                result.setDurationSec(MusicDurationEstimator.clampToLyricsRange(result.getDurationSec(), result.getLyrics()));
            }
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("AI 一键生成音乐文本失败: model={}",
                    safeLogValue(properties.getRag().getChatModel(), 128), e);
            throw new BizException("AI 生成失败，请稍后重试");
        }
    }

    /** 解析一键生成返回的 JSON（容忍 Markdown 围栏与前后多余文本），映射为名称/推荐时长/描述/歌词。 */
    /** 一键生成宽松字段提取的正则（容忍 JSON 局部损坏：逐字段独立匹配，不依赖整体语法） */
    private static final Pattern ASSIST_NAME_FIELD =
            Pattern.compile("\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.DOTALL);
    private static final Pattern ASSIST_DESC_FIELD =
            Pattern.compile("\"(?:description|style_description|prompt)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.DOTALL);
    private static final Pattern ASSIST_LYRICS_FIELD =
            Pattern.compile("\"lyrics\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.DOTALL);
    private static final Pattern ASSIST_DURATION_FIELD =
            Pattern.compile("\"(?:duration|duration_sec|durationSec)\"\\s*:\\s*\"?(\\d{1,4})\"?");

    private MusicAssistAllResponse parseMusicAssistAll(String content) {
        String json = extractFirstJsonObject(cleanAssistContent(content));
        MusicAssistAllResponse result;
        try {
            JsonNode node = objectMapper.readTree(json);
            result = new MusicAssistAllResponse();
            result.setName(assistJsonText(node, "name"));
            result.setDurationSec(assistJsonDuration(node));
            result.setDescription(assistJsonText(node, "description", "style_description", "prompt"));
            result.setLyrics(assistJsonText(node, "lyrics"));
        } catch (Exception e) {
            // JSON 损坏（缺逗号/混入多余字符等）：先宽松逐字段提取，尽量挽救有效内容；日志记录头尾便于定位损坏点
            log.warn("解析 AI 一键生成 JSON 失败，尝试宽松提取: head={}, tail={}",
                    safeLogValue(json, 200), safeLogValue(tailOf(json, 200), 201), e);
            result = extractAssistAllFieldsLeniently(json);
        }
        if (result == null) {
            throw new BizException("AI 返回格式异常，请重试");
        }
        if (!assistHasText(result.getName()) && !assistHasText(result.getDescription())
                && !assistHasText(result.getLyrics())) {
            throw new BizException("AI 未生成有效内容，请重试");
        }
        return result;
    }

    /**
     * 从文本中提取第一个配平的 JSON 对象：自首个 '{' 起扫描，字符串感知的花括号配对
     * （字符串内的括号与转义引号不计数），兼容模型在 JSON 后追加解释文字、输出多个对象
     * 或文字中含 '}' 的情况。找不到配平收尾时退回首 '{' 至末 '}' 区间，交由解析环节报错。
     */
    static String extractFirstJsonObject(String text) {
        if (text == null) return "";
        int start = text.indexOf('{');
        if (start < 0) return text;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return text.substring(start, i + 1);
            }
        }
        int end = text.lastIndexOf('}');
        return end > start ? text.substring(start, end + 1) : text.substring(start);
    }

    /**
     * 宽松提取一键生成字段：JSON 整体语法损坏（如值后缺逗号、混入 stray 字符）时逐字段
     * 独立匹配名称/时长/描述/歌词；一个有效字段都提不出时返回 null。
     */
    static MusicAssistAllResponse extractAssistAllFieldsLeniently(String json) {
        if (json == null || json.isEmpty()) return null;
        MusicAssistAllResponse result = new MusicAssistAllResponse();
        result.setName(lenientJsonString(json, ASSIST_NAME_FIELD));
        result.setDescription(lenientJsonString(json, ASSIST_DESC_FIELD));
        result.setLyrics(lenientJsonString(json, ASSIST_LYRICS_FIELD));
        Matcher duration = ASSIST_DURATION_FIELD.matcher(json);
        if (duration.find()) {
            int seconds = Integer.parseInt(duration.group(1));
            result.setDurationSec(Math.max(seconds, 1));
        }
        if (!assistHasTextStatic(result.getName()) && !assistHasTextStatic(result.getDescription())
                && !assistHasTextStatic(result.getLyrics())) {
            return null;
        }
        return result;
    }

    /** 宽松提取 JSON 字符串字段并解码转义；未匹配到或非空白内容时返回 null */
    private static String lenientJsonString(String json, Pattern field) {
        Matcher m = field.matcher(json);
        if (!m.find()) return null;
        String value = unescapeJsonValue(m.group(1));
        return assistHasTextStatic(value) ? value : null;
    }

    /** 解码 JSON 字符串转义（引号/反斜杠/斜杠/b/f/n/r/t 及 Unicode 转义 uXXXX）；无法识别的转义按原样保留。注意：注释中不能直接书写反斜杠 u 转义序列，编译器会在词法分析前处理 */
    private static String unescapeJsonValue(String raw) {
        if (raw.indexOf('\\') < 0) return raw;
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\' || i == raw.length() - 1) {
                sb.append(c);
                continue;
            }
            char next = raw.charAt(++i);
            switch (next) {
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    if (i + 4 < raw.length()) {
                        try {
                            sb.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException e) {
                            sb.append('\\').append(next);
                        }
                    } else {
                        sb.append('\\').append(next);
                    }
                }
                default -> sb.append('\\').append(next);
            }
        }
        return sb.toString();
    }

    private static boolean assistHasTextStatic(String value) {
        return value != null && !value.isBlank();
    }

    /** 取文本末尾 N 个字符（前置省略号）：日志记录损坏 JSON 的尾部，便于定位 stray 字符出现的位置 */
    private static String tailOf(String text, int max) {
        if (text == null || text.length() <= max) return text;
        return "…" + text.substring(text.length() - max);
    }

    /**
     * 从 JSON 节点取推荐时长（秒）：兼容常见别名与「180秒」类带单位文本（提取首个整数）；
     * 缺失或非法返回 null，合法值仅保证 1 秒下限（时长不设上限）。
     */
    /**
     * 从文本提取时长秒数（单位感知）：优先带单位的数字——「4分30秒」→270、「280秒」→280；
     * 无单位时退回首个整数。避免误提无关的前置数字（如「歌词约560字，建议时长280秒」应取 280 而非 560）。
     * 未找到有效数字返回 null。
     */
    static Integer extractDurationSeconds(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher minutes = Pattern.compile("(\\d{1,4})\\s*分(?:钟)?\\s*(\\d{1,2})?\\s*秒?").matcher(text);
        if (minutes.find()) {
            int total = Integer.parseInt(minutes.group(1)) * 60;
            if (minutes.group(2) != null) total += Integer.parseInt(minutes.group(2));
            return total > 0 ? total : null;
        }
        Matcher seconds = Pattern.compile("(\\d{1,4})\\s*秒").matcher(text);
        if (seconds.find()) return Integer.parseInt(seconds.group(1));
        Matcher bare = Pattern.compile("\\d{1,4}").matcher(text);
        if (bare.find()) return Integer.parseInt(bare.group());
        return null;
    }

    private Integer assistJsonDuration(JsonNode node) {
        for (String field : new String[] { "duration", "duration_sec", "durationSec" }) {
            JsonNode value = node.get(field);
            if (value == null) continue;
            Integer seconds = null;
            if (value.isNumber()) {
                seconds = value.asInt();
            } else if (value.isTextual()) {
                // 单位感知提取：避免文本型时长里的无关前置数字被误取（如「歌词560字建议280秒」）
                seconds = extractDurationSeconds(value.asText());
            }
            if (seconds != null && seconds > 0) {
                return Math.max(seconds, 1);
            }
        }
        return null;
    }

    /** 从 JSON 节点取文本字段：兼容常见别名；缺失或空白返回 null。 */
    private String assistJsonText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (value.isTextual() && !value.asText().isBlank()) {
                return value.asText().trim();
            }
        }
        return null;
    }

    /**
     * 解析音乐辅助生成使用的聊天模型配置：指定 chatModelId 时用该模型，
     * 否则优先数据库默认聊天模型（与聊天功能一致），无默认模型时回退 yml。
     */
    private RagProperties.Rag assistRagConfig(Long chatModelId) {
        RagProperties.Rag rag = properties.getRag().copy();
        AiRagChatModel model = null;
        if (chatModelId != null) {
            model = chatModelMapper.selectById(chatModelId);
            if (model == null) throw new BizException("聊天模型不存在");
        } else {
            List<AiRagChatModel> defaultModels = chatModelMapper.selectList(
                    new LambdaQueryWrapper<AiRagChatModel>().eq(AiRagChatModel::getIsDefault, true));
            if (!defaultModels.isEmpty()) model = defaultModels.get(0);
        }
        if (model != null) {
            rag.setChatProvider(model.getChatProvider());
            rag.setChatBaseUrl(model.getChatBaseUrl());
            rag.setApiKey(model.getApiKey());
            rag.setChatModel(model.getChatModel());
            rag.setContextLength(model.getContextLength() == null ? 8192 : model.getContextLength());
        }
        return rag;
    }

    /** 清理 AI 生成文本：去除首尾空白与可能的 Markdown 代码围栏。 */
    private String cleanAssistContent(String content) {
        if (content == null) return "";
        String text = content.trim();
        text = text.replaceAll("^```(?:\\w+)?\\s*", "").replaceAll("\\s*```$", "").trim();
        return text;
    }

    /** 音乐辅助模型返回空正文时记录诊断信息：finish_reason 与是否带思考内容，便于定位推理模型把输出长度耗在思考上的情况。 */
    private void logAssistEmptyContent(String task, JsonNode root, RagProperties.Rag rag) {
        JsonNode choice = root.path("choices").path(0);
        boolean hasReasoning = choice.path("message").path("reasoning_content").isTextual()
                || root.path("message").path("thinking").isTextual();
        log.warn("AI 辅助生成音乐文本正文为空: task={}, model={}, finishReason={}, hasReasoning={}",
                task, safeLogValue(rag.getChatModel(), 128),
                safeLogValue(choice.path("finish_reason").asText(""), 32), hasReasoning);
    }

    private boolean assistHasText(String value) {
        return value != null && !value.isBlank();
    }

    private String readChatContent(JsonNode contentNode) {
        if (contentNode.isTextual()) return contentNode.asText();
        if (contentNode.isArray()) {
            StringBuilder content = new StringBuilder();
            for (JsonNode part : contentNode) {
                JsonNode text = part.isTextual() ? part : part.path("text");
                if (text.isTextual()) content.append(text.asText()).append('\n');
            }
            return content.toString();
        }
        return contentNode.path("text").asText("");
    }

    private JsonNode firstArray(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode value = node.path(fieldName);
            if (value.isArray()) return value;
        }
        return objectMapper.createArrayNode();
    }

    private String firstSuggestedText(JsonNode node, String... fieldNames) {
        for (String fieldName : fieldNames) {
            JsonNode value = node.path(fieldName);
            if (value.isTextual()) return value.asText();
        }
        return "";
    }

    private void extractCompleteJsonStrings(String json, List<String> result) {
        Matcher matcher = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"").matcher(json);
        while (matcher.find() && result.size() < 3) {
            try {
                JsonNode value = objectMapper.readTree(matcher.group());
                if (value.isTextual()) addSuggestedQuestion(result, value.asText());
            } catch (Exception ignored) {
                // Ignore incomplete or malformed JSON string fragments.
            }
        }
    }

    private void addSuggestedQuestion(List<String> questions, String candidate) {
        String question = candidate.trim();
        if (!question.isEmpty() && question.length() <= 200 && !questions.contains(question)) {
            questions.add(question);
        }
    }

    public RagDtos.QueryResponse queryForLoggedInUser(
            RagDtos.QueryRequest request, List<RagDtos.ChatHistoryMessage> history) {
        return query(request, true, history, null, null);
    }

    public RagDtos.QueryResponse queryForLoggedInUser(
            RagDtos.QueryRequest request, Consumer<String> tokenConsumer) {
        return query(request, true, List.of(), tokenConsumer, null);
    }

    public RagDtos.QueryResponse queryForLoggedInUser(
            RagDtos.QueryRequest request,
            List<RagDtos.ChatHistoryMessage> history,
            Consumer<String> tokenConsumer) {
        return query(request, true, history, tokenConsumer, null);
    }

    public RagDtos.QueryResponse queryForLoggedInUser(
            RagDtos.QueryRequest request,
            List<RagDtos.ChatHistoryMessage> history,
            Consumer<String> tokenConsumer,
            Consumer<String> reasoningConsumer) {
        return query(request, true, history, tokenConsumer, reasoningConsumer);
    }

    private RagDtos.QueryResponse query(
            RagDtos.QueryRequest request,
            boolean loggedIn,
            List<RagDtos.ChatHistoryMessage> history,
            Consumer<String> tokenConsumer,
            Consumer<String> reasoningConsumer) {
        if (request == null || request.getQuestion() == null
                || request.getQuestion().isBlank()) {
            throw new IllegalArgumentException("question不能为空");
        }
        RagProperties.Rag rag = properties.getRag();
        if (request.getChatModelId() != null) {
            AiRagChatModel chatModel = chatModelMapper.selectById(request.getChatModelId());
            if (chatModel == null) throw new BizException("聊天模型不存在");
            RagProperties.Rag selectedRag = rag.copy();
            selectedRag.setChatProvider(chatModel.getChatProvider());
            selectedRag.setChatBaseUrl(chatModel.getChatBaseUrl());
            selectedRag.setApiKey(chatModel.getApiKey());
            selectedRag.setChatModel(chatModel.getChatModel());
            selectedRag.setContextLength(chatModel.getContextLength() == null ? 8192 : chatModel.getContextLength());
            rag = selectedRag;
        }
        List<AiKnowledgeBase> knowledgeBases = new ArrayList<>();
        if (request.getKnowledgeBaseIds() != null) {
            for (Long knowledgeBaseId : request.getKnowledgeBaseIds()) {
                AiKnowledgeBase knowledgeBase = knowledgeBaseMapper.selectById(knowledgeBaseId);
                if (knowledgeBase != null) knowledgeBases.add(knowledgeBase);
            }
        } else if (request.getKnowledgeBaseId() != null) {
            AiKnowledgeBase knowledgeBase = knowledgeBaseMapper.selectById(request.getKnowledgeBaseId());
            if (knowledgeBase != null) knowledgeBases.add(knowledgeBase);
        }
        int topK = request.getTopK() == null
                ? rag.getTopK()
                : Math.max(1, Math.min(request.getTopK(), 20));
        // 单文档 chunk 上限：聊天窗口可按请求覆盖，缺省取 RAG 配置，范围与 topK 一致
        int maxChunksPerDocument = request.getMaxChunksPerDocument() == null
                ? Math.max(1, rag.getMaxChunksPerDocument())
                : Math.max(1, Math.min(request.getMaxChunksPerDocument(), 20));

        ObjectNode filter = null;
        if (!loggedIn) {
            List<Long> publicSpiderIds = spiderMapper.selectList(
                            new LambdaQueryWrapper<Spider>().eq(Spider::getIsPublic, 1))
                    .stream().map(Spider::getId).toList();
            if (publicSpiderIds.isEmpty()) {
                return emptyQueryResponse(rag, tokenConsumer, knowledgeBases);
            }
            if (request.getSpiderId() != null
                    && !publicSpiderIds.contains(request.getSpiderId())) {
                return emptyQueryResponse(rag, tokenConsumer, knowledgeBases);
            }
            ArrayNode publicValues = objectMapper.createArrayNode();
            publicSpiderIds.forEach(publicValues::add);
            filter = objectMapper.createObjectNode();
            filter.set("terms", objectMapper.createObjectNode().set("spiderId", publicValues));
        }
        if (request.getSpiderId() != null) {
            ObjectNode spiderFilter = objectMapper.createObjectNode();
            spiderFilter.putObject("term").put("spiderId", request.getSpiderId());
            filter = combineFilters(filter, spiderFilter);
        } else if (request.getSpiderGroup() != null && !request.getSpiderGroup().isBlank()) {
            List<Long> spiderIds = spiderMapper.selectList(
                            new LambdaQueryWrapper<Spider>()
                                    .eq(Spider::getGroup, request.getSpiderGroup()))
                    .stream().map(Spider::getId).toList();
            if (spiderIds.isEmpty()) {
                return emptyQueryResponse(rag, tokenConsumer, knowledgeBases);
            }
            ArrayNode values = objectMapper.createArrayNode();
            spiderIds.forEach(values::add);
            ObjectNode groupFilter = objectMapper.createObjectNode();
            groupFilter.set("terms", objectMapper.createObjectNode().set("spiderId", values));
            filter = combineFilters(filter, groupFilter);
        }

        List<AiKnowledgeBase> searchTargets = knowledgeBases.isEmpty()
                ? java.util.Collections.singletonList(null)
                : knowledgeBases;
        // 决策层：Query 意图识别 → 召回策略选择（是否混合检索/语义改写/精确召回）→ 动态 TopK
        // 聊天窗齿轮可按请求覆盖：retrievalIntent 直接指定意图，strategyAuto=false 退回固定混合召回，
        // recallRoutes 指定参与通道；指定意图时本次按该意图决策（同时启用决策层）
        QueryIntent forcedIntent = QueryIntent.fromCode(request.getRetrievalIntent());
        boolean adaptive = request.getStrategyAuto() == null
                ? retrievalStrategy.isEnabled() : request.getStrategyAuto();
        RetrievalPlan plan = QueryPlanner.plan(request.getQuestion(), retrievalStrategy, adaptive, forcedIntent)
                .restrictRoutes(RecallRoute.parseRoutes(request.getRecallRoutes()));
        RagDtos.RetrievalTrace trace = new RagDtos.RetrievalTrace();
        trace.setIntent(plan.intent().name());
        trace.setIntentLabel(plan.intent().getLabel());
        trace.setReason(plan.reason());
        trace.setRoutes(plan.routes().stream().map(RecallRoute::getCode).toList());
        Map<String, Double> routeWeights = new LinkedHashMap<>();
        plan.routes().forEach(route -> routeWeights.put(route.getCode(), plan.weightOf(route)));
        trace.setWeights(routeWeights);
        log.info("RAG 检索决策: question={}, decision={}",
                safeLogValue(request.getQuestion(), 128), plan.reason());
        // 寒暄与能力询问类问题按决策跳过检索，直接结合对话历史作答
        List<AiKnowledgeBase> kbTargets = plan.skipRetrieval()
                ? List.<AiKnowledgeBase>of() : searchTargets;
        // 列举/汇总类问题抬升单文档 chunk 上限，避免长文档只贡献一个章节导致列举不完整
        int effectiveMaxChunksPerDocument = Math.max(maxChunksPerDocument, plan.chunksPerDocumentFloor());
        trace.setMaxChunksPerDocument(effectiveMaxChunksPerDocument);

        // 多知识库召回并行执行（虚拟线程）：各知识库的模型查询、embedding、多路召回、融合与重排互不依赖，
        // 串行执行时延迟是各知识库之和，并行后接近最慢的一个。跨库共用的排序/门控/去重仍在上层串行执行。
        // 语义改写也在后台并行：各知识库检索任务需要改写结果时等待它完成，且只在真正参与检索时启动。
        final RagProperties.Rag searchRag = rag;
        final ObjectNode searchFilter = filter;
        List<RagDtos.SourceReference> sources = new ArrayList<>();
        Map<String, Double> bestDenseByDocument = new HashMap<>();
        int candidateCount = 0;
        int recallPoolSize = 0;
        boolean reranked = false;
        List<String> semanticQueries = List.of();
        if (!kbTargets.isEmpty()) {
            ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                CompletableFuture<List<String>> rewriteFuture = plan.uses(RecallRoute.SEMANTIC)
                        ? CompletableFuture.supplyAsync(
                                () -> rewriteQuestionForRecall(request.getQuestion(), history, searchRag),
                                virtualExecutor)
                        : CompletableFuture.completedFuture(List.of());
                List<CompletableFuture<KnowledgeBaseSearchResult>> kbFutures = new ArrayList<>();
                for (AiKnowledgeBase knowledgeBase : kbTargets) {
                    kbFutures.add(CompletableFuture.supplyAsync(
                            () -> searchKnowledgeBase(knowledgeBase, request, plan,
                                    retrievalStrategy, topK, effectiveMaxChunksPerDocument, searchFilter,
                                    rewriteFuture),
                            virtualExecutor));
                }
                for (CompletableFuture<KnowledgeBaseSearchResult> future : kbFutures) {
                    KnowledgeBaseSearchResult result = awaitKnowledgeBaseResult(future);
                    sources.addAll(result.sources());
                    result.bestDenseByDocument().forEach(
                            (id, score) -> bestDenseByDocument.merge(id, score, Math::max));
                    candidateCount += result.candidateCount();
                    reranked = reranked || result.reranked();
                    // 各知识库向量模型 topK 不同时召回池可能不同，轨迹记录实际用到的最大值
                    recallPoolSize = Math.max(recallPoolSize, result.recallPoolSize());
                }
                semanticQueries = rewriteFuture.join();
            } finally {
                virtualExecutor.close();
            }
        }
        trace.setSemanticQueries(semanticQueries);

        sources.sort(Comparator.comparingDouble(RagDtos.SourceReference::getScore).reversed());
        // 相关性门控：有重排分按 cross-encoder 分，否则按向量 cosine；低于阈值不进入上下文，
        // 全部被过滤时按“未检索到相关记录”回复，避免用不相关资料拼出无依据的答案
        Double requestedThreshold = request.getRelevanceThreshold();
        List<RagDtos.SourceReference> gated = applyRelevanceGate(
                sources, bestDenseByDocument, reranked, retrievalStrategy, requestedThreshold);
        double configuredThreshold =
                resolveRelevanceThreshold(requestedThreshold, reranked, retrievalStrategy);
        boolean gateActive = requestedThreshold != null || retrievalStrategy.isRelevanceGate();
        trace.setReranked(reranked);
        trace.setRelevanceThreshold(gateActive && configuredThreshold > 0
                ? configuredThreshold : null);
        trace.setDroppedByThreshold(sources.size() - gated.size());
        sources = gated;
        // 检索后去重：① 每文档最多保留 maxChunksPerDocument 条，避免单篇长文档的 chunk 挤占 topK 名额；
        // ② 字符 bigram Jaccard 相似度过滤高度相似的 chunk（overlap 会产生高度相似的相邻 chunk）
        Map<String, Integer> perDocCount = new HashMap<>();
        List<RagDtos.SourceReference> deduplicated = new ArrayList<>();
        for (RagDtos.SourceReference ref : sources) {
            int sameDoc = perDocCount.merge(ref.getId(), 1, Integer::sum);
            boolean nearDuplicate = deduplicated.stream()
                    .anyMatch(existing -> jaccardSimilarity(existing.getSnippet(), ref.getSnippet()) > 0.9);
            if (sameDoc > effectiveMaxChunksPerDocument || nearDuplicate) continue;
            deduplicated.add(ref);
        }
        if (deduplicated.size() > topK) deduplicated = new ArrayList<>(deduplicated.subList(0, topK));
        sources = deduplicated;

        if (!plan.skipRetrieval() && sources.isEmpty()) {
            trace.setCandidateCount(candidateCount);
            trace.setRecallPoolSize(recallPoolSize);
            return emptyQueryResponse(rag, tokenConsumer, knowledgeBases, trace);
        }

        // 最终上下文：按聊天模型上下文窗口预留对话历史与提示词开销，超预算的低排名分块不注入，
        // 同时用裁剪后的列表回填 sources，保证答案中的 [n] 编号与实际注入的资料一致
        int contextBudget = contextBudgetChars(rag, history, retrievalStrategy);
        List<RagDtos.SourceReference> contextSources = fitContextBudget(sources, contextBudget);
        String context = buildContext(contextSources);
        trace.setCandidateCount(candidateCount);
        trace.setRecallPoolSize(recallPoolSize);
        trace.setContextChunks(contextSources.size());
        trace.setContextChars(context.length());
        trace.setContextCharBudget(plan.skipRetrieval() ? null : contextBudget);
        sources = contextSources;

        StreamingChatResult streamingResult = tokenConsumer == null ? null
                : createStreamingChatAnswer(
                        request.getQuestion(), context, history, request.getSystemPrompt(),
                        tokenConsumer, reasoningConsumer, rag);
        String answer = streamingResult == null
                ? createChatAnswer(request.getQuestion(), context, history,
                        request.getSystemPrompt(), rag)
                : streamingResult.answer();
        RagDtos.QueryResponse response = new RagDtos.QueryResponse();
        response.setAnswer(answer);
        if (streamingResult != null) {
            response.setWaitDurationMs(streamingResult.waitDurationMs());
            response.setThinkingDurationMs(streamingResult.thinkingDurationMs());
            response.setGenerationDurationMs(streamingResult.generationDurationMs());
        }
        response.setSources(sources);
        response.setModel(rag.getChatModel());
        response.setVectorIndex(resolveKnowledgeVectorIndexes(knowledgeBases));
        response.setVectorField(properties.resolveVectorField());
        response.setRetrieval(trace);
        return response;
    }

    private List<JsonNode> fetchContentDocuments() throws IllegalStateException {
        return fetchContentDocuments(properties.resolveSourceIndex());
    }

    private List<JsonNode> fetchContentDocuments(String sourceIndex) throws IllegalStateException {
        return fetchContentDocuments(sourceIndex, null, false);
    }

    private List<JsonNode> fetchContentDocuments(String sourceIndex, Long ownerKnowledgeBaseId)
            throws IllegalStateException {
        return fetchContentDocuments(sourceIndex, ownerKnowledgeBaseId, false);
    }

    private List<JsonNode> fetchContentDocuments(String sourceIndex, Long ownerKnowledgeBaseId,
            boolean excludeKnowledgeBaseDocuments) throws IllegalStateException {
        return fetchContentDocuments(sourceIndex, ownerKnowledgeBaseId,
                excludeKnowledgeBaseDocuments, true);
    }

    private List<JsonNode> fetchContentDocuments(String sourceIndex, Long ownerKnowledgeBaseId,
            boolean excludeKnowledgeBaseDocuments, boolean includeSource)
            throws IllegalStateException {
        return fetchContentDocuments(sourceIndex, ownerKnowledgeBaseId,
                excludeKnowledgeBaseDocuments, includeSource, null);
    }

    /**
     * includeSource=false 时只取 _id（增量同步定位新文档，减少 scroll 传输量）；
     * spiderIds 非空时只取所选爬虫的文档（限定了爬虫的 ES 来源知识库）。
     */
    private List<JsonNode> fetchContentDocuments(String sourceIndex, Long ownerKnowledgeBaseId,
            boolean excludeKnowledgeBaseDocuments, boolean includeSource, List<Long> spiderIds)
            throws IllegalStateException {
        try {
            List<Long> scopedSpiderIds = spiderIds == null ? List.of() : spiderIds;
            ObjectNode body = objectMapper.createObjectNode();
            body.put("size", 1000);
            body.put("_source", includeSource);
            body.set("sort", objectMapper.createArrayNode().add("_doc"));
            List<String> excludedIds = getExcludedDocumentIds(sourceIndex);
            if (excludedIds.isEmpty() && ownerKnowledgeBaseId == null
                    && !excludeKnowledgeBaseDocuments && scopedSpiderIds.isEmpty()) {
                body.set("query", matchAllQuery());
            } else {
                ObjectNode activeQuery = objectMapper.createObjectNode();
                appendTo(activeQuery, "must").add(matchAllQuery());
                if (!excludedIds.isEmpty()) {
                    appendTo(activeQuery, "must_not").add(excludedDocumentIdsQuery(excludedIds));
                }
                if (ownerKnowledgeBaseId != null) {
                    appendTo(activeQuery, "filter").add(knowledgeBaseOwnerQuery(ownerKnowledgeBaseId));
                }
                if (excludeKnowledgeBaseDocuments) {
                    appendTo(activeQuery, "must_not").add(knowledgeBaseDocumentExistsQuery());
                }
                if (!scopedSpiderIds.isEmpty()) {
                    appendTo(activeQuery, "filter").add(spiderIdsTermsQuery(scopedSpiderIds));
                }
                body.set("query", objectMapper.createObjectNode().set("bool", activeQuery));
            }
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + sourceIndex + "/_search?scroll=1m", toJson(body));
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("读取 ES 源文档失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            List<JsonNode> documents = new ArrayList<>();
            root.path("hits").path("hits").forEach(documents::add);
            String scrollId = root.path("_scroll_id").asText("");
            while (!scrollId.isBlank()) {
                ObjectNode scrollBody = objectMapper.createObjectNode();
                scrollBody.put("scroll", "1m");
                scrollBody.put("scroll_id", scrollId);
                HttpResponse<String> next = elasticsearchRequest("POST",
                        "/_search/scroll", toJson(scrollBody));
                if (next.statusCode() >= 300) break;
                root = objectMapper.readTree(next.body());
                List<JsonNode> nextHits = new ArrayList<>();
                root.path("hits").path("hits").forEach(nextHits::add);
                if (nextHits.isEmpty()) break;
                documents.addAll(nextHits);
                scrollId = root.path("_scroll_id").asText("");
            }
            if (!scrollId.isBlank()) {
                ObjectNode clearBody = objectMapper.createObjectNode();
                clearBody.putArray("scroll_id").add(scrollId);
                elasticsearchRequest("DELETE", "/_search/scroll", toJson(clearBody));
            }
            return documents;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("读取 ES 源文档失败: " + e.getMessage(), e);
        }
    }

    /** 按 _id 批量拉取源文档全文（mget，每批 500），返回结构与 search hit 一致 */
    private List<JsonNode> fetchSourceDocumentsByIds(String sourceIndex, List<String> ids) {
        if (ids.isEmpty()) return List.of();
        List<JsonNode> documents = new ArrayList<>();
        for (int start = 0; start < ids.size(); start += 500) {
            List<String> batch = ids.subList(start, Math.min(start + 500, ids.size()));
            ArrayNode idArray = objectMapper.createArrayNode();
            batch.forEach(idArray::add);
            ObjectNode body = objectMapper.createObjectNode().set("ids", idArray);
            try {
                HttpResponse<String> response = elasticsearchRequest("POST",
                        "/" + sourceIndex + "/_mget", toJson(body));
                if (response.statusCode() >= 300) {
                    throw new IllegalStateException("读取 ES 源文档失败: " + response.statusCode()
                            + " " + response.body());
                }
                JsonNode root = objectMapper.readTree(response.body());
                for (JsonNode document : root.path("docs")) {
                    if (document.path("found").asBoolean(false)) {
                        documents.add(document);
                    }
                }
            } catch (Exception e) {
                if (e instanceof IllegalStateException state) throw state;
                throw new IllegalStateException("读取 ES 源文档失败: " + e.getMessage(), e);
            }
        }
        return documents;
    }

    private List<List<Double>> createEmbeddings(
            List<String> texts, AiRagVectorModel model, int dimensions) {
        return createEmbeddings(texts, model.getEmbeddingProvider(), model.getEmbeddingModel(),
                model.getEmbeddingBaseUrl(), model.getApiKey(), dimensions,
                text -> createEmbedding(text, model, dimensions));
    }

    private List<List<Double>> createEmbeddings(List<String> texts) {
        RagProperties.Rag rag = properties.getRag();
        return createEmbeddings(texts, rag.getEmbeddingProvider(), rag.getEmbeddingModel(),
                rag.getEmbeddingBaseUrl(), rag.getEmbeddingApiKey(), properties.resolveDimensions(),
                this::createEmbedding);
    }

    private List<List<Double>> createEmbeddings(
            List<String> texts, String provider, String model, String baseUrl,
            String apiKey, int dimensions, Function<String, List<Double>> singleEmbedding) {
        if (texts.isEmpty()) return List.of();
        boolean ollama = "ollama".equalsIgnoreCase(provider);
        String path = ollama ? "/api/embed" : "/embeddings";
        try {
            URI baseUri = URI.create(baseUrl.trim().replaceAll("/$", ""));
            String normalizedBaseUrl = ollama
                    ? baseUri.toString().replaceAll("/v1$", "")
                    : baseUri.toString();
            ObjectNode body = objectMapper.createObjectNode().put("model", model);
            body.set("input", objectMapper.valueToTree(texts));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(normalizedBaseUrl + path))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json");
            if (apiKey != null && !apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpRequest request = builder.POST(HttpRequest.BodyPublishers
                            .ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = EMBEDDING_HTTP_CLIENT.send(
                    request, HttpResponse.BodyHandlers.ofString());
            if (ollama && (response.statusCode() == 404 || response.statusCode() == 405)) {
                log.info("Embedding 服务不支持批量接口，回退到逐条请求: model={}", model);
                return texts.stream().map(singleEmbedding).toList();
            }
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("调用 Embedding 模型失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode rows = root.path("data").isArray() ? root.path("data")
                    : root.path("embeddings").isArray() ? root.path("embeddings") : null;
            List<List<Double>> results = new ArrayList<>(texts.size());
            for (int i = 0; i < texts.size(); i++) results.add(null);
            if (rows != null) {
                int nextIndex = 0;
                for (JsonNode row : rows) {
                    JsonNode vector = row.isArray() ? row : row.path("embedding");
                    int index = row.path("index").isNumber()
                            ? row.path("index").asInt() : nextIndex;
                    nextIndex++;
                    if (index >= 0 && index < results.size()) {
                        results.set(index, parseEmbeddingVector(vector, dimensions));
                    }
                }
            } else if (texts.size() == 1 && root.path("embedding").isArray()) {
                results.set(0, parseEmbeddingVector(root.path("embedding"), dimensions));
            }
            if (results.stream().anyMatch(java.util.Objects::isNull)) {
                throw new IllegalStateException("Embedding 模型返回的向量数量与请求数量不一致");
            }
            return results;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("调用 Embedding 模型失败: " + e.getMessage(), e);
        }
    }

    private List<Double> parseEmbeddingVector(JsonNode vector, int dimensions) {
        List<Double> result = new ArrayList<>();
        if (vector.isArray()) {
            for (JsonNode value : vector) result.add(value.asDouble());
        }
        if (result.isEmpty()) throw new IllegalStateException("Embedding 模型未返回向量");
        if (result.size() != dimensions) {
            throw new IllegalStateException("Embedding 向量维度不匹配: 实际 "
                    + result.size() + "，配置 " + dimensions);
        }
        return result;
    }

    private List<Double> createEmbedding(String text, AiRagVectorModel model, int dimensions) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", model.getEmbeddingModel());
            body.put("ollama".equalsIgnoreCase(model.getEmbeddingProvider()) ? "prompt" : "input", text);
            String path = "ollama".equalsIgnoreCase(model.getEmbeddingProvider())
                    ? "/api/embeddings"
                    : "/embeddings";
            URI baseUri = URI.create(model.getEmbeddingBaseUrl().trim().replaceAll("/$", ""));
            String baseUrl = path.equals("/api/embeddings")
                    ? baseUri.toString().replaceAll("/v1$", "")
                    : baseUri.toString();
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json");
            if (model.getApiKey() != null && !model.getApiKey().isBlank()) {
                builder.header("Authorization", "Bearer " + model.getApiKey());
            }
            HttpRequest request = builder.POST(HttpRequest.BodyPublishers
                            .ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = EMBEDDING_HTTP_CLIENT.send(
                    request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("调用 Embedding 模型失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode vector = root.path("embedding").isArray()
                    ? root.path("embedding")
                    : root.path("embeddings").isArray() && root.path("embeddings").size() > 0
                            && root.path("embeddings").get(0).isArray()
                    ? root.path("embeddings").get(0)
                    : root.path("data").isArray() && root.path("data").size() > 0
                            ? root.path("data").get(0).path("embedding")
                            : objectMapper.createArrayNode();
            List<Double> result = new ArrayList<>();
            if (vector.isArray()) {
                for (JsonNode value : vector) result.add(value.asDouble());
            }
            if (result.isEmpty()) throw new IllegalStateException("Embedding 模型未返回向量");
            if (result.size() != dimensions) {
                throw new IllegalStateException("Embedding 向量维度不匹配: 实际 "
                        + result.size() + "，配置 " + dimensions);
            }
            return result;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("调用 Embedding 模型失败: " + e.getMessage(), e);
        }
    }

    private List<Double> createEmbedding(String text) {
        RagProperties.Rag rag = properties.getRag();
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getEmbeddingModel());
            body.put("ollama".equalsIgnoreCase(rag.getEmbeddingProvider()) ? "prompt" : "input", text);
            String path = "ollama".equalsIgnoreCase(rag.getEmbeddingProvider())
                    ? "/api/embeddings"
                    : "/embeddings";
            URI uri = URI.create(rag.getEmbeddingBaseUrl().trim().replaceAll("/$", ""));
            String baseUrl = path.equals("/api/embeddings")
                    ? uri.toString().replaceAll("/v1$", "")
                    : uri.toString();
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json");
            if (rag.getEmbeddingApiKey() != null && !rag.getEmbeddingApiKey().isBlank()) {
                builder.header("Authorization", "Bearer " + rag.getEmbeddingApiKey());
            }
            HttpRequest request = builder.POST(HttpRequest.BodyPublishers
                            .ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = EMBEDDING_HTTP_CLIENT.send(
                    request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("调用 Embedding 模型失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode vector;
            if (root.path("embedding").isArray()) {
                vector = root.path("embedding");
            } else if (root.path("embeddings").isArray()
                    && root.path("embeddings").size() > 0
                    && root.path("embeddings").get(0).isArray()) {
                vector = root.path("embeddings").get(0);
            } else if (root.path("data").isArray()
                    && root.path("data").size() > 0) {
                vector = root.path("data").get(0).path("embedding");
            } else {
                vector = objectMapper.createArrayNode();
            }
            List<Double> result = new ArrayList<>();
            if (vector.isArray()) {
                for (JsonNode value : vector) result.add(value.asDouble());
            }
            if (result.isEmpty()) {
                throw new IllegalStateException("Embedding 模型未返回向量");
            }
            if (result.size() != properties.resolveDimensions()) {
                throw new IllegalStateException("Embedding 向量维度不匹配: 实际 "
                        + result.size() + "，配置 " + properties.resolveDimensions());
            }
            return result;
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("调用 Embedding 模型失败: " + e.getMessage(), e);
        }
    }

    /**
     * 语义召回改写：用 chat 模型把用户问题改写为 2 个语义变体（结合最近 4 轮对话上下文，
     * 保留原意、补充同义/换表述），供多路向量召回；无 chat 模型或调用/解析失败返回空列表（退化为无语义召回）。
     */
    private List<String> rewriteQuestionForRecall(String question, List<RagDtos.ChatHistoryMessage> history,
            RagProperties.Rag rag) {
        if (!StringUtils.hasText(question) || !StringUtils.hasText(rag.getChatModel())) return List.of();
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            messages.addObject()
                    .put("role", "system")
                    .put("content", "你是知识库检索查询改写助手。请把用户的问题（结合最近的对话）改写为 2 条用于检索相关文档的"
                            + "语义等价查询：保留原意，补充同义词或换一种表述，不要添加原问题没有的事实，每条不超过 30 字。"
                            + "只输出改写后的 2 条查询，每条一行，不要编号、项目符号和解释。");
            if (history != null && !history.isEmpty()) {
                int from = Math.max(0, history.size() - 4);
                for (int i = from; i < history.size(); i++) {
                    RagDtos.ChatHistoryMessage item = history.get(i);
                    if (item == null || item.getContent() == null || item.getContent().isBlank()) continue;
                    if (!"user".equals(item.getRole()) && !"assistant".equals(item.getRole())) continue;
                    String content = item.getContent();
                    if (content.length() > REWRITE_HISTORY_MSG_MAX_CHARS) {
                        content = content.substring(0, REWRITE_HISTORY_MSG_MAX_CHARS);
                    }
                    messages.addObject().put("role", item.getRole()).put("content", content);
                }
            }
            messages.addObject().put("role", "user").put("content", question);
            boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
            if (ollama) {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength()).put("num_predict", 160);
            } else {
                body.put("temperature", 0.2);
                body.put("max_tokens", 160);
            }
            // 改写是增强项：短超时，失败快速退化为无改写召回
            HttpResponse<String> response = openAiRequest(ollama ? "/api/chat" : "/chat/completions", body, rag, REWRITE_TIMEOUT);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("查询改写调用失败: " + response.statusCode() + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode choices = root.path("choices");
            String content = ollama
                    ? root.path("message").path("content").asText("")
                    : choices.isArray() && !choices.isEmpty()
                        ? choices.get(0).path("message").path("content").asText("")
                        : "";
            List<String> variants = new ArrayList<>();
            for (String line : content.split("\\r?\\n")) {
                String cleaned = line.trim()
                        .replaceFirst("^[0-9]+[\\.)、]\\s*", "")
                        .replace("“", "").replace("”", "").replace("\"", "").trim();
                if (cleaned.isEmpty() || cleaned.equalsIgnoreCase(question)
                        || jaccardSimilarity(question, cleaned) > 0.85) continue;
                boolean duplicate = variants.stream()
                        .anyMatch(v -> v.equalsIgnoreCase(cleaned) || jaccardSimilarity(v, cleaned) > 0.85);
                if (duplicate) continue;
                variants.add(cleaned);
                if (variants.size() == 2) break;
            }
            if (variants.isEmpty()) {
                log.info("语义召回：查询改写未得到有效变体，跳过语义召回: question={}", safeLogValue(question, 128));
            } else {
                log.info("语义召回：查询改写完成: question={}, variants={}", safeLogValue(question, 128), variants);
            }
            return variants;
        } catch (Exception e) {
            log.warn("语义召回：查询改写失败，退化为无语义召回: question={}, error={}",
                    safeLogValue(question, 128), e.getMessage());
            return List.of();
        }
    }

    private String createChatAnswer(
            String question, String context, List<RagDtos.ChatHistoryMessage> history,
            String systemPrompt, RagProperties.Rag rag) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            appendChatMessages(messages, question, context, history, systemPrompt);
            if (!"ollama".equalsIgnoreCase(rag.getChatProvider())) {
                body.put("temperature", 0.2);
            } else {
                body.put("stream", false);
                body.putObject("options").put("num_ctx", rag.getContextLength());
            }
            String path = "ollama".equalsIgnoreCase(rag.getChatProvider())
                    ? "/api/chat"
                    : "/chat/completions";
            HttpResponse<String> response = openAiRequest(path, body, rag);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("调用聊天模型失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode root = objectMapper.readTree(response.body());
            if ("ollama".equalsIgnoreCase(rag.getChatProvider())) {
                return root.path("message").path("content").asText("");
            }
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new IllegalStateException("聊天模型未返回 choices");
            }
            return choices.get(0).path("message").path("content").asText("");
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("调用聊天模型失败: " + e.getMessage(), e);
        }
    }

    private StreamingChatResult createStreamingChatAnswer(
            String question,
            String context,
            List<RagDtos.ChatHistoryMessage> history,
            String systemPrompt,
            Consumer<String> tokenConsumer,
            Consumer<String> reasoningConsumer,
            RagProperties.Rag rag) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", rag.getChatModel());
            ArrayNode messages = body.putArray("messages");
            appendChatMessages(messages, question, context, history, systemPrompt);
            String provider = rag.getChatProvider();
            String path = "ollama".equalsIgnoreCase(provider)
                    ? "/api/chat"
                    : "/chat/completions";
            body.put("stream", true);
            if (!"ollama".equalsIgnoreCase(provider)) {
                body.put("temperature", 0.2);
            } else {
                body.put("think", true);
                body.putObject("options").put("num_ctx", rag.getContextLength());
            }
            long startNanos = System.nanoTime();
            AtomicLong firstOutputNanos = new AtomicLong();
            AtomicLong firstReasoningNanos = new AtomicLong();
            AtomicLong firstTokenNanos = new AtomicLong();
            Consumer<String> timedTokenConsumer = token -> {
                long now = System.nanoTime();
                firstOutputNanos.compareAndSet(0, now);
                firstTokenNanos.compareAndSet(0, now);
                tokenConsumer.accept(token);
            };
            Consumer<String> timedReasoningConsumer = reasoning -> {
                firstOutputNanos.compareAndSet(0, System.nanoTime());
                firstReasoningNanos.compareAndSet(0, System.nanoTime());
                if (reasoningConsumer != null) reasoningConsumer.accept(reasoning);
            };
            streamChatRequest(path, body, timedTokenConsumer, timedReasoningConsumer, rag);
            long completedNanos = System.nanoTime();
            long firstToken = firstTokenNanos.get();
            long firstOutput = firstOutputNanos.get();
            long firstReasoning = firstReasoningNanos.get();
            long waitEnd = firstOutput == 0 ? completedNanos : firstOutput;
            long waitDurationMs = Duration.ofNanos(waitEnd - startNanos).toMillis();
            Long thinkingDurationMs = firstReasoning == 0 ? null
                    : Duration.ofNanos(Math.max(0,
                            (firstToken == 0 ? completedNanos : firstToken) - firstReasoning)).toMillis();
            long generationDurationMs = firstToken == 0 ? 0
                    : Duration.ofNanos(completedNanos - firstToken).toMillis();
            return new StreamingChatResult("", waitDurationMs, thinkingDurationMs, generationDurationMs);
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("调用聊天模型失败: " + e.getMessage(), e);
        }
    }

    private void appendChatMessages(
            ArrayNode messages,
            String question,
            String context,
            List<RagDtos.ChatHistoryMessage> history,
            String systemPrompt) {
        boolean hasContext = context != null && !context.isBlank();
        String basePrompt = hasContext
                ? "你是一个只依据提供资料回答问题的中文助手。"
                        + "如果资料不足，请明确说明不能确定，不要编造。"
                        + "回答中的每个事实性段落都要在相关内容后标注对应资料编号，格式为 [1]；"
                        + "若有多个来源支持，可连续标注 [1][2]。编号必须来自提供的参考资料，"
                        + "不要把所有引用统一放到答案末尾。"
                : "你是一个友好的中文助手，请结合当前对话历史直接、准确地回答用户问题。";
        // 角色/智能体自定义系统提示词在前，保留引用与作答规则
        String content = StringUtils.hasText(systemPrompt)
                ? systemPrompt.trim() + "\n\n" + basePrompt
                : basePrompt;
        messages.addObject()
                .put("role", "system")
                .put("content", content);
        if (history != null) {
            for (RagDtos.ChatHistoryMessage item : history) {
                if (item == null || item.getContent() == null || item.getContent().isBlank()) {
                    continue;
                }
                if (!"user".equals(item.getRole()) && !"assistant".equals(item.getRole())) {
                    continue;
                }
                messages.addObject()
                        .put("role", item.getRole())
                        .put("content", item.getContent());
            }
        }
        String currentMessage = hasContext
                ? "资料：\n" + context + "\n\n问题：" + question
                : question;
        messages.addObject().put("role", "user").put("content", currentMessage);
    }

            private void streamChatRequest(
                    String path,
                    ObjectNode body,
                    Consumer<String> tokenConsumer,
                    Consumer<String> reasoningConsumer,
                    RagProperties.Rag rag) throws Exception {
                String baseUrl = path.equals("/api/chat")
                        ? rag.getChatBaseUrl().replaceAll("/$", "").replaceAll("/v1$", "")
                        : rag.getChatBaseUrl().replaceAll("/$", "");
                URI uri = URI.create(baseUrl + path);
                String requestBody = objectMapper.writeValueAsString(body);
                HttpRequest.Builder builder = HttpRequest.newBuilder()
                        .uri(uri)
                        .timeout(Duration.ofSeconds(120))
                        .header("Content-Type", "application/json");
                String apiKey = rag.getApiKey();
                boolean hasApiKey = apiKey != null && !apiKey.isBlank();
                if (hasApiKey) {
                    builder.header("Authorization", "Bearer " + apiKey);
                }
                HttpRequest request = builder.POST(HttpRequest.BodyPublishers
                        .ofString(requestBody, StandardCharsets.UTF_8)).build();
                long startNanos = System.nanoTime();
                String logUri = safeLogUri(uri);
                log.info("发送流式聊天请求: method=POST, url={}, provider={}, model={}, bodyBytes={}, apiKeyConfigured={}",
                        logUri, rag.getChatProvider(), safeLogValue(rag.getChatModel(), 128),
                        requestBody.getBytes(StandardCharsets.UTF_8).length, hasApiKey);

                try {
                    HttpResponse<java.io.InputStream> response = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(10)).build()
                            .send(request, HttpResponse.BodyHandlers.ofInputStream());
                    if (response.statusCode() >= 300) {
                        try (java.io.InputStream input = response.body()) {
                            String errorBody = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                            log.warn("流式聊天请求返回错误: url={}, status={}, responseBytes={}, elapsedMs={}",
                                    logUri, response.statusCode(),
                                    errorBody.getBytes(StandardCharsets.UTF_8).length,
                                    Duration.ofNanos(System.nanoTime() - startNanos).toMillis());
                            throw new IllegalStateException("调用聊天模型失败: " + response.statusCode()
                                    + " " + errorBody);
                        }
                    }
                    try (java.io.BufferedReader reader = new java.io.BufferedReader(
                            new java.io.InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                        if (path.equals("/api/chat")) {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                if (!line.isBlank()) emitOllamaToken(line, tokenConsumer, reasoningConsumer);
                            }
                        } else {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                if (line.startsWith("data:")) {
                                    emitOpenAiToken(line.substring(5).trim(), tokenConsumer, reasoningConsumer);
                                }
                            }
                        }
                    }
                    log.info("流式聊天请求完成: url={}, provider={}, model={}, elapsedMs={}",
                            logUri, rag.getChatProvider(), safeLogValue(rag.getChatModel(), 128),
                            Duration.ofNanos(System.nanoTime() - startNanos).toMillis());
                } catch (Exception e) {
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    log.warn("流式聊天请求失败: url={}, provider={}, model={}, exception={}, elapsedMs={}",
                            logUri, rag.getChatProvider(), safeLogValue(rag.getChatModel(), 128),
                            e.getClass().getSimpleName(),
                            Duration.ofNanos(System.nanoTime() - startNanos).toMillis());
                    throw e;
                }
            }

            private void emitOllamaToken(
                    String line, Consumer<String> tokenConsumer, Consumer<String> reasoningConsumer) throws Exception {
                JsonNode root = objectMapper.readTree(line);
                JsonNode message = root.path("message");
                String token = message.path("content").asText("");
                if (!token.isEmpty()) tokenConsumer.accept(token);
                String reasoning = message.path("thinking").asText("");
                if (!reasoning.isEmpty() && reasoningConsumer != null) reasoningConsumer.accept(reasoning);
                if (root.path("error").isTextual()) {
                    throw new IllegalStateException("聊天模型返回错误: " + root.path("error").asText());
                }
            }

            private void emitOpenAiToken(
                    String data, Consumer<String> tokenConsumer, Consumer<String> reasoningConsumer) throws Exception {
                if (data.isEmpty() || "[DONE]".equals(data)) return;
                JsonNode root = objectMapper.readTree(data);
                JsonNode choices = root.path("choices");
                if (!choices.isArray() || choices.isEmpty()) return;
                JsonNode delta = choices.get(0).path("delta");
                String token = delta.path("content").asText("");
                if (!token.isEmpty()) tokenConsumer.accept(token);
                String reasoning = firstText(delta, "reasoning_content", "reasoning", "thinking");
                if (!reasoning.isEmpty() && reasoningConsumer != null) reasoningConsumer.accept(reasoning);
            }

            private String firstText(JsonNode node, String... fields) {
                for (String field : fields) {
                    String value = node.path(field).asText("");
                    if (!value.isEmpty()) return value;
                }
                return "";
            }

    private HttpResponse<String> openAiRequest(String path, ObjectNode body) throws Exception {
        return openAiRequest(path, body, properties.getRag());
    }

    private HttpResponse<String> openAiRequest(String path, ObjectNode body, RagProperties.Rag rag) throws Exception {
        return openAiRequest(path, body, rag, Duration.ofSeconds(120));
    }

    private HttpResponse<String> openAiRequest(
            String path, ObjectNode body, RagProperties.Rag rag, Duration timeout) throws Exception {
        String baseUrl;
        if (path.equals("/api/embeddings")) {
            baseUrl = rag.getEmbeddingBaseUrl().replaceAll("/$", "").replaceAll("/v1$", "");
        } else if (path.equals("/api/chat")) {
            baseUrl = rag.getChatProvider().equalsIgnoreCase("ollama")
                    ? rag.getChatBaseUrl().replaceAll("/$", "").replaceAll("/v1$", "")
                    : rag.getChatBaseUrl().replaceAll("/$", "");
        } else if (path.startsWith("/chat/completions")) {
            baseUrl = rag.getChatBaseUrl().replaceAll("/$", "");
        } else if (path.equals("/embeddings")) {
            baseUrl = rag.getEmbeddingBaseUrl().replaceAll("/$", "");
        } else {
            throw new IllegalArgumentException("不支持的模型 API 路径: " + path);
        }
        URI requestUri = URI.create(baseUrl + path);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(requestUri)
                .timeout(timeout)
                .header("Content-Type", "application/json");
        boolean embeddingRequest = path.equals("/api/embeddings") || path.equals("/embeddings");
        String apiKey = embeddingRequest ? rag.getEmbeddingApiKey() : rag.getApiKey();
        boolean hasApiKey = apiKey != null && !apiKey.isBlank();
        if (hasApiKey) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        String requestBody = objectMapper.writeValueAsString(body);
        HttpRequest request = builder.POST(HttpRequest.BodyPublishers
                        .ofString(requestBody, StandardCharsets.UTF_8))
                .build();
        boolean chatRequest = path.equals("/api/chat") || path.startsWith("/chat/completions");
        long startNanos = System.nanoTime();
        String logUri = chatRequest ? safeLogUri(requestUri) : null;
        String chatModel = chatRequest ? safeLogValue(rag.getChatModel(), 128) : null;
        if (chatRequest) {
            log.info("发送聊天模型请求: method=POST, url={}, provider={}, model={}, contentType=application/json, "
                            + "bodyBytes={}, messages={}, apiKeyConfigured={}",
                    logUri, rag.getChatProvider(), chatModel,
                    requestBody.getBytes(StandardCharsets.UTF_8).length,
                    summarizeMessages(body.path("messages")), hasApiKey);
        }
        try {
            HttpResponse<String> response = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10)).build()
                    .send(request, HttpResponse.BodyHandlers.ofString());
            if (chatRequest) {
                long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
                String contentType = response.headers().firstValue("content-type").orElse("unknown");
                if (response.statusCode() >= 300) {
                    log.warn("聊天模型请求返回错误: url={}, provider={}, model={}, status={}, "
                                    + "contentType={}, responseBytes={}, elapsedMs={}",
                            logUri, rag.getChatProvider(), chatModel, response.statusCode(),
                            contentType, response.body().getBytes(StandardCharsets.UTF_8).length, elapsedMs);
                } else {
                    log.info("聊天模型请求完成: url={}, provider={}, model={}, status={}, "
                                    + "contentType={}, responseBytes={}, elapsedMs={}",
                            logUri, rag.getChatProvider(), chatModel, response.statusCode(),
                            contentType, response.body().getBytes(StandardCharsets.UTF_8).length, elapsedMs);
                }
            }
            return response;
        } catch (Exception e) {
            if (chatRequest) {
                long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
                log.warn("聊天模型请求未收到响应: url={}, provider={}, model={}, exception={}, "
                                + "elapsedMs={}",
                        logUri, rag.getChatProvider(), chatModel,
                        e.getClass().getSimpleName(), elapsedMs);
            }
            throw e;
        }
    }

    private static String safeLogUri(URI uri) throws URISyntaxException {
        return new URI(uri.getScheme(), null, uri.getHost(), uri.getPort(),
                uri.getPath(), null, null).toString();
    }

    private static String safeLogValue(String value, int maxLength) {
        if (value == null) {
            return "unknown";
        }
        String sanitized = value.replaceAll("[\\p{Cntrl}]", "?");
        return sanitized.length() <= maxLength
                ? sanitized : sanitized.substring(0, maxLength);
    }

    /** 召回结果日志：单条召回分块摘要，分块 ID（缺失时用文档 ID）|截断标题|分数（向量路优先用 cosine） */
    private static String describeRecalledChunk(RagDtos.SourceReference ref) {
        String chunk = ref.getChunkId() == null || ref.getChunkId().isBlank() ? ref.getId() : ref.getChunkId();
        double score = ref.getDenseScore() != null ? ref.getDenseScore() : ref.getScore();
        return chunk + "|" + safeLogValue(ref.getTitle(), 40) + "|" + Math.round(score * 1000) / 1000.0;
    }

    /** 召回融合结果日志：融合分块摘要，分块 ID|截断标题|RRF 分|命中召回路（跨路命中已合并） */
    private static String describeFusedChunk(RagDtos.SourceReference ref) {
        String chunk = ref.getChunkId() == null || ref.getChunkId().isBlank() ? ref.getId() : ref.getChunkId();
        String routes = ref.getRecallRoutes() == null ? "" : String.join("+", ref.getRecallRoutes());
        return chunk + "|" + safeLogValue(ref.getTitle(), 40) + "|rrf="
                + Math.round(ref.getScore() * 10000) / 10000.0 + "|routes=[" + routes + "]";
    }

    /** 重排结果日志：单条重排分块摘要，分块 ID|截断标题|重排分 */
    private static String describeRerankedChunk(RagDtos.SourceReference ref) {
        String chunk = ref.getChunkId() == null || ref.getChunkId().isBlank() ? ref.getId() : ref.getChunkId();
        Double rerankScore = ref.getRerankScore();
        return chunk + "|" + safeLogValue(ref.getTitle(), 40) + "|rerank="
                + (rerankScore == null ? "-" : Math.round(rerankScore * 10000) / 10000.0);
    }

    private static List<String> summarizeMessages(JsonNode messages) {
        List<String> summary = new ArrayList<>();
        if (!messages.isArray()) {
            return summary;
        }
        for (JsonNode message : messages) {
            summary.add(message.path("role").asText("unknown") + ":"
                    + message.path("content").asText("").length() + "chars");
        }
        return summary;
    }

    private HttpResponse<String> elasticsearchRequest(String method, String path, String body)
            throws Exception {
        String uri = elasticsearchUris.split(",")[0].trim();
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(uri + path))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (!elasticsearchUsername.isBlank()) {
            String auth = elasticsearchUsername + ":" + elasticsearchPassword;
            builder.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
        }
        HttpRequest request = (body == null
                ? builder.method(method, HttpRequest.BodyPublishers.noBody())
                : builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)))
                .build();
        return ELASTICSEARCH_HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void deleteExistingVectors() {
        // 只清理未归属知识库的全局分块，不能把知识库写入的分块一起删掉
        ObjectNode bool = objectMapper.createObjectNode();
        bool.putArray("must").add(objectMapper.createObjectNode()
                .set("term", objectMapper.createObjectNode()
                        .put("embedding_model", properties.getRag().getEmbeddingModel())));
        bool.putArray("must_not").add(knowledgeBaseDocumentExistsQuery());
        ObjectNode body = objectMapper.createObjectNode()
                .set("query", objectMapper.createObjectNode().set("bool", bool));
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/" + properties.resolveVectorIndex() + "/_delete_by_query?refresh=true&conflicts=proceed",
                    toJson(body));
            if (response.statusCode() >= 300 && response.statusCode() != 404) {
                throw new IllegalStateException("清理旧 RAG 向量失败: " + response.statusCode()
                        + " " + response.body());
            }
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("清理旧 RAG 向量失败: " + e.getMessage(), e);
        }
    }

    private void bulkOperations(List<ObjectNode> operations) {
        bulkOperations(operations, true);
    }

    private void bulkOperations(List<ObjectNode> operations, boolean refresh) {
        StringBuilder bulk = new StringBuilder();
        for (ObjectNode operation : operations) {
            bulk.append(toJson(operation)).append('\n');
        }
        try {
            HttpResponse<String> response = elasticsearchRequest("POST",
                    "/_bulk?refresh=" + refresh, bulk.toString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("写入 RAG 向量索引失败: " + response.statusCode()
                        + " " + response.body());
            }
            JsonNode result = objectMapper.readTree(response.body());
            if (result.path("errors").asBoolean(false)) {
                String firstError = "ES _bulk 未返回具体错误";
                JsonNode items = result.path("items");
                if (items.isArray()) {
                    for (JsonNode item : items) {
                        if (item.path("index").path("error").isObject()) {
                            firstError = item.path("index").path("error").toString();
                            break;
                        }
                    }
                }
                throw new IllegalStateException("写入 RAG 向量索引失败: " + firstError);
            }
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("写入 RAG 向量索引失败: " + e.getMessage(), e);
        }
    }

    private void refreshIndex(String index) {
        try {
            HttpResponse<String> response = elasticsearchRequest(
                    "POST", "/" + index + "/_refresh", null);
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("刷新向量索引失败: " + response.statusCode()
                        + " " + response.body());
            }
        } catch (Exception e) {
            if (e instanceof IllegalStateException state) throw state;
            throw new IllegalStateException("刷新向量索引失败: " + e.getMessage(), e);
        }
    }

    private boolean isLoggedIn() {
        try {
            LoginUtils.getLoginUser();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private ObjectNode combineFilters(ObjectNode existing, ObjectNode additional) {
        if (existing == null) return additional;
        if (existing.path("bool").isObject()) {
            ObjectNode bool = (ObjectNode) existing.get("bool");
            ArrayNode filters = bool.path("filter").isArray()
                    ? (ArrayNode) bool.get("filter")
                    : bool.putArray("filter");
            filters.add(additional);
            return existing;
        }
        ObjectNode bool = objectMapper.createObjectNode();
        ArrayNode filters = bool.putArray("filter");
        filters.add(existing);
        filters.add(additional);
        return objectMapper.createObjectNode().set("bool", bool);
    }

    /** 将 ES _source 转为召回候选（id=doc_id；small-to-big 用父块扩展摘要） */
    private RagDtos.SourceReference toSourceReference(JsonNode source, AiKnowledgeBase knowledgeBase,
            double score, RecallRoute route) {
        RagDtos.SourceReference ref = new RagDtos.SourceReference();
        ref.setId(source.path("doc_id").asText());
        ref.setChunkId(source.path("chunk_id").asText(""));
        ref.setKnowledgeBaseId(knowledgeBase == null ? null : knowledgeBase.getId());
        ref.setTitle(source.path("title").asText(""));
        ref.setHeading(source.path("heading").asText(""));
        ref.setUrl(source.path("url").asText(""));
        ref.setSpiderName(source.path("spiderName").asText(""));
        ref.setSourceType(knowledgeBase == null ? "" : knowledgeBase.getSourceType());
        ref.setScore(score);
        String text = source.path("content").asText("");
        ref.setSnippet(text.length() <= 500 ? text : text.substring(0, 500));
        ref.setRecallRoutes(new ArrayList<>(List.of(route.getCode())));
        // 向量路的 _score = cosineSimilarity + 1.0，还原为 cosine 供相关性门控使用
        if (route == RecallRoute.VECTOR || route == RecallRoute.SEMANTIC) {
            ref.setDenseScore(Math.max(0.0, score - 1.0));
        }
        // small-to-big：命中子块后用父块（章节全文）补充上下文
        String parentText = source.path("parent_text").asText("");
        if (StringUtils.hasText(parentText) && parentText.length() > text.length()) {
            ref.setSnippet(parentText.length() <= 2000
                    ? parentText : parentText.substring(0, 2000));
        }
        return ref;
    }

    /**
     * 向量召回：优先 ES 原生 knn（HNSW 近似最近邻 + 前置过滤 + 量化重打分），size = 召回池；
     * 不做跨路去重（由 RRF/最终去重处理）。auto 模式下索引向量字段未启用 knn 索引（400）时
     * 本次回退 script_score 暴力扫描并缓存该索引的结论，避免每次查询都付出重试开销；
     * knn 与 script_score 的分数统一换算成同一口径，denseScore 与相关性门控语义不变。
     */
    private List<RagDtos.SourceReference> searchVectorCandidates(String vectorIndex, String vectorField,
            List<Double> queryVector, int dimensions, int size, RecallRoute route,
            AiKnowledgeBase knowledgeBase, ObjectNode spiderFilter) throws Exception {
        ObjectNode searchFilter = spiderFilter;
        if (knowledgeBase != null) {
            ObjectNode knowledgeBaseFilter = objectMapper.createObjectNode();
            knowledgeBaseFilter.putObject("term")
                    .put("knowledgeBaseId", knowledgeBase.getId());
            searchFilter = combineFilters(searchFilter, knowledgeBaseFilter);
        }
        String mode = retrievalStrategy.getVectorSearchMode();
        boolean knn = resolveKnnSearchMode(vectorIndex, vectorField, mode);
        boolean knnForced = "knn".equalsIgnoreCase(mode);
        ObjectNode body = buildVectorSearchBody(vectorField, queryVector, size, searchFilter, knn);
        logVectorSearchRequest(vectorIndex, vectorField, dimensions, size, knowledgeBase, knn, body);
        long searchStartNanos = System.nanoTime();
        HttpResponse<String> search = elasticsearchRequest("POST",
                "/" + vectorIndex + "/_search", toJson(body));
        if (knn && !knnForced && search.statusCode() == 400) {
            knnUnsupportedUntil.put(knnCacheKey(vectorIndex, vectorField),
                    System.currentTimeMillis() + KNN_FALLBACK_RETRY_MILLIS);
            log.warn("knn 检索被拒绝（向量字段可能未启用 knn 索引），本次回退 script_score 暴力检索并缓存结论: "
                    + "index={}, field={}, response={}",
                    safeLogValue(vectorIndex, 128), vectorField, safeLogValue(search.body(), 200));
            knn = false;
            body = buildVectorSearchBody(vectorField, queryVector, size, searchFilter, false);
            logVectorSearchRequest(vectorIndex, vectorField, dimensions, size, knowledgeBase, false, body);
            search = elasticsearchRequest("POST", "/" + vectorIndex + "/_search", toJson(body));
        }
        if (search.statusCode() >= 300) {
            throw new IllegalStateException("RAG 向量检索失败: " + search.statusCode()
                    + " " + search.body());
        }
        JsonNode root = objectMapper.readTree(search.body());
        log.info("向量索引检索请求完成: index={}, searchMode={}, status={}, returned={}, elapsedMs={}",
                safeLogValue(vectorIndex, 128), knn ? "knn" : "script_score", search.statusCode(),
                root.path("hits").path("hits").size(),
                Duration.ofNanos(System.nanoTime() - searchStartNanos).toMillis());
        List<RagDtos.SourceReference> refs = new ArrayList<>();
        for (JsonNode hit : root.path("hits").path("hits")) {
            // knn 分数 = (1 + cosine) / 2，script_score = cosine + 1.0：统一换算成 script 口径，
            // toSourceReference 中 denseScore = score - 1.0 的还原逻辑在两种模式下保持一致
            double score = hit.path("_score").asDouble(0);
            refs.add(toSourceReference(hit.path("_source"), knowledgeBase,
                    knn ? score * 2.0 : score, route));
        }
        return refs;
    }

    /** 向量召回查询模式：knn=始终走 knn（错误直接上抛）；script=始终暴力扫描；auto=优先 knn，回退缓存窗口内跳过 */
    private boolean resolveKnnSearchMode(String vectorIndex, String vectorField, String mode) {
        if ("script".equalsIgnoreCase(mode)) return false;
        if ("knn".equalsIgnoreCase(mode)) return true;
        Long blockedUntil = knnUnsupportedUntil.get(knnCacheKey(vectorIndex, vectorField));
        return blockedUntil == null || blockedUntil <= System.currentTimeMillis();
    }

    private String knnCacheKey(String vectorIndex, String vectorField) {
        return vectorIndex + "/" + vectorField;
    }

    /** 构建向量检索请求体：knn（HNSW + 前置过滤 + 量化重打分）或 script_score 暴力扫描 */
    private ObjectNode buildVectorSearchBody(String vectorField, List<Double> queryVector, int size,
            ObjectNode searchFilter, boolean knn) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("size", size);
        body.set("_source", objectMapper.valueToTree(List.of(
                "doc_id", "chunk_id", "title", "heading", "content", "parent_text", "url", "spiderName")));
        ObjectNode query = body.putObject("query");
        if (knn) {
            ObjectNode knnQuery = query.putObject("knn");
            knnQuery.put("field", vectorField);
            knnQuery.set("query_vector", objectMapper.valueToTree(queryVector));
            knnQuery.put("k", size);
            // 候选池：前置过滤下 ES 保证范围内有 num_candidates 条匹配文档参与排序；上限为 ES knn 的约束
            knnQuery.put("num_candidates", Math.min(Math.max(size * 5, 100), 10000));
            // 前置过滤：在 HNSW 遍历过程中应用，保证 top-k 仍限定在知识库/爬虫范围内
            if (searchFilter != null) {
                knnQuery.set("filter", searchFilter);
            }
            // int8 量化索引用原始向量重打分提升精度；非量化索引会忽略该参数
            knnQuery.putObject("rescore_vector").put("oversample", 2.0);
            return body;
        }
        ObjectNode script = objectMapper.createObjectNode();
        script.put("source",
                "cosineSimilarity(params.query_vector, '" + vectorField + "') + 1.0");
        script.set("params", objectMapper.createObjectNode()
                .set("query_vector", objectMapper.valueToTree(queryVector)));
        ObjectNode scriptScore = query.putObject("script_score");
        if (searchFilter != null) {
            ObjectNode boolQuery = objectMapper.createObjectNode();
            boolQuery.set("filter", objectMapper.createArrayNode().add(searchFilter));
            ObjectNode filteredQuery = objectMapper.createObjectNode();
            filteredQuery.set("bool", boolQuery);
            scriptScore.set("query", filteredQuery);
        } else {
            scriptScore.set("query", objectMapper.createObjectNode()
                    .set("match_all", objectMapper.createObjectNode()));
        }
        scriptScore.set("script", script);
        return body;
    }

    /** 记录向量检索请求日志：查询向量体积大，以维度数占位后再输出 */
    private void logVectorSearchRequest(String vectorIndex, String vectorField, int dimensions,
            int size, AiKnowledgeBase knowledgeBase, boolean knn, ObjectNode body) {
        ObjectNode logBody = body.deepCopy();
        JsonNode knnQuery = logBody.at("/query/knn");
        if (knnQuery instanceof ObjectNode knnNode) {
            knnNode.put("query_vector", "[omitted; dimensions="
                    + knnNode.path("query_vector").size() + "]");
        }
        JsonNode scriptParams = logBody.at("/query/script_score/script/params");
        if (scriptParams instanceof ObjectNode params) {
            params.put("query_vector", "[omitted; dimensions="
                    + params.path("query_vector").size() + "]");
        }
        if (!knnQuery.isObject() && !scriptParams.isObject()) {
            throw new IllegalStateException("向量检索请求参数结构无效");
        }
        log.info("发送向量索引检索请求: method=POST, index={}, vectorField={}, dimensions={}, "
                        + "candidateCount={}, searchMode={}, knowledgeBaseId={}, body={}",
                safeLogValue(vectorIndex, 128), vectorField, dimensions, size,
                knn ? "knn" : "script_score", knowledgeBase == null ? null : knowledgeBase.getId(),
                toJson(logBody));
    }

    /**
     * 全文召回：IK 分词匹配 heading/title/content（权重 heading^3 > title^2 > content），
     * 与向量召回相同的 size 与范围过滤；失败时返回空列表，退化为纯向量召回。
     */
    private List<RagDtos.SourceReference> searchFullTextCandidates(String vectorIndex, String question, int size,
            RecallRoute route, AiKnowledgeBase knowledgeBase, ObjectNode spiderFilter) {
        if (!StringUtils.hasText(question)) return List.of();
        try {
            ObjectNode multiMatch = objectMapper.createObjectNode();
            multiMatch.put("query", question);
            multiMatch.put("type", "best_fields");
            multiMatch.set("fields", objectMapper.valueToTree(List.of("heading^3", "title^2", "content")));
            ObjectNode boolQuery = objectMapper.createObjectNode();
            boolQuery.set("must", objectMapper.createArrayNode()
                    .add(objectMapper.createObjectNode().set("multi_match", multiMatch)));
            appendScopeFilter(boolQuery, knowledgeBase, spiderFilter);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("size", size);
            body.set("_source", objectMapper.valueToTree(List.of(
                    "doc_id", "chunk_id", "title", "heading", "content", "parent_text", "url", "spiderName")));
            body.set("query", objectMapper.createObjectNode().set("bool", boolQuery));
            HttpResponse<String> search = elasticsearchRequest("POST",
                    "/" + vectorIndex + "/_search", toJson(body));
            if (search.statusCode() >= 300) {
                throw new IllegalStateException("全文检索失败: " + search.statusCode() + " " + search.body());
            }
            JsonNode root = objectMapper.readTree(search.body());
            List<RagDtos.SourceReference> refs = new ArrayList<>();
            for (JsonNode hit : root.path("hits").path("hits")) {
                refs.add(toSourceReference(hit.path("_source"), knowledgeBase,
                        hit.path("_score").asDouble(0), route));
            }
            log.info("全文索引检索请求完成: index={}, size={}, knowledgeBaseId={}, returned={}",
                    safeLogValue(vectorIndex, 128), size,
                    knowledgeBase == null ? null : knowledgeBase.getId(), refs.size());
            return refs;
        } catch (Exception e) {
            log.warn("全文召回失败，退化为纯向量召回: index={}, error={}",
                    safeLogValue(vectorIndex, 128), e.getMessage());
            return List.of();
        }
    }

    /**
     * 结构化/精确召回（流程中的 SQL/Filter 分支）：把引号短语、编号、URL、文件名等高精信号
     * 转成短语级匹配（title/heading 权重高于 content）并叠加知识库与爬虫范围过滤。
     * 命中即视为强证据，可豁免无重排路径的 cosine 阈值；无信号或失败时返回空列表。
     */
    private List<RagDtos.SourceReference> searchStructuredCandidates(String vectorIndex, List<String> terms,
            int size, AiKnowledgeBase knowledgeBase, ObjectNode spiderFilter) {
        List<String> effectiveTerms = terms == null ? List.of() : terms.stream()
                .filter(term -> term != null && term.length() >= 2)
                .distinct()
                .limit(8)
                .toList();
        if (effectiveTerms.isEmpty()) return List.of();
        try {
            ArrayNode should = objectMapper.createArrayNode();
            for (String term : effectiveTerms) {
                ObjectNode phrase = objectMapper.createObjectNode();
                phrase.put("query", term);
                phrase.put("type", "phrase");
                phrase.put("slop", 1);
                phrase.set("fields", objectMapper.valueToTree(List.of("title^3", "heading^3", "content^2")));
                should.addObject().set("multi_match", phrase);
                // URL 信号还能直接命中来源地址（url 为 keyword 字段），用于“这篇文章里说了什么”类问题
                if (term.regionMatches(true, 0, "http", 0, 4)) {
                    should.addObject().set("term",
                            objectMapper.createObjectNode().put("url", term));
                }
            }
            ObjectNode boolQuery = objectMapper.createObjectNode();
            boolQuery.set("should", should);
            boolQuery.put("minimum_should_match", 1);
            appendScopeFilter(boolQuery, knowledgeBase, spiderFilter);
            ObjectNode body = objectMapper.createObjectNode();
            body.put("size", size);
            body.set("_source", objectMapper.valueToTree(List.of(
                    "doc_id", "chunk_id", "title", "heading", "content", "parent_text", "url", "spiderName")));
            body.set("query", objectMapper.createObjectNode().set("bool", boolQuery));
            HttpResponse<String> search = elasticsearchRequest("POST",
                    "/" + vectorIndex + "/_search", toJson(body));
            if (search.statusCode() >= 300) {
                throw new IllegalStateException("结构化精确检索失败: " + search.statusCode() + " " + search.body());
            }
            JsonNode root = objectMapper.readTree(search.body());
            List<RagDtos.SourceReference> refs = new ArrayList<>();
            for (JsonNode hit : root.path("hits").path("hits")) {
                refs.add(toSourceReference(hit.path("_source"), knowledgeBase,
                        hit.path("_score").asDouble(0), RecallRoute.STRUCTURED));
            }
            log.info("结构化精确检索完成: index={}, size={}, terms={}, knowledgeBaseId={}, returned={}",
                    safeLogValue(vectorIndex, 128), size, effectiveTerms,
                    knowledgeBase == null ? null : knowledgeBase.getId(), refs.size());
            return refs;
        } catch (Exception e) {
            log.warn("结构化精确召回失败，退化为向量+关键词混合召回: index={}, error={}",
                    safeLogValue(vectorIndex, 128), e.getMessage());
            return List.of();
        }
    }

    /** 统一叠加范围过滤：知识库归属 + 爬虫/权限过滤（各召回路共用，避免范围漂移） */
    private void appendScopeFilter(ObjectNode boolQuery, AiKnowledgeBase knowledgeBase, ObjectNode spiderFilter) {
        ObjectNode searchFilter = spiderFilter;
        if (knowledgeBase != null) {
            ObjectNode kbFilter = objectMapper.createObjectNode();
            kbFilter.putObject("term").put("knowledgeBaseId", knowledgeBase.getId());
            searchFilter = combineFilters(searchFilter, kbFilter);
        }
        if (searchFilter != null) {
            boolQuery.set("filter", objectMapper.createArrayNode().add(searchFilter));
        }
    }

    /** 等权 RRF 融合（所有召回通道权重按 1.0 处理），保持既有调用方与单测语义 */
    static List<RagDtos.SourceReference> fuseRrfCandidates(List<List<RagDtos.SourceReference>> recallLists,
            int maxChunksPerDocument) {
        return fuseRrfCandidates(recallLists, null, maxChunksPerDocument);
    }

    /**
     * 多路召回加权 RRF 融合（k=60）。contribution = weight(route) / (k + rank)，weights 与
     * recallLists 下标对齐，传 null 或长度不足时该路按 1.0（等权）处理，保持原等权语义。
     * 按文档（doc_id）聚合：
     * <ul>
     *   <li>文档分数 = 其全部 chunk 在各路的 RRF 贡献之和（多 chunk 命中的文档排名更高）；</li>
     *   <li>每文档最多保留 maxChunksPerDocument 个 chunk，按 chunk 自身 RRF 贡献取最高者
     *       （代表 chunk 是总贡献最高的，而非"最先被召回到的"）；</li>
     *   <li>同一分块被多路命中时合并召回通道与向量相似度（供相关性门控使用），文档内只保留一个引用。</li>
     * </ul>
     * 返回列表按文档分数降序。
     */
    static List<RagDtos.SourceReference> fuseRrfCandidates(List<List<RagDtos.SourceReference>> recallLists,
            List<Double> weights, int maxChunksPerDocument) {
        boolean anyHit = recallLists.stream().anyMatch(list -> !list.isEmpty());
        if (!anyHit) return List.of();
        final int k = 60;
        Map<String, Double> docScores = new LinkedHashMap<>();
        Map<String, Double> chunkScores = new LinkedHashMap<>();
        Map<String, RagDtos.SourceReference> chunksByKey = new LinkedHashMap<>();
        Map<String, List<RagDtos.SourceReference>> chunksByDoc = new LinkedHashMap<>();
        for (int listIndex = 0; listIndex < recallLists.size(); listIndex++) {
            List<RagDtos.SourceReference> list = recallLists.get(listIndex);
            if (list.isEmpty()) continue;
            Double configuredWeight = weights == null || listIndex >= weights.size()
                    ? null : weights.get(listIndex);
            double weight = configuredWeight == null ? 1.0 : configuredWeight;
            for (int rank = 0; rank < list.size(); rank++) {
                RagDtos.SourceReference ref = list.get(rank);
                double contribution = weight / (k + rank + 1);
                docScores.merge(ref.getId(), contribution, Double::sum);
                String chunkKey = ref.getId() + "#" + ref.getChunkId();
                chunkScores.merge(chunkKey, contribution, Double::sum);
                // 同一 chunk 可能出现在多路召回：分数累加，但文档 chunk 列表只保留一个引用
                RagDtos.SourceReference previous = chunksByKey.putIfAbsent(chunkKey, ref);
                if (previous == null) {
                    chunksByDoc.computeIfAbsent(ref.getId(), id -> new ArrayList<>()).add(ref);
                } else {
                    mergeRecallEvidence(previous, ref);
                }
            }
        }
        List<RagDtos.SourceReference> fused = new ArrayList<>();
        for (List<RagDtos.SourceReference> docChunks : chunksByDoc.values()) {
            docChunks.stream()
                    .sorted(Comparator.comparingDouble(
                            (RagDtos.SourceReference c) -> chunkScores.get(c.getId() + "#" + c.getChunkId()))
                            .reversed())
                    .limit(maxChunksPerDocument)
                    .forEach(fused::add);
        }
        fused.forEach(ref -> ref.setScore(docScores.get(ref.getId())));
        fused.sort(Comparator.comparingDouble(RagDtos.SourceReference::getScore).reversed());
        return fused;
    }

    /** 同一分块多路命中时合并证据：召回通道取并集，向量/重排分取有效值 */
    private static void mergeRecallEvidence(RagDtos.SourceReference target, RagDtos.SourceReference source) {
        List<String> routes = target.getRecallRoutes() == null
                ? new ArrayList<>() : new ArrayList<>(target.getRecallRoutes());
        if (source.getRecallRoutes() != null) {
            source.getRecallRoutes().stream().filter(r -> !routes.contains(r)).forEach(routes::add);
        }
        target.setRecallRoutes(routes);
        if (source.getDenseScore() != null
                && (target.getDenseScore() == null || source.getDenseScore() > target.getDenseScore())) {
            target.setDenseScore(source.getDenseScore());
        }
        if (target.getRerankScore() == null) {
            target.setRerankScore(source.getRerankScore());
        }
    }

    /**
     * 相关性门控：已重排时按 cross-encoder 相关性分，未重排时按向量 cosine（同文档最佳 cosine 兜底）。
     * 结构化精确召回（引号短语/编号/URL 命中）视为强证据，未重排时豁免 cosine 阈值；
     * 完全没有向量证据（仅关键词/精确召回命中，向量路从未召回该文档）时不视为反证，保留。
     * 门控关闭或阈值 &lt;= 0 时原样返回；全部被过滤时上层按“未检索到相关记录”回复。
     */
    static List<RagDtos.SourceReference> applyRelevanceGate(List<RagDtos.SourceReference> ranked,
            Map<String, Double> bestDenseByDocument, boolean reranked,
            RetrievalStrategyProperties properties) {
        return applyRelevanceGate(ranked, bestDenseByDocument, reranked, properties, null);
    }

    /**
     * 同上，额外支持请求级阈值覆盖（聊天窗齿轮“相关性阈值”）：
     * {@code thresholdOverride} 非空时覆盖服务端阈值并视为本次启用门控（&lt;= 0 表示本次不过滤）。
     */
    static List<RagDtos.SourceReference> applyRelevanceGate(List<RagDtos.SourceReference> ranked,
            Map<String, Double> bestDenseByDocument, boolean reranked,
            RetrievalStrategyProperties properties, Double thresholdOverride) {
        double threshold = resolveRelevanceThreshold(thresholdOverride, reranked, properties);
        if (thresholdOverride == null && !properties.isRelevanceGate()) return ranked;
        if (threshold <= 0) return ranked;
        List<RagDtos.SourceReference> kept = new ArrayList<>();
        for (RagDtos.SourceReference ref : ranked) {
            boolean structuredHit = ref.getRecallRoutes() != null
                    && ref.getRecallRoutes().contains(RecallRoute.STRUCTURED.getCode());
            Double relevance = reranked ? ref.getRerankScore() : ref.getDenseScore();
            if (relevance == null && !reranked) {
                relevance = bestDenseByDocument.get(ref.getId());
            }
            if (relevance == null) {
                kept.add(ref);
                continue;
            }
            if (relevance >= threshold || (!reranked && structuredHit)) kept.add(ref);
        }
        return kept;
    }

    /** 生效的相关性阈值：请求覆盖优先，否则按是否已重排取重排分或向量 cosine 阈值 */
    static double resolveRelevanceThreshold(Double thresholdOverride, boolean reranked,
            RetrievalStrategyProperties properties) {
        if (thresholdOverride != null) return thresholdOverride;
        return reranked ? properties.getRerankMinScore() : properties.getDenseMinScore();
    }

    /**
     * 上下文字符预算：从聊天模型上下文窗口中扣除对话历史与系统提示词开销，
     * 中文按约 1.5 字/token 估算；配置 maxContextChars &gt; 0 时直接以配置为准。
     */
    static int contextBudgetChars(RagProperties.Rag rag, List<RagDtos.ChatHistoryMessage> history,
            RetrievalStrategyProperties properties) {
        if (properties.getMaxContextChars() > 0) return properties.getMaxContextChars();
        int contextTokens = rag.getContextLength() <= 0 ? 8192 : rag.getContextLength();
        int historyChars = history == null ? 0 : history.stream()
                .mapToInt(item -> item == null || item.getContent() == null
                        ? 0 : item.getContent().length())
                .sum();
        int reservedTokens = historyChars * 2 / 3 + 900;
        int budgetTokens = Math.max(contextTokens - reservedTokens, 800);
        return Math.min((int) (budgetTokens * 1.5), Math.max(properties.getMinContextChars(), 20000));
    }

    /**
     * 按预算裁剪进入上下文的分块：按相关性顺序累加，超预算的靠后分块不注入；
     * 最相关的一条必须保留，单独超预算时截断其正文以压进预算，避免上下文超出预算
     * 导致模型侧报错。返回值同时用于 [n] 引用编号，
     * 因此引用编号与实际注入模型的资料严格一致。
     */
    static List<RagDtos.SourceReference> fitContextBudget(List<RagDtos.SourceReference> ranked, int budgetChars) {
        if (ranked.isEmpty() || budgetChars <= 0) return ranked;
        List<RagDtos.SourceReference> kept = new ArrayList<>();
        int used = 0;
        for (RagDtos.SourceReference ref : ranked) {
            int cost = contextEntryChars(ref);
            if (kept.isEmpty() && cost > budgetChars) {
                log.warn("检索分块单独超出上下文字符预算，截断正文: budgetChars={}, entryChars={}",
                        budgetChars, cost);
                truncateSnippetToBudget(ref, budgetChars - (cost - textLength(ref.getSnippet())));
                cost = contextEntryChars(ref);
            }
            if (!kept.isEmpty() && used + cost > budgetChars) break;
            kept.add(ref);
            used += cost;
        }
        return kept;
    }

    /** 截断首块正文使整条进入预算，以省略号提示内容缺失；预算小到放不下任何内容时保持原样 */
    private static void truncateSnippetToBudget(RagDtos.SourceReference ref, int snippetBudget) {
        if (ref.getSnippet() == null) return;
        int max = snippetBudget - 1; // 省略号占一个字符
        if (max < 1 || ref.getSnippet().length() <= max) return;
        ref.setSnippet(ref.getSnippet().substring(0, max) + "…");
    }

    private static int contextEntryChars(RagDtos.SourceReference ref) {
        return textLength(ref.getTitle()) + textLength(ref.getHeading())
                + textLength(ref.getUrl()) + textLength(ref.getSnippet()) + 40;
    }

    private static int textLength(String value) {
        return value == null ? 0 : value.length();
    }

    /** 组装最终上下文：编号与传入顺序一致，供模型按 [n] 引用 */
    private static String buildContext(List<RagDtos.SourceReference> sources) {
        StringBuilder context = new StringBuilder();
        for (int i = 0; i < sources.size(); i++) {
            RagDtos.SourceReference ref = sources.get(i);
            context.append("参考资料 [").append(i + 1).append("]\n")
                    .append("标题：").append(ref.getTitle()).append("\n");
            if (StringUtils.hasText(ref.getHeading())) {
                context.append("章节：").append(ref.getHeading()).append("\n");
            }
            context.append("来源：").append(ref.getUrl()).append("\n")
                    .append("内容：").append(ref.getSnippet()).append("\n\n");
        }
        return context.toString();
    }

    private RagDtos.QueryResponse emptyQueryResponse(
            RagProperties.Rag rag,
            Consumer<String> tokenConsumer,
            List<AiKnowledgeBase> knowledgeBases) {
        return emptyQueryResponse(rag, tokenConsumer, knowledgeBases, null);
    }

    private RagDtos.QueryResponse emptyQueryResponse(
            RagProperties.Rag rag,
            Consumer<String> tokenConsumer,
            List<AiKnowledgeBase> knowledgeBases,
            RagDtos.RetrievalTrace trace) {
        RagDtos.QueryResponse response = new RagDtos.QueryResponse();
        response.setAnswer(NO_RETRIEVED_RECORDS_ANSWER);
        if (tokenConsumer != null) tokenConsumer.accept(NO_RETRIEVED_RECORDS_ANSWER);
        response.setSources(List.of());
        response.setModel(rag.getChatModel());
        response.setVectorIndex(resolveKnowledgeVectorIndexes(knowledgeBases));
        response.setVectorField(properties.resolveVectorField());
        response.setRetrieval(trace);
        return response;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化 RAG 请求失败: " + e.getMessage(), e);
        }
    }

    private static AiRagVectorModel vectorModelFromProperties(RagProperties.Rag rag) {
        AiRagVectorModel model = new AiRagVectorModel();
        model.setEmbeddingProvider(rag.getEmbeddingProvider());
        model.setEmbeddingBaseUrl(rag.getEmbeddingBaseUrl());
        model.setApiKey(rag.getEmbeddingApiKey());
        model.setEmbeddingModel(rag.getEmbeddingModel());
        model.setDimensions(rag.getDimensions());
        return model;
    }

    private ChunkingResult splitText(
            String text, Set<String> documentTypes,
            List<AiRagChunkStrategy> strategies, AiRagVectorModel model) {
        return splitText(text, documentTypes, strategies, model, null);
    }

    /**
     * 分块。strategyId 非空时强制使用该策略（单文档手动指定）；
     * 为空时按文档长度和类型自动匹配（selectForDocument）。
     */
    private ChunkingResult splitText(
            String text, Set<String> documentTypes,
            List<AiRagChunkStrategy> strategies, AiRagVectorModel model, Long strategyId) {
        if (text == null || text.isBlank()) {
            return new ChunkingResult(List.of(), null, List.of(), List.of());
        }
        AiRagChunkStrategy strategy = strategyId == null
                ? chunkStrategyService.selectForDocument(text.length(), documentTypes, strategies)
                : chunkStrategyService.require(strategyId);
        int chunkSize = strategy.getChunkSize();
        int overlap = strategy.getChunkOverlap() == null ? 0 : strategy.getChunkOverlap();
        // 分块长度不能超过 embedding 模型的最大输入 token（按 1 token ≈ 1 字符保守估算）
        if (model != null && model.getMaxTokens() != null && model.getMaxTokens() > 0
                && chunkSize > model.getMaxTokens()) {
            log.warn("分块策略 [{}] 的分块长度 {} 超过向量模型 [{}] 最大 Token 数 {}，已自动截断",
                    strategy.getName(), chunkSize, model.getEmbeddingModel(), model.getMaxTokens());
            chunkSize = model.getMaxTokens();
            overlap = Math.min(overlap, Math.max(0, chunkSize / 4));
        }
        // 按 Markdown 标题层级切段，让每个 chunk 携带章节上下文；
        // 无标题结构的文档退化为单段（heading 为空）。
        // AST 策略跳过标题分段：代码中的注释行（Python "# xxx"、C++ 等）
        // 会被误判为 Markdown 标题，直接把全文交给结构分块器。
        boolean ast = ChunkStrategyService.AST.equals(strategy.getStrategyType());
        List<HeadingSection> sections = ast
                ? List.of(new HeadingSection("", text))
                : splitHeadingSections(text);
        List<String> chunks = new ArrayList<>();
        List<String> headings = new ArrayList<>();
        List<String> parentTexts = new ArrayList<>();
        for (HeadingSection section : sections) {
            if (ast) {
                // AST：按声明边界（类/方法/函数）切分，package/import 前言作为上下文头；
                // 超长声明被切行时，父块 = 该声明完整文本（small-to-big）
                AstChunker.Result result = AstChunker.chunk(section.text(), chunkSize, overlap);
                chunks.addAll(result.chunks());
                for (int i = 0; i < result.chunks().size(); i++) {
                    headings.add(section.heading());
                    String parent = result.parents().get(i);
                    parentTexts.add(parent.length() > PARENT_CHUNK_MAX_LENGTH
                            ? parent.substring(0, PARENT_CHUNK_MAX_LENGTH)
                            : parent);
                }
                continue;
            }
            List<String> sectionChunks = switch (strategy.getStrategyType()) {
                case ChunkStrategyService.FIXED_CHARACTER -> SemanticChunker.hardSplit(section.text(), chunkSize, overlap);
                case ChunkStrategyService.PARAGRAPH -> splitParagraphs(section.text(), chunkSize, overlap);
                case ChunkStrategyService.RECURSIVE -> splitRecursively(section.text(), chunkSize, overlap);
                case ChunkStrategyService.SEMANTIC -> splitSemantically(section.text(), strategy, model);
                case ChunkStrategyService.INTELLIGENT -> splitIntelligently(section.text(), strategy);
                default -> throw new BizException("不支持的分块策略类型: " + strategy.getStrategyType());
            };
            // 父块 = 所属章节全文（超长时截断），检索命中子块后用它补充上下文
            String parentText = section.text().length() > PARENT_CHUNK_MAX_LENGTH
                    ? section.text().substring(0, PARENT_CHUNK_MAX_LENGTH)
                    : section.text();
            for (String chunk : sectionChunks) {
                chunks.add(chunk);
                headings.add(section.heading());
                parentTexts.add(parentText);
            }
        }
        return new ChunkingResult(chunks, strategy, headings, parentTexts);
    }

    /**
     * 按 Markdown 标题（# ~ ######）把文档切成带章节路径的段落。
     * 标题行本身并入其所属段落的开头，作为该段所有 chunk 的上下文；
     * 非 Markdown 文档（无标题行）返回单个空 heading 段落。
     */
    private static List<HeadingSection> splitHeadingSections(String text) {
        List<HeadingSection> sections = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        // 各级标题栈：level -> title
        java.util.TreeMap<Integer, String> headingStack = new java.util.TreeMap<>();
        StringBuilder current = new StringBuilder();
        String currentHeading = "";
        boolean hasHeading = false;
        for (String line : lines) {
            Matcher matcher = MARKDOWN_HEADING_PATTERN.matcher(line);
            if (matcher.matches()) {
                if (current.length() > 0) {
                    sections.add(new HeadingSection(currentHeading, current.toString().trim()));
                    current.setLength(0);
                }
                int level = matcher.group(1).length();
                headingStack.tailMap(level, true).clear();
                headingStack.put(level, matcher.group(2).trim());
                currentHeading = String.join(" / ", headingStack.values());
                hasHeading = true;
                current.append(line).append('\n');
            } else {
                current.append(line).append('\n');
            }
        }
        if (current.length() > 0) {
            sections.add(new HeadingSection(currentHeading, current.toString().trim()));
        }
        if (!hasHeading) {
            // 无标题结构：合并为单段，heading 置空
            StringBuilder merged = new StringBuilder();
            for (HeadingSection section : sections) {
                if (merged.length() > 0) merged.append('\n');
                merged.append(section.text());
            }
            return List.of(new HeadingSection("", merged.toString().trim()));
        }
        return sections;
    }

    private static Set<String> documentTypes(JsonNode source) {
        Set<String> types = new HashSet<>();
        for (String field : List.of(
                "originalName", "fileName", "filename", "url", "title")) {
            addFileExtension(types, source.path(field).asText(""));
        }
        for (String field : List.of("contentType", "content_type", "fileType", "type")) {
            String value = source.path(field).asText("").trim().toLowerCase(java.util.Locale.ROOT);
            if (value.contains(";")) value = value.substring(0, value.indexOf(';')).trim();
            if (!value.isBlank()) types.add(value);
            addFileExtension(types, value);
        }
        return types;
    }

    private static String documentText(String title, String content) {
        return title == null || title.isBlank() ? content : title + "\n" + content;
    }

    /**
     * 源文档内容哈希（SHA-256，十六进制）：由分块、embedding 的实际输入
     * （标题 + 正文 + 文档类型集合）计算，写入每个分块的 content_hash 字段。
     * 增量同步时用它判断爬虫重新抓取后文档内容是否变更。
     */
    private static String contentHashOf(JsonNode source) {
        String title = source.path("title").asText("");
        String content = source.path("content").asText("");
        StringBuilder payload = new StringBuilder(documentText(title, content));
        Set<String> types = documentTypes(source);
        if (!types.isEmpty()) {
            payload.append('\u0000');
            types.stream().sorted().forEach(t -> payload.append(t).append(','));
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(payload.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static void addFileExtension(Set<String> types, String fileName) {
        if (!StringUtils.hasText(fileName)) return;
        String path = fileName.trim().split("[?#]", 2)[0];
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            types.add(name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
        }
    }

    private static Set<String> documentTypes(String fileName, String contentType) {
        Set<String> types = new HashSet<>();
        addFileExtension(types, fileName);
        if (StringUtils.hasText(contentType)) {
            String mimeType = contentType.split(";", 2)[0].trim()
                    .toLowerCase(java.util.Locale.ROOT);
            types.add(mimeType);
        }
        return types;
    }

    private static boolean isMarkdownDocument(String fileName, String contentType) {
        String name = fileName == null ? "" : fileName.trim().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".md") || name.endsWith(".markdown")) return true;
        return StringUtils.hasText(contentType)
                && contentType.toLowerCase(java.util.Locale.ROOT).contains("markdown");
    }

    private static String decodeMarkdown(java.io.InputStream input) throws java.io.IOException {
        byte[] bytes = input.readAllBytes();
        if (bytes.length >= 2) {
            if ((bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff) {
                byte[] bomRemoved = java.util.Arrays.copyOfRange(bytes, 2, bytes.length);
                return new String(bomRemoved, java.nio.charset.Charset.forName("UTF-16BE"))
                        .replace('\u0000', ' ')
                        .replace("\r\n", "\n");
            }
            if ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe) {
                byte[] bomRemoved = java.util.Arrays.copyOfRange(bytes, 2, bytes.length);
                return new String(bomRemoved, java.nio.charset.Charset.forName("UTF-16LE"))
                        .replace('\u0000', ' ')
                        .replace("\r\n", "\n");
            }
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb
                && (bytes[2] & 0xff) == 0xbf) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        }
        return new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String extractTextWithTika(java.io.InputStream input, String fileName) throws Exception {
        BodyContentHandler handler = new BodyContentHandler(-1);
        Metadata metadata = new Metadata();
        // 标准 EPUB 包可凭 mimetype 条目自动检测；扩展名为 .epub 时预置 Content-Type 兜底非标准包
        if (fileName != null && fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".epub")) {
            metadata.set(Metadata.CONTENT_TYPE, "application/epub+zip");
        }
        AutoDetectParser parser = new AutoDetectParser();
        parser.parse(input, handler, metadata, new ParseContext());
        return handler.toString();
    }

    private static List<String> splitParagraphs(String text, int chunkSize, int overlap) {
        // 按空行（两个及以上换行，中间可含空白）切分段落
        List<String> paragraphs = java.util.Arrays.stream(text.split("\\R\\s*\\R"))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .toList();
        return packSegments(paragraphs, chunkSize, overlap, "\n\n");
    }

    private static List<String> splitRecursively(String text, int chunkSize, int overlap) {
        List<String> segments = new ArrayList<>();
        splitRecursively(text, 0, chunkSize, segments);
        return packSegments(segments, chunkSize, overlap);
    }

    private static final List<String> RECURSIVE_SEPARATORS = List.of(
            "\n\n", "\n", "。", "！", "？", "……", "...", ".", "!", "?",
            "；", ";", "：", ":", "，", ",", "、", "\t", " ");

    private static void splitRecursively(
            String text, int separatorIndex, int chunkSize, List<String> segments) {
        if (text.length() <= chunkSize) {
            segments.add(text);
            return;
        }
        if (separatorIndex >= RECURSIVE_SEPARATORS.size()) {
            segments.addAll(SemanticChunker.hardSplit(text, chunkSize, 0));
            return;
        }
        List<String> split = splitKeepingSeparator(text, RECURSIVE_SEPARATORS.get(separatorIndex));
        if (split.size() == 1) {
            splitRecursively(text, separatorIndex + 1, chunkSize, segments);
            return;
        }
        for (String part : split) {
            splitRecursively(part, separatorIndex + 1, chunkSize, segments);
        }
    }

    private static List<String> splitKeepingSeparator(String text, String separator) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int position;
        while ((position = text.indexOf(separator, start)) >= 0) {
            int end = position + separator.length();
            parts.add(text.substring(start, end));
            start = end;
        }
        if (start < text.length()) parts.add(text.substring(start));
        return parts;
    }

    private static List<String> packSegments(List<String> segments, int chunkSize, int overlap) {
        return packSegments(segments, chunkSize, overlap, " ");
    }

    private static List<String> packSegments(
            List<String> segments, int chunkSize, int overlap, String separator) {
        List<String> expanded = new ArrayList<>();
        for (String segment : segments) {
            String value = segment.trim();
            if (value.length() > chunkSize) {
                expanded.addAll(SemanticChunker.hardSplit(value, chunkSize, overlap));
            } else if (!value.isEmpty()) {
                expanded.add(value);
            }
        }
        List<String> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentLength = 0;
        for (String segment : expanded) {
            if (!current.isEmpty()
                    && currentLength + segment.length() + separator.length() > chunkSize) {
                chunks.add(String.join(separator, current).trim());
                // 从上一块末尾回带完整 segment 作为重叠，避免从句子/单词中间截断
                int maxCarry = Math.min(overlap,
                        Math.max(0, chunkSize - segment.length() - separator.length()));
                List<String> carried = new ArrayList<>();
                int carriedLength = 0;
                for (int k = current.size() - 1; k >= 0; k--) {
                    int segmentLength = current.get(k).length()
                            + (carried.isEmpty() ? 0 : separator.length());
                    if (carriedLength + segmentLength > maxCarry) break;
                    carried.add(0, current.get(k));
                    carriedLength += segmentLength;
                }
                current = carried;
                currentLength = carriedLength;
            }
            if (current.isEmpty()) {
                currentLength = segment.length();
            } else {
                currentLength += separator.length() + segment.length();
            }
            current.add(segment);
        }
        if (!current.isEmpty()) chunks.add(String.join(separator, current).trim());
        return chunks;
    }

    private List<String> splitSemantically(
            String text, AiRagChunkStrategy strategy, AiRagVectorModel model) {
        int chunkSize = strategy.getChunkSize();
        // 切句：超长句硬切到 chunkSize 以内
        List<String> sentences = new ArrayList<>();
        for (String sentence : SemanticChunker.splitSentences(text)) {
            if (sentence.length() > chunkSize) {
                sentences.addAll(SemanticChunker.hardSplit(sentence, chunkSize, 0));
            } else {
                sentences.add(sentence);
            }
        }
        if (sentences.isEmpty()) return List.of();
        double threshold = strategy.getSimilarityThreshold() == null
                ? 0.7 : strategy.getSimilarityThreshold().doubleValue();
        int minChunkSize = Math.max(1, chunkSize / 4);
        int overlap = strategy.getChunkOverlap() == null
                ? 0 : Math.max(0, Math.min(strategy.getChunkOverlap(), chunkSize / 2));

        // 语义单元：贪心打包到 minChunkSize 字符，embedding 调用量从"每句一次"
        // 降到"每单元一次"（约 1/8），边界检测改为单元粒度。
        List<String> units = SemanticChunker.packUnits(sentences, minChunkSize);

        // 流式分块：按批取 embedding，边算边界边产出 chunk，
        // 避免一次性持有全文向量；重叠按整单元回带。
        List<String> chunks = new ArrayList<>();
        SemanticChunker.CarryState state = SemanticChunker.CarryState.empty();
        for (int start = 0; start < units.size(); start += EMBEDDING_BATCH_SIZE) {
            int end = Math.min(start + EMBEDDING_BATCH_SIZE, units.size());
            List<String> unitBatch = units.subList(start, end);
            List<List<Double>> batchEmbeddings = createEmbeddings(unitBatch, model, model.getDimensions());
            SemanticChunker.AdvanceResult result = SemanticChunker.advance(
                    state, unitBatch, batchEmbeddings, chunkSize, minChunkSize, overlap, threshold);
            chunks.addAll(result.chunks());
            state = result.state();
        }
        chunks.addAll(SemanticChunker.finish(state));
        return chunks;
    }

    /**
     * INTELLIGENT（LLM 智能分块）：把文本切成编号段落送聊天模型通读，由模型理解
     * 内容结构与上下文后返回“应开始新分块”的段落编号，代码按这些边界组装分块；
     * 相邻边界之间总字数超过 chunkSize 时按段落贪心拆分兜底，过小的组并入相邻组。
     * 段落按字符窗口分批送模型，上一批末尾段落作为“上文回顾”带入下一批以保持
     * 跨批主题连续；未配置聊天模型或调用失败时整篇退化为递归分隔符分块，
     * 不中断向量化任务。
     */
    private List<String> splitIntelligently(String text, AiRagChunkStrategy strategy) {
        int chunkSize = strategy.getChunkSize();
        if (text.length() <= chunkSize) return List.of(text.trim());
        List<String> segments = IntelligentChunker.toSegments(text, chunkSize);
        if (segments.isEmpty()) return List.of();
        RagProperties.Rag rag = properties.getRag();
        if (!StringUtils.hasText(rag.getChatModel())) {
            log.warn("智能分块：未配置聊天模型，本篇退化为递归分隔符分块: length={}", text.length());
            return splitRecursively(text, chunkSize, 0);
        }
        int minChunkSize = Math.max(100, chunkSize / 4);
        List<Integer> batchStarts = IntelligentChunker.planBatches(segments, LLM_CHUNK_BATCH_MAX_CHARS);
        Set<Integer> boundaries = new java.util.TreeSet<>();
        try {
            for (int b = 0; b < batchStarts.size(); b++) {
                int start = batchStarts.get(b);
                int end = b + 1 < batchStarts.size() ? batchStarts.get(b + 1) : segments.size();
                List<String> batch = segments.subList(start, end);
                List<String> previousContext = new ArrayList<>();
                for (int c = Math.max(0, start - LLM_CHUNK_CONTEXT_SEGMENTS); c < start; c++) {
                    String preview = segments.get(c);
                    previousContext.add(preview.length() > LLM_CHUNK_CONTEXT_PREVIEW_CHARS
                            ? preview.substring(0, LLM_CHUNK_CONTEXT_PREVIEW_CHARS) + "…"
                            : preview);
                }
                for (int relative : askChunkBoundaries(batch, previousContext, chunkSize, rag)) {
                    boundaries.add(start + relative - 1);
                }
            }
        } catch (Exception e) {
            log.warn("智能分块：LLM 边界判定失败，本篇退化为递归分隔符分块: length={}, error={}",
                    text.length(), e.getMessage());
            return splitRecursively(text, chunkSize, 0);
        }
        List<String> chunks = IntelligentChunker.assemble(segments, boundaries, chunkSize, minChunkSize);
        log.info("智能分块：长度 {} 字符、{} 段、模型判定 {} 个边界、产出 {} 块",
                text.length(), segments.size(), boundaries.size(), chunks.size());
        return chunks;
    }

    /** 调用聊天模型判定批内边界：返回应开始新分块的段落编号（1 基，≥2）。 */
    private Set<Integer> askChunkBoundaries(
            List<String> batch, List<String> previousContext, int chunkSize, RagProperties.Rag rag)
            throws Exception {
        StringBuilder prompt = new StringBuilder();
        if (!previousContext.isEmpty()) {
            prompt.append("上文回顾（不参与编号，仅帮助理解上下文）：\n");
            for (String preview : previousContext) {
                prompt.append("· ").append(preview).append('\n');
            }
            prompt.append('\n');
        }
        for (int i = 0; i < batch.size(); i++) {
            prompt.append('【').append(i + 1).append('】').append(batch.get(i)).append("\n\n");
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", rag.getChatModel());
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content",
                "你是文档分块助手。用户给出同一文档中连续编号（【1】~【N】）的段落，"
                        + "请通读全部段落，理解内容结构与上下文，决定哪些段落应当开始一个新的分块。规则："
                        + "1) 主题或小节发生切换时，在该段落开始新分块；同一主题连续展开的段落保持在一起，不要为凑长度而拆散；"
                        + "2) 每个分块的段落总字数不超过 " + chunkSize + "，边界要为此提前留出空间；"
                        + "3) 【1】不能作为边界（本批开头由上一批决定）；"
                        + "4) 只输出一个 JSON 对象 {\"boundaries\": [编号, ...]}，没有边界时输出 {\"boundaries\": []}，不要输出其它文字。");
        messages.addObject().put("role", "user").put("content", prompt.toString());
        boolean ollama = "ollama".equalsIgnoreCase(rag.getChatProvider());
        if (ollama) {
            body.put("stream", false);
            body.putObject("options").put("num_ctx", rag.getContextLength()).put("num_predict", 160);
        } else {
            body.put("temperature", 0);
            body.put("max_tokens", 160);
        }
        HttpResponse<String> response = openAiRequest(
                ollama ? "/api/chat" : "/chat/completions", body, rag, LLM_CHUNK_TIMEOUT);
        if (response.statusCode() >= 300) {
            throw new IllegalStateException("边界判定调用失败: " + response.statusCode() + " " + response.body());
        }
        JsonNode root = objectMapper.readTree(response.body());
        JsonNode choices = root.path("choices");
        String content = ollama
                ? root.path("message").path("content").asText("")
                : choices.isArray() && !choices.isEmpty()
                    ? choices.get(0).path("message").path("content").asText("")
                    : "";
        return IntelligentChunker.parseBoundaries(content, batch.size());
    }

    /**
     * 基于字符 bigram 的 Jaccard 相似度，用于检索后近似 chunk 去重。
     * 对中文/英文混合文本均有效，无需分词器。
     */
    private static double jaccardSimilarity(String left, String right) {
        if (left == null || right == null) return 0;
        Set<String> leftGrams = charBigrams(left);
        Set<String> rightGrams = charBigrams(right);
        if (leftGrams.isEmpty() || rightGrams.isEmpty()) {
            return left.equals(right) ? 1 : 0;
        }
        Set<String> intersection = new HashSet<>(leftGrams);
        intersection.retainAll(rightGrams);
        Set<String> union = new HashSet<>(leftGrams);
        union.addAll(rightGrams);
        return (double) intersection.size() / union.size();
    }

    private static Set<String> charBigrams(String text) {
        String normalized = text.replaceAll("\\s+", "");
        Set<String> bigrams = new HashSet<>();
        for (int i = 0; i + 1 < normalized.length(); i++) {
            bigrams.add(normalized.substring(i, i + 2));
        }
        return bigrams;
    }

    /**
     * 单个知识库的检索流水线（虚拟线程执行，与其它知识库并行）：模型查询 → embedding → 多路召回 →
     * 加权 RRF 融合 → 重排。返回各成分供上层合并；跨库共用的去重/门控仍在上层串行执行。
     */
    private KnowledgeBaseSearchResult searchKnowledgeBase(AiKnowledgeBase knowledgeBase,
            RagDtos.QueryRequest request, RetrievalPlan plan, RetrievalStrategyProperties retrievalStrategy,
            int topK, int effectiveMaxChunksPerDocument, ObjectNode filter,
            CompletableFuture<List<String>> rewriteFuture) {
        List<String> semanticQueries = rewriteFuture.join();
        List<RagDtos.SourceReference> resultSources = new ArrayList<>();
        Map<String, Double> resultBestDenseByDocument = new HashMap<>();
        int resultCandidateCount = 0;
        boolean resultReranked = false;
        int resultRecallPoolSize = 0;
            AiRagVectorModel knowledgeVectorModel = knowledgeBase == null
                    ? null : vectorModelMapper.selectById(knowledgeBase.getVectorModelId());
            if (knowledgeBase != null && knowledgeVectorModel == null) {
                throw new BizException("知识库向量模型不存在");
            }
            String vectorIndex = knowledgeBase == null
                    ? properties.resolveVectorIndex()
                    : resolveKnowledgeVectorIndex(knowledgeVectorModel);
            AiRagRerankModel rerankModel = knowledgeBase == null || knowledgeBase.getRerankModelId() == null
                    ? null : rerankModelMapper.selectById(knowledgeBase.getRerankModelId());
            if (knowledgeBase != null && knowledgeBase.getRerankModelId() != null && rerankModel == null) {
                throw new BizException("知识库关联的重排模型不存在");
            }
            int configuredCandidateCount = rerankModel == null || knowledgeVectorModel == null
                    || knowledgeVectorModel.getTopK() == null
                    ? topK
                    : Math.max(1, Math.min(knowledgeVectorModel.getTopK(), 20));
            int requestedCandidateCount = request.getRecallTopK() == null
                    ? configuredCandidateCount
                    : Math.max(1, Math.min(request.getRecallTopK(), 20));
            // 动态 TopK：重排返回以聊天窗口的返回数量为主，召回池不得小于返回数量，
            // 再按意图放大（不超过配置上限），列举/汇总类问题需要更深的候选池
            resultRecallPoolSize = plan.resolveRecallPool(
                    Math.max(requestedCandidateCount, topK), topK, retrievalStrategy);
            int dimensions = knowledgeVectorModel != null && knowledgeVectorModel.getDimensions() != null
                    ? knowledgeVectorModel.getDimensions()
                    : properties.resolveDimensions();
            String vectorField = properties.resolveVectorField();
            // 原问题 + 改写变体合并为一次批量 embedding 调用（服务端支持数组输入），失败回退逐条请求
            List<List<Double>> recallVectors = null;
            if (!semanticQueries.isEmpty()) {
                List<String> recallTexts = new ArrayList<>();
                recallTexts.add(request.getQuestion());
                recallTexts.addAll(semanticQueries);
                try {
                    recallVectors = knowledgeVectorModel == null
                            ? createEmbeddings(recallTexts)
                            : createEmbeddings(recallTexts, knowledgeVectorModel, dimensions);
                } catch (Exception e) {
                    log.warn("召回向量批量向量化失败，回退逐条请求: error={}", e.getMessage());
                }
            }
            List<Double> queryVector;
            List<List<Double>> semanticVectors = new ArrayList<>();
            if (recallVectors != null) {
                queryVector = recallVectors.get(0);
                for (int i = 1; i < recallVectors.size(); i++) {
                    semanticVectors.add(recallVectors.get(i));
                }
            } else {
                queryVector = knowledgeVectorModel == null
                        ? createEmbedding(request.getQuestion())
                        : createEmbedding(request.getQuestion(), knowledgeVectorModel, dimensions);
                // 语义召回：批量失败时改写变体用当前召回模型逐一向量化，失败跳过该变体
                for (String semanticQuery : semanticQueries) {
                    try {
                        semanticVectors.add(knowledgeVectorModel == null
                                ? createEmbedding(semanticQuery)
                                : createEmbedding(semanticQuery, knowledgeVectorModel, dimensions));
                    } catch (Exception e) {
                        log.warn("语义召回变体向量化失败，跳过该变体: query={}, error={}",
                                semanticQuery, e.getMessage());
                    }
                }
            }
            try {
                // 多路召回列表：原始向量 + 各语义变体向量 + 关键词 + 结构化精确匹配，联合加权 RRF 融合
                List<List<RagDtos.SourceReference>> recallLists = new ArrayList<>();
                List<Double> fusionWeights = new ArrayList<>();
                // 与 recallLists 下标对齐，记录每一路的召回路，供逐路召回结果日志使用
                List<RecallRoute> recallRouteLabels = new ArrayList<>();
                recallLists.add(searchVectorCandidates(vectorIndex, vectorField,
                        queryVector, dimensions, resultRecallPoolSize, RecallRoute.VECTOR, knowledgeBase, filter));
                fusionWeights.add(plan.weightOf(RecallRoute.VECTOR));
                recallRouteLabels.add(RecallRoute.VECTOR);
                for (List<Double> semanticVector : semanticVectors) {
                    try {
                        recallLists.add(searchVectorCandidates(vectorIndex, vectorField,
                                semanticVector, dimensions, resultRecallPoolSize, RecallRoute.SEMANTIC,
                                knowledgeBase, filter));
                        fusionWeights.add(plan.weightOf(RecallRoute.SEMANTIC));
                        recallRouteLabels.add(RecallRoute.SEMANTIC);
                    } catch (Exception e) {
                        log.warn("语义召回向量检索失败，跳过该变体: index={}, error={}",
                                safeLogValue(vectorIndex, 128), e.getMessage());
                    }
                }
                // 混合召回：IK 全文检索路并入联合 RRF 融合
                if (plan.uses(RecallRoute.KEYWORD)) {
                    recallLists.add(searchFullTextCandidates(
                            vectorIndex, request.getQuestion(), resultRecallPoolSize, RecallRoute.KEYWORD,
                            knowledgeBase, filter));
                    fusionWeights.add(plan.weightOf(RecallRoute.KEYWORD));
                    recallRouteLabels.add(RecallRoute.KEYWORD);
                }
                // 结构化/精确召回：引号短语、编号、URL、文件名等信号做短语级精确匹配
                if (plan.uses(RecallRoute.STRUCTURED)) {
                    List<String> exactTerms = new ArrayList<>(plan.phrases());
                    exactTerms.addAll(plan.identifiers());
                    List<RagDtos.SourceReference> structuredHits = searchStructuredCandidates(
                            vectorIndex, exactTerms, resultRecallPoolSize, knowledgeBase, filter);
                    if (!structuredHits.isEmpty()) {
                        recallLists.add(structuredHits);
                        fusionWeights.add(plan.weightOf(RecallRoute.STRUCTURED));
                        recallRouteLabels.add(RecallRoute.STRUCTURED);
                    }
                }
                // 记录各文档的最佳向量相似度，供无重排路径的相关性门控兜底
                for (List<RagDtos.SourceReference> recallList : recallLists) {
                    for (RagDtos.SourceReference ref : recallList) {
                        if (ref.getDenseScore() != null) {
                            resultBestDenseByDocument.merge(ref.getId(), ref.getDenseScore(), Math::max);
                        }
                    }
                }
                // 召回结果日志：逐路记录召回的分块（条数 + 分块 ID|标题|分数），便于排查召回质量与各路的贡献
                for (int listIndex = 0; listIndex < recallLists.size(); listIndex++) {
                    List<RagDtos.SourceReference> recallList = recallLists.get(listIndex);
                    log.info("知识库召回结果: knowledgeBaseId={}, route={}, count={}, items=[{}]",
                            knowledgeBase == null ? null : knowledgeBase.getId(),
                            recallRouteLabels.get(listIndex).getCode(),
                            recallList.size(),
                            String.join(", ", recallList.stream()
                                    .map(RagService::describeRecalledChunk).toList()));
                }
                List<RagDtos.SourceReference> fused = fuseRrfCandidates(
                        recallLists, fusionWeights, effectiveMaxChunksPerDocument);
                resultCandidateCount += fused.size();
                // 召回融合结果日志：记录 RRF 融合后的候选、分数与命中召回路，便于排查排序与融合效果
                List<RagDtos.SourceReference> fusedForLog = fused.size() > 50 ? fused.subList(0, 50) : fused;
                log.info("知识库召回融合: knowledgeBaseId={}, candidateCount={}, items=[{}]",
                        knowledgeBase == null ? null : knowledgeBase.getId(),
                        fused.size(),
                        String.join(", ", fusedForLog.stream()
                                .map(RagService::describeFusedChunk).toList()));
                if (rerankModel != null && !fused.isEmpty()) {
                    // 重排输入瘦身：按 RRF 顺序取前 N 条并用短文本（标题 + 摘要开头），
                    // 避免 2000 字父块撑大 payload 拖慢重排；完整父块仅用于最终上下文组装
                    List<RagDtos.SourceReference> rerankPool = fused.size() > RERANK_MAX_CANDIDATES
                            ? new ArrayList<>(fused.subList(0, RERANK_MAX_CANDIDATES)) : fused;
                    List<String> documents = rerankPool.stream()
                            .map(candidate -> {
                                String text = candidate.getTitle() + "\n" + candidate.getSnippet();
                                return text.length() > RERANK_DOC_MAX_CHARS
                                        ? text.substring(0, RERANK_DOC_MAX_CHARS) : text;
                            })
                            .toList();
                    try {
                        // 由重排 API 按 top_n = 返回数量返回最优的 topK 条；重排失败退化为 RRF 召回顺序
                        List<RerankService.Result> ranked = rerankService.rerank(
                                rerankModel, request.getQuestion(), documents, topK);
                        for (RerankService.Result result : ranked) {
                            RagDtos.SourceReference candidate = rerankPool.get(result.index());
                            candidate.setScore(result.score());
                            candidate.setRerankScore(result.score());
                            resultSources.add(candidate);
                        }
                        // 重排结果日志：记录重排模型返回的候选与重排分（已按相关度排序），便于排查重排效果
                        log.info("知识库重排结果: knowledgeBaseId={}, rerankModel={}, count={}, items=[{}]",
                                knowledgeBase == null ? null : knowledgeBase.getId(),
                                rerankModel.getName(),
                                resultSources.size(),
                                String.join(", ", resultSources.stream()
                                        .map(RagService::describeRerankedChunk).toList()));
                        // 仅在确实拿到重排分时标记，避免多知识库场景下用重排阈值过滤未重排路的结果
                        resultReranked = resultReranked || !ranked.isEmpty();
                    } catch (Exception e) {
                        log.warn("重排失败，退化为 RRF 召回顺序: error={}", e.getMessage());
                        resultSources.addAll(fused);
                    }
                } else {
                    resultSources.addAll(fused);
                }
            } catch (Exception e) {
                if (e instanceof IllegalStateException state) throw state;
                throw new IllegalStateException("RAG 向量检索失败: " + e.getMessage(), e);
            }
        return new KnowledgeBaseSearchResult(resultSources, resultBestDenseByDocument,
                resultCandidateCount, resultReranked, resultRecallPoolSize);
    }

    /** 知识库检索结果（合并前的本地累积） */
    private record KnowledgeBaseSearchResult(List<RagDtos.SourceReference> sources,
            Map<String, Double> bestDenseByDocument, int candidateCount, boolean reranked,
            int recallPoolSize) {
    }

    private KnowledgeBaseSearchResult awaitKnowledgeBaseResult(CompletableFuture<KnowledgeBaseSearchResult> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) throw runtimeException;
            throw new IllegalStateException("RAG 向量检索失败: " + (cause == null ? "unknown" : cause.getMessage()), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("RAG 向量检索被中断", e);
        }
    }
}
