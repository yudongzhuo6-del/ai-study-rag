package com.yudong.aistudy.service;

import com.yudong.aistudy.common.exception.BusinessException;
import com.yudong.aistudy.mapper.EvalCaseResultMapper;
import com.yudong.aistudy.mapper.EvalRunMapper;
import com.yudong.aistudy.model.entity.EvalCaseResult;
import com.yudong.aistudy.model.entity.EvalRun;
import com.yudong.aistudy.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EvalRunAccessService {
    private final CurrentUser currentUser;
    private final EvalRunMapper runs;
    private final EvalCaseResultMapper results;

    public EvalRunAccessService(CurrentUser currentUser, EvalRunMapper runs, EvalCaseResultMapper results) {
        this.currentUser = currentUser;
        this.runs = runs;
        this.results = results;
    }

    public EvalRun requireRun(Long id) {
        EvalRun run = runs.selectOwned(id, currentUser.requireUserId());
        if (run == null) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "Evaluation resource not found");
        }
        return run;
    }

    public List<EvalCaseResult> listResults(Long id) {
        requireRun(id);
        return results.selectOwnedResults(id, currentUser.requireUserId());
    }
}
