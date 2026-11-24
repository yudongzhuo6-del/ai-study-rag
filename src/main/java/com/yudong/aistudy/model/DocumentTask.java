package com.yudong.aistudy.model;

import com.yudong.aistudy.model.entity.Document;

/** Immutable database-derived identity; never carries an HTTP SecurityContext. */
public record DocumentTask(Long documentId, Long userId, Long knowledgeBaseId,
                           String objectKey, String token) {
    public static DocumentTask from(Document document, String token) {
        return new DocumentTask(document.getId(), document.getUserId(), document.getKnowledgeBaseId(),
                document.resolveObjectKey(), token);
    }
}
