package com.yudong.aistudy.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yudong.aistudy.model.entity.EvalCaseResult;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface EvalCaseResultMapper extends BaseMapper<EvalCaseResult> {
    @Select("SELECT cr.* FROM eval_case_result cr JOIN eval_run r ON r.id = cr.run_id "
            + "JOIN eval_dataset ds ON ds.id = r.dataset_id WHERE r.id = #{id} AND "
            + EvalRunMapper.OWNER_SCOPE + " ORDER BY cr.id")
    java.util.List<EvalCaseResult> selectOwnedResults(@Param("id") Long id, @Param("userId") Long userId);
}
