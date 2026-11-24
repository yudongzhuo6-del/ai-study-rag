package com.yudong.aistudy.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.EvalCaseMapper;
import com.yudong.aistudy.mapper.EvalDatasetMapper;
import com.yudong.aistudy.model.dto.eval.*;
import com.yudong.aistudy.model.entity.EvalCase;
import com.yudong.aistudy.model.entity.EvalDataset;
import com.yudong.aistudy.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EvalDatasetService {
    private final CurrentUser currentUser;
    private final KnowledgeBaseService knowledgeBases;
    private final DocumentAccessService documents;
    private final EvalDatasetMapper datasets;
    private final EvalCaseMapper cases;
    private final ObjectMapper json;

    public EvalDatasetService(CurrentUser currentUser, KnowledgeBaseService knowledgeBases,
                              DocumentAccessService documents, EvalDatasetMapper datasets,
                              EvalCaseMapper cases, ObjectMapper json) {
        this.currentUser = currentUser;
        this.knowledgeBases = knowledgeBases;
        this.documents = documents;
        this.datasets = datasets;
        this.cases = cases;
        this.json = json;
    }

    public EvalDataset createDataset(EvalDatasetCreateDTO dto) {
        Long userId = currentUser.requireUserId();
        validateDataset(dto);
        EvalDataset dataset = new EvalDataset();
        dataset.setUserId(userId);
        dataset.setName(dto.getName().strip());
        dataset.setDescription(dto.getDescription());
        dataset.setKnowledgeBaseId(dto.getKnowledgeBaseId());
        if (datasets.insertOwned(dataset) != 1) throw notFound();
        return requireDataset(dataset.getId());
    }

    public List<EvalDataset> listDatasets() {
        currentUser.requireUserId();
        return datasets.selectMine();
    }

    public EvalDataset requireDataset(Long id) {
        currentUser.requireUserId();
        EvalDataset dataset = id == null || id <= 0 ? null : datasets.selectOwned(id);
        if (dataset == null) throw notFound();
        return dataset;
    }

    @Transactional
    public EvalDataset updateDataset(Long id, EvalDatasetCreateDTO dto) {
        EvalDataset existing = lockDataset(id);
        validateDataset(dto);
        existing.setName(dto.getName().strip());
        existing.setDescription(dto.getDescription());
        existing.setKnowledgeBaseId(dto.getKnowledgeBaseId());
        if (datasets.updateOwned(existing) != 1) throw notFound();
        return requireDataset(id);
    }

    @Transactional
    public void deleteDataset(Long id) {
        lockDataset(id);
        // Keep evaluation history intact. Any failed parent deletion rolls back child deletions.
        cases.deleteByOwnedDataset(id);
        if (datasets.deleteOwned(id) != 1) {
            requireDataset(id);
            throw new BusinessException(HttpStatus.CONFLICT, "Dataset has evaluation history and cannot be deleted");
        }
    }

    @Transactional
    public EvalCase createCase(EvalCaseCreateDTO dto) {
        currentUser.requireUserId();
        if (dto == null) throw badRequest("Case is required");
        EvalDataset dataset = lockDataset(dto.getDatasetId());
        validateCase(dto.getQuestion(), dto.getQuestionType(), dto.getDifficulty(), dto.getGoldenChunks(), dataset);
        EvalCase evalCase = new EvalCase();
        evalCase.setDatasetId(dataset.getId());
        evalCase.setQuestion(dto.getQuestion());
        evalCase.setExpectedAnswer(dto.getExpectedAnswer());
        evalCase.setGoldenChunks(toJson(dto.getGoldenChunks()));
        evalCase.setRequiredKeywords(toJson(dto.getRequiredKeywords()));
        evalCase.setQuestionType(dto.getQuestionType());
        evalCase.setDifficulty(dto.getDifficulty());
        if (cases.insertOwned(evalCase) != 1) throw notFound();
        return requireCase(evalCase.getId());
    }

    public List<EvalCase> listCases(Long datasetId) {
        requireDataset(datasetId);
        return cases.selectByOwnedDataset(datasetId);
    }

    public EvalCase requireCase(Long id) {
        currentUser.requireUserId();
        EvalCase evalCase = id == null || id <= 0 ? null : cases.selectOwned(id);
        if (evalCase == null) throw notFound();
        return evalCase;
    }

    @Transactional
    public EvalCase updateCase(Long id, EvalCaseUpdateDTO dto) {
        EvalCase existing = requireCase(id);
        EvalDataset dataset = lockDataset(existing.getDatasetId());
        if (dto == null) throw badRequest("Case is required");
        validateCase(dto.getQuestion(), dto.getQuestionType(), dto.getDifficulty(), dto.getGoldenChunks(), dataset);
        if (dto.getEnabled() != null && dto.getEnabled() != 0 && dto.getEnabled() != 1) {
            throw badRequest("enabled must be 0 or 1");
        }
        existing.setQuestion(dto.getQuestion());
        existing.setExpectedAnswer(dto.getExpectedAnswer());
        existing.setGoldenChunks(toJson(dto.getGoldenChunks()));
        existing.setRequiredKeywords(toJson(dto.getRequiredKeywords()));
        existing.setQuestionType(dto.getQuestionType());
        existing.setDifficulty(dto.getDifficulty());
        if (dto.getEnabled() != null) existing.setEnabled(dto.getEnabled());
        if (cases.updateOwned(existing) != 1) throw notFound();
        return requireCase(id);
    }

    @Transactional
    public void deleteCase(Long id) {
        EvalCase existing = requireCase(id);
        lockDataset(existing.getDatasetId());
        if (cases.deleteOwned(id) != 1) {
            requireCase(id);
            throw new BusinessException(HttpStatus.CONFLICT, "Case has evaluation history and cannot be deleted");
        }
    }

    private EvalDataset lockDataset(Long id) {
        currentUser.requireUserId();
        EvalDataset dataset = id == null || id <= 0 ? null : datasets.lockOwned(id);
        if (dataset == null) throw notFound();
        return dataset;
    }

    private void validateDataset(EvalDatasetCreateDTO dto) {
        if (dto == null || dto.getName() == null || dto.getName().isBlank()) throw badRequest("Dataset name is required");
        if (length(dto.getName().strip()) > 128 || length(dto.getDescription()) > 512) {
            throw badRequest("Dataset name must not exceed 128 characters and description 512 characters");
        }
        if (dto.getKnowledgeBaseId() != null) knowledgeBases.requireOwnedKnowledgeBase(dto.getKnowledgeBaseId());
    }

    private void validateCase(String question, String type, String difficulty,
                              List<GoldenChunkDTO> golden, EvalDataset dataset) {
        if (question == null || question.isBlank()) throw badRequest("Case question is required");
        if (length(type) > 64 || length(difficulty) > 32) throw badRequest("Case type or difficulty is too long");
        if (golden == null) return;
        for (GoldenChunkDTO chunk : golden) {
            if (chunk == null || chunk.getDocumentId() == null || chunk.getChunkIndex() == null
                    || chunk.getChunkIndex() <= 0) throw badRequest("Golden chunks require a document ID and positive chunk index");
            var document = documents.requireOwnedDocument(chunk.getDocumentId());
            if (dataset.getKnowledgeBaseId() != null && !dataset.getKnowledgeBaseId().equals(document.getKnowledgeBaseId())) {
                throw badRequest("Golden document must belong to the dataset knowledge base");
            }
        }
    }

    private int length(String value) { return value == null ? 0 : value.codePointCount(0, value.length()); }

    private String toJson(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw badRequest("Invalid case JSON"); }
    }

    private BusinessException notFound() { return new BusinessException(HttpStatus.NOT_FOUND, "Evaluation resource not found"); }
    private BusinessException badRequest(String message) { return new BusinessException(HttpStatus.BAD_REQUEST, message); }
}
