package com.yudong.aistudy.controller;

import org.springframework.http.HttpStatus;
import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.common.result.Result;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.model.vo.document.DocumentDeleteResultVO;
import com.yudong.aistudy.model.vo.document.DocumentProcessStatusVO;
import com.yudong.aistudy.service.DocumentAccessService;
import com.yudong.aistudy.service.DocumentProcessingService;
import com.yudong.aistudy.service.DocumentService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/document")
public class DocumentController {
    private final DocumentAccessService documentAccessService;
    private final DocumentService documentService;
    private final DocumentProcessingService documentProcessingService;

    public DocumentController(DocumentAccessService documentAccessService, DocumentService documentService,
                              DocumentProcessingService documentProcessingService) {
        this.documentAccessService = documentAccessService;
        this.documentService = documentService;
        this.documentProcessingService = documentProcessingService;
    }

    @GetMapping("/{id}/status")
    public Result<DocumentProcessStatusVO> status(@PathVariable Long id) {
        return Result.ok(documentProcessingService.getStatus(id));
    }

    @PostMapping("/{id}/retry")
    public Result<DocumentProcessStatusVO> retry(@PathVariable Long id) {
        return Result.ok(documentProcessingService.retry(id));
    }

    @GetMapping("/list")
    public Result<List<Document>> list(@RequestParam(required = false) Long knowledgeBaseId) {
        return Result.ok(documentAccessService.listMine(knowledgeBaseId));
    }

    @DeleteMapping("/delete/{id}")
    public Result<DocumentDeleteResultVO> delete(@PathVariable Long id) {
        return Result.ok(documentService.deleteById(id));
    }

    // Keep the retired route closed without binding client-supplied storage fields.
    @PostMapping("/add")
    public Result<Void> addDisabled() {
        throw new BusinessException(
                HttpStatus.NOT_FOUND, "Endpoint not found");
    }
}
