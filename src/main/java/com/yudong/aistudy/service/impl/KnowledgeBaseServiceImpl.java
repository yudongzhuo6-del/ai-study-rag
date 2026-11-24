package com.yudong.aistudy.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.KnowledgeBaseMapper;
import com.yudong.aistudy.model.dto.knowledgebase.KnowledgeBaseCreateDTO;
import com.yudong.aistudy.model.entity.KnowledgeBase;
import com.yudong.aistudy.security.CurrentUser;
import com.yudong.aistudy.service.KnowledgeBaseService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class KnowledgeBaseServiceImpl implements KnowledgeBaseService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final CurrentUser currentUser;

    public KnowledgeBaseServiceImpl(KnowledgeBaseMapper knowledgeBaseMapper, CurrentUser currentUser) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.currentUser = currentUser;
    }

    @Override
    public KnowledgeBase create(KnowledgeBaseCreateDTO dto) {
        Long userId = currentUser.requireUserId();
        if (dto == null || dto.getName() == null || dto.getName().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "Knowledge base name is required");
        }
        String name = dto.getName().strip();
        String description = dto.getDescription();
        if (name.codePointCount(0, name.length()) > 255
                || (description != null && description.codePointCount(0, description.length()) > 500)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST,
                    "Knowledge base name must not exceed 255 characters and description 500 characters");
        }

        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setName(name);
        knowledgeBase.setDescription(description);
        knowledgeBase.setUserId(userId);
        knowledgeBase.setCreateTime(LocalDateTime.now());
        knowledgeBaseMapper.insert(knowledgeBase);
        return knowledgeBase;
    }

    @Override
    public List<KnowledgeBase> listMine() {
        Long userId = currentUser.requireUserId();
        return knowledgeBaseMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getUserId, userId)
                .orderByDesc(KnowledgeBase::getId));
    }

    @Override
    public KnowledgeBase requireOwnedKnowledgeBase(Long knowledgeBaseId) {
        Long userId = currentUser.requireUserId();
        if (knowledgeBaseId == null || knowledgeBaseId <= 0) {
            throw notFound();
        }
        KnowledgeBase knowledgeBase = knowledgeBaseMapper.selectOne(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getId, knowledgeBaseId)
                .eq(KnowledgeBase::getUserId, userId));
        if (knowledgeBase == null) {
            throw notFound();
        }
        return knowledgeBase;
    }

    private BusinessException notFound() {
        return new BusinessException(HttpStatus.NOT_FOUND, "Knowledge base not found");
    }
}
