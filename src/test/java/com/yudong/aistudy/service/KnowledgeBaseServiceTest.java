package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.KnowledgeBaseMapper;
import com.yudong.aistudy.model.dto.knowledgebase.KnowledgeBaseCreateDTO;
import com.yudong.aistudy.model.entity.KnowledgeBase;
import com.yudong.aistudy.security.CurrentUser;
import com.yudong.aistudy.service.impl.KnowledgeBaseServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class KnowledgeBaseServiceTest {

    private KnowledgeBaseMapper mapper;
    private CurrentUser currentUser;
    private KnowledgeBaseService service;

    @BeforeEach
    void setUp() {
        mapper = mock(KnowledgeBaseMapper.class);
        currentUser = mock(CurrentUser.class);
        when(currentUser.requireUserId()).thenReturn(42L);
        service = new KnowledgeBaseServiceImpl(mapper, currentUser);
    }

    @Test
    void createsKnowledgeBaseWithServerIdentityAndTime() {
        KnowledgeBase result = service.create(dto("  My notes  ", "Description"));
        assertThat(result.getName()).isEqualTo("My notes");
        assertThat(result.getDescription()).isEqualTo("Description");
        assertThat(result.getUserId()).isEqualTo(42L);
        assertThat(result.getCreateTime()).isNotNull();
        verify(mapper).insert(result);
    }

    @Test
    void rejectsMissingBlankOrOverlongNameBeforeWriting() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(null));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(dto(null, null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(dto(" \t ", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(dto("a".repeat(256), null)));
        verifyNoInteractions(mapper);
    }

    @Test
    void checksDescriptionLimitAndAcceptsSchemaBoundaries() {
        assertStatus(HttpStatus.BAD_REQUEST, () -> service.create(dto("Notes", "x".repeat(501))));
        verifyNoInteractions(mapper);
        service.create(dto("a".repeat(255), "x".repeat(500)));
        verify(mapper).insert(any(KnowledgeBase.class));
    }

    @Test
    void rejectsUnauthenticatedServiceCallsBeforeAnyDatabaseAccess() {
        when(currentUser.requireUserId()).thenThrow(new BusinessException(HttpStatus.UNAUTHORIZED, "Authentication required"));
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.create(dto("Notes", null)));
        assertStatus(HttpStatus.UNAUTHORIZED, service::listMine);
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.requireOwnedKnowledgeBase(1L));
        verifyNoInteractions(mapper);
    }

    @Test
    void invalidAndMissingKnowledgeBaseIdsReturn404() {
        assertStatus(HttpStatus.NOT_FOUND, () -> service.requireOwnedKnowledgeBase(null));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.requireOwnedKnowledgeBase(0L));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.requireOwnedKnowledgeBase(-1L));
        verifyNoInteractions(mapper);
        assertStatus(HttpStatus.NOT_FOUND, () -> service.requireOwnedKnowledgeBase(999L));
    }

    private KnowledgeBaseCreateDTO dto(String name, String description) {
        KnowledgeBaseCreateDTO dto = new KnowledgeBaseCreateDTO();
        dto.setName(name);
        dto.setDescription(description);
        return dto;
    }

    private void assertStatus(HttpStatus expected, org.junit.jupiter.api.function.Executable action) {
        assertThat(assertThrows(BusinessException.class, action).getStatus()).isEqualTo(expected);
    }
}
