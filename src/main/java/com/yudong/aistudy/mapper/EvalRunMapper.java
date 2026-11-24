package com.yudong.aistudy.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yudong.aistudy.model.entity.EvalRun;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface EvalRunMapper extends BaseMapper<EvalRun> {
    @Select("SELECT r.* FROM eval_run r JOIN eval_dataset ds ON ds.id = r.dataset_id WHERE r.id = #{id} AND "
            + OWNER_SCOPE)
    EvalRun selectOwned(@Param("id") Long id, @Param("userId") Long userId);

    String OWNER_SCOPE = "r.user_id = #{userId} AND ds.user_id = #{userId} "
            + "AND (ds.knowledge_base_id IS NULL OR EXISTS (SELECT 1 FROM knowledge_base k "
            + "WHERE k.id = ds.knowledge_base_id AND k.user_id = #{userId}))";
}
