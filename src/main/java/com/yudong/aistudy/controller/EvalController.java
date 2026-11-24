package com.yudong.aistudy.controller;

import com.yudong.aistudy.common.result.Result;
import com.yudong.aistudy.service.EvalRunAccessService;
import com.yudong.aistudy.model.dto.eval.EvalCaseCreateDTO;
import com.yudong.aistudy.model.dto.eval.EvalDatasetCreateDTO;
import com.yudong.aistudy.model.dto.eval.EvalRunCreateDTO;
import com.yudong.aistudy.model.entity.EvalCase;
import com.yudong.aistudy.model.entity.EvalCaseResult;
import com.yudong.aistudy.model.entity.EvalDataset;
import com.yudong.aistudy.model.vo.eval.EvalRunDiagnosisVO;
import com.yudong.aistudy.model.vo.eval.EvalRunSummaryVO;
import com.yudong.aistudy.service.EvalDiagnosisService;
import com.yudong.aistudy.service.EvalRunService;
import com.yudong.aistudy.service.EvalDatasetService;
import com.yudong.aistudy.model.dto.eval.EvalCaseUpdateDTO;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/eval")
public class EvalController {

    private final EvalRunService evalRunService;

    private final EvalDiagnosisService evalDiagnosisService;

    private final EvalRunAccessService runAccess;
    private final EvalDatasetService datasets;

    public EvalController(EvalRunService evalRunService, EvalDiagnosisService evalDiagnosisService,
                          EvalRunAccessService runAccess, EvalDatasetService datasets) {
        this.evalRunService = evalRunService;
        this.evalDiagnosisService = evalDiagnosisService;
        this.runAccess = runAccess;
        this.datasets = datasets;
    }

    @PostMapping("/datasets")
    public Result<EvalDataset> createDataset(@RequestBody EvalDatasetCreateDTO dto) {
        return Result.ok(datasets.createDataset(dto));
    }

    @GetMapping("/datasets")
    public Result<List<EvalDataset>> listDatasets() { return Result.ok(datasets.listDatasets()); }

    @GetMapping("/datasets/{datasetId}")
    public Result<EvalDataset> dataset(@PathVariable Long datasetId) { return Result.ok(datasets.requireDataset(datasetId)); }

    @PutMapping("/datasets/{datasetId}")
    public Result<EvalDataset> updateDataset(@PathVariable Long datasetId, @RequestBody EvalDatasetCreateDTO dto) {
        return Result.ok(datasets.updateDataset(datasetId, dto));
    }

    @DeleteMapping("/datasets/{datasetId}")
    public Result<Void> deleteDataset(@PathVariable Long datasetId) {
        datasets.deleteDataset(datasetId);
        return Result.ok();
    }

    @PostMapping("/cases")
    public Result<EvalCase> createCase(@RequestBody EvalCaseCreateDTO dto) { return Result.ok(datasets.createCase(dto)); }

    @GetMapping("/datasets/{datasetId}/cases")
    public Result<List<EvalCase>> listCases(@PathVariable Long datasetId) { return Result.ok(datasets.listCases(datasetId)); }

    @GetMapping("/cases/{caseId}")
    public Result<EvalCase> evalCase(@PathVariable Long caseId) { return Result.ok(datasets.requireCase(caseId)); }

    @PutMapping("/cases/{caseId}")
    public Result<EvalCase> updateCase(@PathVariable Long caseId, @RequestBody EvalCaseUpdateDTO dto) {
        return Result.ok(datasets.updateCase(caseId, dto));
    }

    @DeleteMapping("/cases/{caseId}")
    public Result<Void> deleteCase(@PathVariable Long caseId) {
        datasets.deleteCase(caseId);
        return Result.ok();
    }

    @PostMapping("/runs")
    public Result<EvalRunSummaryVO> run(@RequestBody EvalRunCreateDTO dto) {
        return Result.ok(evalRunService.run(dto));
    }

    @GetMapping("/runs/{runId}/results")
    public Result<List<EvalCaseResult>> listResults(@PathVariable Long runId) {
        return Result.ok(runAccess.listResults(runId));
    }

    @GetMapping("/runs/{runId}/diagnosis")
    public Result<EvalRunDiagnosisVO> diagnose(@PathVariable Long runId) {
        return Result.ok(evalDiagnosisService.diagnose(runId));
    }

}
