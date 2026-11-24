package com.yudong.aistudy.rag.retriever;

import com.yudong.aistudy.config.properties.VectorIndexProperties;
import com.yudong.aistudy.model.dto.retrieval.RetrievedChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@Primary
public class VectorRetrieverRouterServiceImpl implements VectorRetrieverService {

    private static final Logger log = LoggerFactory.getLogger(VectorRetrieverRouterServiceImpl.class);

    private final InMemoryVectorRetrieverServiceImpl inMemoryVectorRetrieverService;

    private final IndexedVectorRetrieverServiceImpl indexedVectorRetrieverService;

    private final VectorIndexProperties vectorIndexProperties;
    private final com.yudong.aistudy.service.RetrievalScopeService scopes;

    public VectorRetrieverRouterServiceImpl(InMemoryVectorRetrieverServiceImpl inMemoryVectorRetrieverService,
                                            IndexedVectorRetrieverServiceImpl indexedVectorRetrieverService,
                                            VectorIndexProperties vectorIndexProperties, com.yudong.aistudy.service.RetrievalScopeService scopes) {
        this.inMemoryVectorRetrieverService = inMemoryVectorRetrieverService;
        this.indexedVectorRetrieverService = indexedVectorRetrieverService;
        this.vectorIndexProperties = vectorIndexProperties;
        this.scopes = scopes;
    }

    @Override
    public List<RetrievedChunk> retrieveTopK(RetrieverRequest request) {
        request = scopes.restrictRequest(request);
        if (request.getFilter().effectiveDocumentIds().isEmpty()) return java.util.List.of();
        if (!vectorIndexProperties.isEnabled()) {
            log.info("Vector retrieve route: {}", VectorRetrieveSource.IN_MEMORY);
            return inMemoryVectorRetrieverService.retrieveTopK(request);
        }

        try {
            List<RetrievedChunk> results = indexedVectorRetrieverService.retrieveTopK(request);
            log.info("Vector retrieve route: {}, resultCount={}", VectorRetrieveSource.QDRANT, results.size());
            return results;
        } catch (com.yudong.aistudy.common.exception.BusinessException
                 | org.springframework.security.core.AuthenticationException
                 | org.springframework.security.access.AccessDeniedException e) {
            throw e;
        } catch (org.springframework.web.client.RestClientException e) {
            if (e instanceof org.springframework.web.client.HttpClientErrorException http
                    && (http.getStatusCode().value() == 401 || http.getStatusCode().value() == 403)) {
                throw e;
            }
            log.warn("Vector retrieve route: QDRANT failed, fallback to IN_MEMORY.", e);
            return inMemoryVectorRetrieverService.retrieveTopK(request);
        }
    }
}
