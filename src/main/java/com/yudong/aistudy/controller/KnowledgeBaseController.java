package com.yudong.aistudy.controller;

import com.yudong.aistudy.common.result.Result;
import com.yudong.aistudy.model.dto.knowledgebase.KnowledgeBaseCreateDTO;
import com.yudong.aistudy.model.entity.KnowledgeBase;
import com.yudong.aistudy.service.KnowledgeBaseService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/knowledge-base")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBaseService) {
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @PostMapping
    public Result<KnowledgeBase> create(@RequestBody KnowledgeBaseCreateDTO dto) {
        return Result.ok(knowledgeBaseService.create(dto));
    }

    @GetMapping("/list")
    public Result<List<KnowledgeBase>> list() {
        return Result.ok(knowledgeBaseService.listMine());
    }

    @GetMapping("/{id}")
    public Result<KnowledgeBase> detail(@PathVariable Long id) {
        return Result.ok(knowledgeBaseService.requireOwnedKnowledgeBase(id));
    }
}
