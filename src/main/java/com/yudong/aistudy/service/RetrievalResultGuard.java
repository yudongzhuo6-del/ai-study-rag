package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentChunkMapper;
import com.yudong.aistudy.model.dto.retrieval.RetrieveFilter;
import com.yudong.aistudy.model.dto.retrieval.RetrievedChunk;
import com.yudong.aistudy.model.entity.DocumentChunk;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RetrievalResultGuard {
    private final RetrievalScopeService scopes;
    private final DocumentChunkMapper mapper;

    public RetrievalResultGuard(RetrievalScopeService scopes, DocumentChunkMapper mapper) {
        this.scopes = scopes;
        this.mapper = mapper;
    }

    public List<RetrievedChunk> revalidate(List<RetrievedChunk> candidates, RetrieveFilter filter) {
        RetrieveFilter scope = scopes.restrict(filter);
        if (scope.effectiveDocumentIds().isEmpty() || candidates == null || candidates.isEmpty()) return new ArrayList<>();
        List<Long> ids = candidates.stream().filter(Objects::nonNull).map(RetrievedChunk::getChunk)
                .filter(Objects::nonNull).map(DocumentChunk::getId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return new ArrayList<>();
        var query = scopes.chunkQuery(scope).in(DocumentChunk::getId, ids);
        Map<Long, DocumentChunk> current = mapper.selectList(query).stream()
                .collect(Collectors.toMap(DocumentChunk::getId, chunk -> chunk));
        List<RetrievedChunk> safe = new ArrayList<>();
        for (RetrievedChunk candidate : candidates) {
            if (candidate == null || candidate.getChunk() == null) continue;
            DocumentChunk chunk = current.get(candidate.getChunk().getId());
            if (chunk == null) continue;
            RetrievedChunk copy = new RetrievedChunk();
            BeanUtils.copyProperties(candidate, copy);
            copy.setChunk(chunk); // Cached content/documentId is never authoritative.
            safe.add(copy);
        }
        return safe;
    }

    public void requireUnchanged(List<RetrievedChunk> chunks, RetrieveFilter scope) {
        List<RetrievedChunk> current = revalidate(chunks, scope);
        if (current.size() != chunks.size()) throw changed();
        for (int i = 0; i < chunks.size(); i++) {
            DocumentChunk before = chunks.get(i).getChunk(), after = current.get(i).getChunk();
            if (!Objects.equals(before.getDocumentId(), after.getDocumentId())
                    || !Objects.equals(before.getContent(), after.getContent())) throw changed();
        }
    }

    private BusinessException changed() {
        return new BusinessException(HttpStatus.NOT_FOUND, "Retrieval source no longer available");
    }
}
