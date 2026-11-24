package com.yudong.aistudy.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yudong.aistudy.model.DocumentTask;
import java.util.ArrayList;
import com.yudong.aistudy.config.properties.ChunkDedupProperties;
import com.yudong.aistudy.mapper.DocumentChunkMapper;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.DocumentStatus;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.model.entity.DocumentChunk;
import com.yudong.aistudy.rag.chunk.ChunkDedupService;
import com.yudong.aistudy.rag.embedding.EmbeddingService;
import com.yudong.aistudy.rag.parser.TextParser;
import com.yudong.aistudy.rag.split.SemanticTextSplitterService;
import com.yudong.aistudy.rag.vector.VectorUtils;
import com.yudong.aistudy.rag.vectorindex.VectorIndexService;
import com.yudong.aistudy.service.DocumentChunkService;
import com.yudong.aistudy.service.RedisCacheService;
import com.yudong.aistudy.storage.ObjectStorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.util.List;

@Service
public class DocumentChunkServiceImpl implements DocumentChunkService {

    private static final Logger log = LoggerFactory.getLogger(DocumentChunkServiceImpl.class);

    private static final int REUSABLE_CHUNK_QUERY_LIMIT = 20;

    private static final String RETRIEVE_CACHE_PREFIX = "rag:retrieve:kb:";

    private static final String BM25_CACHE_PREFIX = "rag:bm25:kb:";

    @Autowired
    private DocumentChunkMapper chunkMapper;

    @Autowired
    private DocumentMapper documentMapper;

    @Autowired
    private EmbeddingService embeddingService;

    @Autowired
    private SemanticTextSplitterService semanticTextSplitterService;

    @Autowired
    private ChunkDedupService chunkDedupService;

    @Autowired
    private ChunkDedupProperties chunkDedupProperties;

    @Autowired
    private VectorIndexService vectorIndexService;

    @Autowired
    private RedisCacheService redisCacheService;

    @Autowired
    private ObjectStorageService objectStorageService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Override
    public void processDocument(DocumentTask task) {
        try {
            Document current = requireActive(task);
            String content;
            try (InputStream input = objectStorageService.download(task.objectKey())) {
                content = TextParser.parse(input, current.getName());
            }
            List<String> chunks = chunkDedupService.dedup(semanticTextSplitterService.split(content));
            List<DocumentChunk> prepared = new ArrayList<>();
            int index = 1;
            for (String chunk : chunks) {
                requireActive(task);
                String hash = chunkDedupService.calculateHash(chunk);
                DocumentChunk reused = findReusableChunk(current, chunk, hash);
                String vector = reused == null ? embeddingService.embed(chunk) : reused.getVectorId();
                requireActive(task);
                DocumentChunk entity = new DocumentChunk();
                entity.setDocumentId(task.documentId());
                entity.setContent(chunk);
                entity.setChunkIndex(index++);
                entity.setContentHash(hash);
                entity.setVectorId(vector);
                prepared.add(entity);
            }
            publish(task, prepared);
            clearCacheQuietly(current);
        } catch (StaleTaskException e) {
            log.info("Document task no longer owns its attempt; stopped, documentId={}", task.documentId());
        } catch (Exception e) {
            failTask(task, e);
            log.error("Failed to process document, documentId={}", task.documentId(), e);
        }
    }

    private Document requireActive(DocumentTask task) {
        Document document = documentMapper.selectActiveTask(task);
        if (document == null) throw new StaleTaskException();
        return document;
    }

