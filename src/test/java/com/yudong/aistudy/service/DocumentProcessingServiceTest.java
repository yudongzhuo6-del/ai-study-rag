package com.yudong.aistudy.service;

import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.DocumentTask;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class DocumentProcessingServiceTest {
    private final DocumentMapper mapper = mock(DocumentMapper.class);
    private final DocumentChunkService chunks = mock(DocumentChunkService.class);
    private final DocumentAccessService access = mock(DocumentAccessService.class);

    @Test
    void acceptedTaskClaimsBeforeProcessing() {
        Document document = document(0);
        when(mapper.selectProcessable(1L)).thenReturn(document);
        when(mapper.reserveTask(any())).thenReturn(1);
        when(mapper.transitionTask(any(), eq(0), eq(3), isNull())).thenReturn(1);
        assertThat(service(Runnable::run).submit(1L)).isTrue();
        verify(chunks).processDocument(argThat(task -> task.documentId() == 1L && task.userId() == 7L
                && task.knowledgeBaseId() == 10L && task.token() != null));
    }

    @Test
    void rejectedQueueFailsOnlyReservedAttempt() {
        when(mapper.selectProcessable(1L)).thenReturn(document(0));
        when(mapper.reserveTask(any())).thenReturn(1);
        assertThat(service(command -> { throw new RejectedExecutionException(); }).submit(1L)).isFalse();
        verify(mapper).transitionTask(any(DocumentTask.class), eq(0), eq(2), contains("queue is full"));
        verifyNoInteractions(chunks);
    }

    @Test
    void missingOrInvalidStateNeverEnqueues() {
        Executor executor = mock(Executor.class);
        assertThat(service(executor).submit(1L)).isFalse();
        when(mapper.selectProcessable(1L)).thenReturn(document(1));
        assertThat(service(executor).submit(1L)).isFalse();
        verifyNoInteractions(executor, chunks);
    }

    @Test
    void failedReservationOrClaimCannotProcess() {
        when(mapper.selectProcessable(1L)).thenReturn(document(0));
        assertThat(service(Runnable::run).submit(1L)).isFalse();
        when(mapper.reserveTask(any())).thenReturn(1);
        assertThat(service(Runnable::run).submit(1L)).isTrue();
        verifyNoInteractions(chunks);
    }

    @Test
    void retryRequiresFailedOwnedDocument() {
        when(access.requireOwnedDocument(1L)).thenReturn(document(1));
        assertThrows(BusinessException.class, () -> service(Runnable::run).retry(1L));
        verifyNoInteractions(mapper, chunks);
    }

    @Test
    void failedConditionalRetryNeverSubmitsTask() {
        when(access.requireOwnedDocument(1L)).thenReturn(document(2));
        Executor executor = mock(Executor.class);
        assertThrows(BusinessException.class, () -> service(executor).retry(1L));
        verify(mapper).retryOwned(1L, 7L, 10L);
        verifyNoInteractions(executor, chunks);
    }

    @Test
    void retryReservesNewAttempt() {
        when(access.requireOwnedDocument(1L)).thenReturn(document(2), document(0));
        when(mapper.retryOwned(1L, 7L, 10L)).thenReturn(1);
        when(mapper.selectProcessable(1L)).thenReturn(document(0));
        when(mapper.reserveTask(any())).thenReturn(1);
        Executor executor = mock(Executor.class);
        assertThat(service(executor).retry(1L).getStatus()).isZero();
        verify(executor).execute(any());
    }

    @Test
    void staleRecoveryScanCannotEnqueueAnotherGeneration() {
        Document snapshot = document(3);
        snapshot.setProcessToken("old");
        when(mapper.selectProcessable(1L)).thenReturn(snapshot);
        Executor executor = mock(Executor.class);
        service(executor).recover(snapshot);
        verify(mapper).replaceTask(any(), eq("old"), eq(3));
        verifyNoInteractions(executor, chunks);
    }

    private DocumentProcessingService service(Executor executor) {
        return new DocumentProcessingService(executor, mapper, chunks, access);
    }

    private Document document(int status) {
        Document document = new Document();
        document.setId(1L);
        document.setUserId(7L);
        document.setKnowledgeBaseId(10L);
        document.setStatus(status);
        document.setObjectKey("documents/7/10/test.txt");
        return document;
    }
}
