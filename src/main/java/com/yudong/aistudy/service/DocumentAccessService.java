package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.List;

/** Request-side authorization; background processing does not depend on SecurityContext. */
@Service
public class DocumentAccessService {
    private final DocumentMapper mapper;
    private final CurrentUser currentUser;
    private final KnowledgeBaseService knowledgeBaseService;

    public DocumentAccessService(DocumentMapper mapper, CurrentUser currentUser,
                                 KnowledgeBaseService knowledgeBaseService) {
        this.mapper = mapper;
        this.currentUser = currentUser;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    public Document requireOwnedDocument(Long id) {
        Long userId = currentUser.requireUserId();
        Document document = id == null || id <= 0 ? null : mapper.selectOwned(id, userId);
        if (document == null) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "Document not found");
        }
        return document;
    }

    public List<Document> listMine(Long knowledgeBaseId) {
        Long userId = currentUser.requireUserId();
        if (knowledgeBaseId != null) {
            knowledgeBaseService.requireOwnedKnowledgeBase(knowledgeBaseId);
        }
        return mapper.selectOwnedList(userId, knowledgeBaseId);
    }
}