    private void publish(DocumentTask task, List<DocumentChunk> chunks) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (documentMapper.lockActiveTask(task) == null) throw new StaleTaskException();
            deleteChunksByDocumentId(task.documentId());
            vectorIndexService.deleteByDocumentId(task.documentId());
            for (DocumentChunk entity : chunks) {
                chunkMapper.insert(entity);
                vectorIndexService.upsertChunk(entity, VectorUtils.parseVector(entity.getVectorId()));
            }
            if (documentMapper.transitionTask(task, DocumentStatus.PROCESSING, DocumentStatus.SUCCESS, null) != 1) {
                throw new StaleTaskException();
            }
        });
    }

    private void failTask(DocumentTask task, Exception failure) {
        try {
            // Publication has rolled back. Re-lock and recheck the attempt before external cleanup;
            // a deadlock may have released the original locks before control returned to Java.
            Document failed = new TransactionTemplate(transactionManager).execute(status -> {
                Document document = documentMapper.lockActiveTask(task);
                if (document == null) return null; // Never clean up or overwrite a newer attempt.
                deleteChunksByDocumentId(task.documentId());
                deleteVectorIndexByDocumentIdQuietly(task.documentId());
                if (documentMapper.transitionTask(task, DocumentStatus.PROCESSING,
                        DocumentStatus.FAILED, summarizeError(failure)) != 1) throw new StaleTaskException();
                return document;
            });
            if (failed != null) clearCacheQuietly(failed);
        } catch (Exception cleanupFailure) {
            log.error("Document failure cleanup could not finish; recovery required, documentId={}",
                    task.documentId(), cleanupFailure);
        }
    }

    private void clearCacheQuietly(Document document) {
        try {
            clearRetrieveCache(document, "document processing completed");
        } catch (RuntimeException e) {
            // Cache outages must not turn an already committed SUCCESS into FAILED.
            log.warn("Document cache invalidation failed, documentId={}", document.getId(), e);
        }
    }

    private static class StaleTaskException extends RuntimeException {}

    private void clearRetrieveCache(Document document, String reason) {//清除redis缓存
        if (document == null || document.getKnowledgeBaseId() == null) {
            log.info("Retrieve cache clear skipped: reason={}, knowledgeBaseId is null", reason);
            return;
        }

        Long knowledgeBaseId = document.getKnowledgeBaseId();
        long deletedCount = redisCacheService.deleteByPrefix(buildRetrieveCachePrefix(knowledgeBaseId));
        long bm25DeletedCount = redisCacheService.deleteByPrefix(buildBm25CachePrefix(knowledgeBaseId));
        log.info(
                "Knowledge base cache cleared: reason={}, knowledgeBaseId={}, retrieveDeletedCount={}, bm25DeletedCount={}",
                reason,
                knowledgeBaseId,
                deletedCount,
                bm25DeletedCount
        );
    }

    private String buildRetrieveCachePrefix(Long knowledgeBaseId) {
        return RETRIEVE_CACHE_PREFIX + knowledgeBaseId + ":";
    }

    private String buildBm25CachePrefix(Long knowledgeBaseId) {
        return BM25_CACHE_PREFIX + knowledgeBaseId + ":";
    }

    private String summarizeError(Exception exception) {
        String message = exception.getMessage();
        String summary = exception.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
        return summary.length() <= 1000 ? summary : summary.substring(0, 1000);
    }

    private void deleteChunksByDocumentId(Long documentId) {
        if (documentId == null) {
            return;
        }

        LambdaQueryWrapper<DocumentChunk> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(DocumentChunk::getDocumentId, documentId);
        chunkMapper.delete(queryWrapper);
    }

    private void deleteVectorIndexByDocumentIdQuietly(Long documentId) {
        try {
            vectorIndexService.deleteByDocumentId(documentId);
        } catch (Exception e) {
            log.warn("Failed to clean document vectors from vector index, documentId={}", documentId, e);
        }
    }

    private DocumentChunk findReusableChunk(Document currentDocument, String chunk, String contentHash) {
        if (!chunkDedupProperties.isEnabled()
                || !chunkDedupProperties.isCrossDocumentEnabled()
                || currentDocument == null
                || chunk == null
                || chunk.trim().length() < chunkDedupProperties.getMinLength()
                || contentHash == null
                || contentHash.trim().isEmpty()) {
            return null;
        }

        if (currentDocument == null || currentDocument.getKnowledgeBaseId() == null) {
            return null;
        }

        LambdaQueryWrapper<DocumentChunk> chunkQueryWrapper = new LambdaQueryWrapper<>();
        chunkQueryWrapper.eq(DocumentChunk::getContentHash, contentHash)
                .ne(DocumentChunk::getDocumentId, currentDocument.getId())
                .apply("document_id IN (SELECT id FROM document WHERE user_id = {0} AND knowledge_base_id = {1} AND status = 1)",
                        currentDocument.getUserId(), currentDocument.getKnowledgeBaseId())
                .isNotNull(DocumentChunk::getVectorId)
                .last("LIMIT " + REUSABLE_CHUNK_QUERY_LIMIT);

        List<DocumentChunk> candidates = chunkMapper.selectList(chunkQueryWrapper);
        for (DocumentChunk candidate : candidates) {
            Document sourceDocument = documentMapper.selectById(candidate.getDocumentId());
            if (sourceDocument == null) {
                continue;
            }

            boolean sameKnowledgeBase = currentDocument.getKnowledgeBaseId().equals(sourceDocument.getKnowledgeBaseId());
            boolean sourceReady = sourceDocument.getStatus() != null
                    && sourceDocument.getStatus() == DocumentStatus.SUCCESS;
            if (sameKnowledgeBase && sourceReady && currentDocument.getUserId().equals(sourceDocument.getUserId())) {
                return candidate;
            }
        }

        return null;
    }
}
