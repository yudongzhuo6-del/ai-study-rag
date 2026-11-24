package com.yudong.aistudy.service;

import com.yudong.aistudy.model.DocumentTask;
import java.util.UUID;
import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.DocumentStatus;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.model.vo.document.DocumentProcessStatusVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.concurrent.Executor;

@Service
public class DocumentProcessingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingService.class);
    private static final String QUEUE_FULL_ERROR = "Document processing queue is full; retry later";

    private final Executor documentTaskExecutor;
    private final DocumentMapper documentMapper;
    private final DocumentChunkService documentChunkService;
    private final DocumentAccessService documentAccessService;

    public DocumentProcessingService(@Qualifier("documentTaskExecutor") Executor documentTaskExecutor,
                                     DocumentMapper documentMapper,
                                     DocumentChunkService documentChunkService, DocumentAccessService documentAccessService) {
        this.documentTaskExecutor = documentTaskExecutor;
        this.documentMapper = documentMapper;
        this.documentChunkService = documentChunkService;
        this.documentAccessService = documentAccessService;
    }

    public boolean submit(Long documentId) {
        Document document = documentMapper.selectProcessable(documentId);
        if (!validSource(document) || document.getStatus() != DocumentStatus.PENDING) {
            return false;
        }
        DocumentTask task = DocumentTask.from(document, UUID.randomUUID().toString());
        if (documentMapper.reserveTask(task) != 1) return false;
        return enqueue(task);
    }

    private boolean enqueue(DocumentTask task) {
        try {
            documentTaskExecutor.execute(() -> processPendingDocument(task));
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            documentMapper.transitionTask(task, DocumentStatus.PENDING, DocumentStatus.FAILED, QUEUE_FULL_ERROR);
            log.warn("Document processing task rejected, documentId={}", task.documentId(), e);
            return false;
        }
    }

    private boolean validSource(Document document) {
        return document != null && document.getStatus() != null && document.getUserId() != null
                && document.getUserId() > 0 && document.getKnowledgeBaseId() != null
                && document.resolveObjectKey() != null && !document.resolveObjectKey().isBlank();
    }

    public DocumentProcessStatusVO getStatus(Long documentId) {
        return toStatusVO(documentAccessService.requireOwnedDocument(documentId));
    }

    public DocumentProcessStatusVO retry(Long documentId) {
        Document document = documentAccessService.requireOwnedDocument(documentId);
        if (document.getStatus() == null || document.getStatus() != DocumentStatus.FAILED) {
            throw new BusinessException(HttpStatus.CONFLICT, "Only failed documents can be retried");
        }

        if (documentMapper.retryOwned(documentId, document.getUserId(), document.getKnowledgeBaseId()) != 1) {
            documentAccessService.requireOwnedDocument(documentId);
            throw new BusinessException(HttpStatus.CONFLICT, "Document status changed; refresh and retry");
        }
        submit(documentId);
        return toStatusVO(documentAccessService.requireOwnedDocument(documentId));
    }

    public void recover(Document snapshot) {
        if (snapshot == null || snapshot.getId() == null || snapshot.getStatus() == null) return;
        if (snapshot.getStatus() != DocumentStatus.PENDING && snapshot.getStatus() != DocumentStatus.PROCESSING) return;
        Document current = documentMapper.selectProcessable(snapshot.getId());
        if (!validSource(current)) return;
        DocumentTask task = DocumentTask.from(current, UUID.randomUUID().toString());
        // Compare the recovery scan's generation and status, so a stale scan cannot reset a newer task.
        if (documentMapper.replaceTask(task, snapshot.getProcessToken(), snapshot.getStatus()) == 1) {
            enqueue(task);
        }
    }

    private void processPendingDocument(DocumentTask task) {
        if (documentMapper.transitionTask(task, DocumentStatus.PENDING, DocumentStatus.PROCESSING, null) != 1) {
            log.info("Stale or already claimed document task skipped, documentId={}", task.documentId());
            return;
        }
        documentChunkService.processDocument(task);
    }

    private DocumentProcessStatusVO toStatusVO(Document document) {
        DocumentProcessStatusVO result = new DocumentProcessStatusVO();
        result.setDocumentId(document.getId());
        result.setStatus(document.getStatus());
        result.setStatusName(statusName(document.getStatus()));
        result.setProcessError(document.getProcessError());
        result.setUpdateTime(document.getUpdateTime());
        return result;
    }

    private String statusName(Integer status) {
        if (status == null) return "UNKNOWN";
        return switch (status) {
            case DocumentStatus.PENDING -> "PENDING";
            case DocumentStatus.SUCCESS -> "SUCCESS";
            case DocumentStatus.FAILED -> "FAILED";
            case DocumentStatus.PROCESSING -> "PROCESSING";
            default -> "UNKNOWN";
        };
    }
}
