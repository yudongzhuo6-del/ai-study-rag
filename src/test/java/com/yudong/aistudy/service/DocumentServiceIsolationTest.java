package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentChunkMapper;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.DocumentStatus;
import com.yudong.aistudy.model.dto.document.DocumentAddDTO;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.rag.vectorindex.VectorIndexService;
import com.yudong.aistudy.security.CurrentUser;
import com.yudong.aistudy.service.impl.DocumentServiceImpl;
import com.yudong.aistudy.storage.ObjectStorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentServiceIsolationTest {
    @Mock DocumentMapper documentMapper;
    @Mock DocumentChunkMapper documentChunkMapper;
    @Mock VectorIndexService vectorIndexService;
    @Mock RedisCacheService redisCacheService;
    @Mock ObjectStorageService objectStorageService;
    @Mock CurrentUser currentUser;
    @Mock KnowledgeBaseService knowledgeBaseService;
    @Mock DocumentAccessService documentAccessService;
    @InjectMocks DocumentServiceImpl service;

    @Test
    void addOverridesForgedOwnerAndValidatesKnowledgeBase() {
        when(currentUser.requireUserId()).thenReturn(7L);
        DocumentAddDTO dto = new DocumentAddDTO();
        dto.setUserId(99L);
        dto.setKnowledgeBaseId(11L);
        service.add(dto);
        verify(knowledgeBaseService).requireOwnedKnowledgeBase(11L);
        ArgumentCaptor<Document> document = ArgumentCaptor.forClass(Document.class);
        verify(documentMapper).insert(document.capture());
        assertThat(document.getValue().getUserId()).isEqualTo(7L);
    }

    @Test
    void foreignKnowledgeBasePreventsInsert() {
        when(currentUser.requireUserId()).thenReturn(7L);
        when(knowledgeBaseService.requireOwnedKnowledgeBase(11L)).thenThrow(notFound());
        DocumentAddDTO dto = new DocumentAddDTO();
        dto.setKnowledgeBaseId(11L);
        assertThrows(BusinessException.class, () -> service.add(dto));
        verifyNoInteractions(documentMapper);
    }

    @Test
    void rejectedOwnershipPreventsAllDeleteSideEffects() {
        when(documentAccessService.requireOwnedDocument(1L)).thenThrow(notFound());
        assertThrows(BusinessException.class, () -> service.deleteById(1L));
        verifyNoInteractions(documentMapper, documentChunkMapper, vectorIndexService,
                redisCacheService, objectStorageService);
    }

    @Test
    void failedConditionalDeletePreventsCleanupEvenAfterSuccessfulRead() {
        Document document = owned(DocumentStatus.SUCCESS);
        when(documentAccessService.requireOwnedDocument(1L)).thenReturn(document);
        when(currentUser.requireUserId()).thenReturn(7L);
        BusinessException error = assertThrows(BusinessException.class, () -> service.deleteById(1L));
        assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        verify(documentMapper).deleteOwned(1L, 7L, 11L);
        verifyNoInteractions(documentChunkMapper, vectorIndexService, redisCacheService, objectStorageService);
    }

    @Test
    void pendingDocumentCannotBeDeleted() {
        when(documentAccessService.requireOwnedDocument(1L)).thenReturn(owned(DocumentStatus.PENDING));
        assertThat(assertThrows(BusinessException.class, () -> service.deleteById(1L)).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verifyNoInteractions(documentMapper, documentChunkMapper, vectorIndexService,
                redisCacheService, objectStorageService);
    }

    private Document owned(int status) {
        Document document = new Document();
        document.setId(1L);
        document.setUserId(7L);
        document.setKnowledgeBaseId(11L);
        document.setStatus(status);
        return document;
    }

    private BusinessException notFound() {
        return new BusinessException(HttpStatus.NOT_FOUND, "Document not found");
    }
}
