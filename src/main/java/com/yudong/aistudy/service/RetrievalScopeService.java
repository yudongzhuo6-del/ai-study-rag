package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.DocumentStatus;
import com.yudong.aistudy.model.dto.retrieval.RetrieveFilter;
import com.yudong.aistudy.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.ArrayList;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yudong.aistudy.model.entity.DocumentChunk;
import com.yudong.aistudy.rag.retriever.RetrieverRequest;

/** Resolves request filters into database-verified, current-user retrieval scope. */
@Service
public class RetrievalScopeService {
    private final CurrentUser currentUser;
    private final KnowledgeBaseService knowledgeBaseService;
    private final DocumentAccessService documentAccessService;
    private final DocumentMapper documentMapper;

    public RetrievalScopeService(CurrentUser currentUser, KnowledgeBaseService knowledgeBaseService,
                                 DocumentAccessService documentAccessService, DocumentMapper documentMapper) {
        this.currentUser = currentUser;
        this.knowledgeBaseService = knowledgeBaseService;
        this.documentAccessService = documentAccessService;
        this.documentMapper = documentMapper;
    }

    public RetrieveFilter resolve(RetrieveFilter filter) {
        Long userId = currentUser.requireUserId();
        RetrieveFilter source = filter == null ? new RetrieveFilter() : filter;
        if (source.getStatus() != null && source.getStatus() != DocumentStatus.SUCCESS) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RAG retrieval only supports SUCCESS documents");
        }
        rejectNullIds(source.getKnowledgeBaseIds());
        rejectNullIds(source.getDocumentIds());
        List<Long> knowledgeBaseIds = source.effectiveKnowledgeBaseIds();
        List<Long> documentIds = source.effectiveDocumentIds();
        List<String> documentTypes = source.effectiveDocumentTypes();

        // Validate every explicitly requested resource before applying intersections or status filters.
        knowledgeBaseIds.forEach(knowledgeBaseService::requireOwnedKnowledgeBase);
        documentIds.forEach(documentAccessService::requireOwnedDocument);

        RetrieveFilter effective = new RetrieveFilter();
        effective.setUserId(userId);
        effective.setStatus(DocumentStatus.SUCCESS);
        effective.setKnowledgeBaseIds(knowledgeBaseIds);
        effective.setDocumentTypes(documentTypes);
        effective.setDocumentIds(documentMapper.selectOwnedSuccessIds(
                userId, knowledgeBaseIds, documentIds, documentTypes));
        return effective;
    }

    /** Lower-level callers must supply document IDs. Empty never means all documents. */
    public RetrieveFilter restrictDocuments(List<Long> documentIds, Long knowledgeBaseId) {
        RetrieveFilter source = new RetrieveFilter();
        source.setDocumentIds(documentIds);
        source.setKnowledgeBaseId(knowledgeBaseId);
        return restrict(source);
    }

    public RetrieveFilter restrict(RetrieveFilter filter) {
        currentUser.requireUserId();
        RetrieveFilter source = filter == null ? new RetrieveFilter() : filter;
        if (source.effectiveDocumentIds().isEmpty()) {
            // Still check explicit malformed IDs, ownership and status; do not resolve an unbounded scope.
            rejectNullIds(source.getDocumentIds());
            rejectNullIds(source.getKnowledgeBaseIds());
            if (source.getStatus() != null && source.getStatus() != DocumentStatus.SUCCESS) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "RAG retrieval only supports SUCCESS documents");
            }
            source.effectiveKnowledgeBaseIds().forEach(knowledgeBaseService::requireOwnedKnowledgeBase);
            RetrieveFilter empty = new RetrieveFilter();
            empty.setUserId(currentUser.requireUserId());
            empty.setDocumentIds(List.of());
            empty.setKnowledgeBaseIds(source.effectiveKnowledgeBaseIds());
            return empty;
        }
        return resolve(source);
    }

    public RetrieverRequest restrictRequest(RetrieverRequest request) {
        RetrieveFilter filter = request == null ? null : request.getFilter();
        if (filter == null && request != null && request.getDocumentId() != null) {
            filter = new RetrieveFilter();
            filter.setDocumentId(request.getDocumentId());
        }
        RetrieveFilter scope = restrict(filter);
        RetrieverRequest safe = new RetrieverRequest();
        if (request != null) org.springframework.beans.BeanUtils.copyProperties(request, safe);
        safe.setFilter(scope);
        safe.setDocumentId(null);
        return safe;
    }

    /** Defense in the SQL that actually reads chunk bodies/counts, including concurrent changes. */
    public LambdaQueryWrapper<DocumentChunk> chunkQuery(RetrieveFilter scope) {
        Long userId = currentUser.requireUserId();
        LambdaQueryWrapper<DocumentChunk> query = new LambdaQueryWrapper<>();
        List<Long> ids = scope == null ? List.of() : scope.effectiveDocumentIds();
        if (ids.isEmpty()) return query.apply("1 = 0");
        query.in(DocumentChunk::getDocumentId, ids);
        StringBuilder sql = new StringBuilder("EXISTS (SELECT 1 FROM document d JOIN knowledge_base k "
                + "ON k.id = d.knowledge_base_id WHERE d.id = document_chunk.document_id "
                + "AND d.user_id = {0} AND k.user_id = {0} AND d.status = 1");
        List<Object> parameters = new ArrayList<>();
        parameters.add(userId);
        appendIn(sql, parameters, "d.knowledge_base_id", scope.effectiveKnowledgeBaseIds());
        appendIn(sql, parameters, "d.type", scope.effectiveDocumentTypes());
        query.apply(sql.append(')').toString(), parameters.toArray());
        return query;
    }

    private void appendIn(StringBuilder sql, List<Object> parameters, String column, List<?> values) {
        if (values.isEmpty()) return;
        sql.append(" AND ").append(column).append(" IN (");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('{').append(parameters.size()).append('}');
            parameters.add(values.get(i));
        }
        sql.append(')');
    }

    private void rejectNullIds(List<Long> ids) {
        if (ids != null && ids.stream().anyMatch(java.util.Objects::isNull)) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "Resource not found");
        }
    }
}
