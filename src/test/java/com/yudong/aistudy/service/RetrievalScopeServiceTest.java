package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.dto.retrieval.RetrieveFilter;
import com.yudong.aistudy.security.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class RetrievalScopeServiceTest {
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final KnowledgeBaseService knowledgeBases = mock(KnowledgeBaseService.class);
    private final DocumentAccessService documents = mock(DocumentAccessService.class);
    private final DocumentMapper mapper = mock(DocumentMapper.class);
    private final RetrievalScopeService service = new RetrievalScopeService(currentUser, knowledgeBases, documents, mapper);

    @BeforeEach
    void identity() {
        when(currentUser.requireUserId()).thenReturn(7L);
    }

    @Test
    void ignoresForgedUserAndDoesNotMutateInput() {
        RetrieveFilter input = new RetrieveFilter();
        input.setUserId(99L);
        when(mapper.selectOwnedSuccessIds(7L, List.of(), List.of(), List.of())).thenReturn(List.of(10L));
        RetrieveFilter result = service.resolve(input);
        assertThat(result.getUserId()).isEqualTo(7L);
        assertThat(result.getStatus()).isEqualTo(1);
        assertThat(result.getDocumentIds()).containsExactly(10L);
        assertThat(input.getUserId()).isEqualTo(99L);
        assertThat(input.getDocumentIds()).isNull();
    }

    @Test
    void validatesEverySingularAndArrayIdBeforeSelectingScope() {
        RetrieveFilter input = new RetrieveFilter();
        input.setKnowledgeBaseId(1L);
        input.setKnowledgeBaseIds(List.of(1L, 2L));
        input.setDocumentId(10L);
        input.setDocumentIds(List.of(10L, 20L));
        input.setDocumentTypes(List.of("txt", "md"));
        when(mapper.selectOwnedSuccessIds(7L, List.of(1L, 2L), List.of(10L, 20L), List.of("txt", "md")))
                .thenReturn(List.of(20L));
        assertThat(service.resolve(input).getDocumentIds()).containsExactly(20L);
        var order = inOrder(knowledgeBases, documents, mapper);
        order.verify(knowledgeBases).requireOwnedKnowledgeBase(1L);
        order.verify(knowledgeBases).requireOwnedKnowledgeBase(2L);
        order.verify(documents).requireOwnedDocument(10L);
        order.verify(documents).requireOwnedDocument(20L);
        order.verify(mapper).selectOwnedSuccessIds(7L, List.of(1L, 2L), List.of(10L, 20L), List.of("txt", "md"));
    }

    @Test
    void nullFilterStillRequiresCurrentIdentity() {
        when(mapper.selectOwnedSuccessIds(7L, List.of(), List.of(), List.of())).thenReturn(List.of());
        assertThat(service.resolve(null).getDocumentIds()).isEmpty();
        verify(currentUser).requireUserId();
    }

    @Test
    void unauthenticatedCallerCannotQueryDatabase() {
        when(currentUser.requireUserId()).thenThrow(new BusinessException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        assertThat(assertThrows(BusinessException.class, () -> service.resolve(null)).getStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(knowledgeBases, documents, mapper);
    }

    @Test
    void nonSuccessStatusCannotReachDatabase() {
        for (int status : new int[]{0, 2, 3, -1}) {
            RetrieveFilter input = new RetrieveFilter();
            input.setStatus(status);
            assertThat(assertThrows(BusinessException.class, () -> service.resolve(input)).getStatus())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        verifyNoInteractions(knowledgeBases, documents, mapper);
    }

    @Test
    void missingResourceStopsScopeSelection() {
        RetrieveFilter input = new RetrieveFilter();
        input.setDocumentIds(List.of(10L, 999L));
        when(documents.requireOwnedDocument(999L)).thenThrow(new BusinessException(HttpStatus.NOT_FOUND, "Document not found"));
        assertThrows(BusinessException.class, () -> service.resolve(input));
        verifyNoInteractions(mapper);
    }

    @Test
    void nullIdInExplicitArrayCannotBecomeUnrestrictedScope() {
        RetrieveFilter input = new RetrieveFilter();
        input.setDocumentIds(Arrays.asList((Long) null));
        assertThat(assertThrows(BusinessException.class, () -> service.resolve(input)).getStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
        verifyNoInteractions(mapper);
    }
}
