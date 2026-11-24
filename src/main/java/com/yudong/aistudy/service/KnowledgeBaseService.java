package com.yudong.aistudy.service;

import com.yudong.aistudy.model.dto.knowledgebase.KnowledgeBaseCreateDTO;
import com.yudong.aistudy.model.entity.KnowledgeBase;

import java.util.List;

public interface KnowledgeBaseService {

    KnowledgeBase create(KnowledgeBaseCreateDTO dto);

    List<KnowledgeBase> listMine();

    KnowledgeBase requireOwnedKnowledgeBase(Long knowledgeBaseId);
}
