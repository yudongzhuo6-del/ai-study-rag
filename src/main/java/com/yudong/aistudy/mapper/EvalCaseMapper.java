package com.yudong.aistudy.mapper;

import com.yudong.aistudy.mapper.provider.EvalDataSqlProvider;
import com.yudong.aistudy.model.entity.EvalCase;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface EvalCaseMapper {
    @SelectProvider(type=EvalDataSqlProvider.class, method="selectCase")
    EvalCase selectOwned(@Param("id") Long id);

    @SelectProvider(type=EvalDataSqlProvider.class, method="listCases")
    List<EvalCase> selectByOwnedDataset(@Param("datasetId") Long datasetId);

    @SelectProvider(type=EvalDataSqlProvider.class, method="enabledCases")
    List<EvalCase> selectEnabledByOwnedDataset(@Param("datasetId") Long datasetId);

    @InsertProvider(type=EvalDataSqlProvider.class, method="insertCase")
    @Options(useGeneratedKeys=true, keyProperty="evalCase.id", keyColumn="id")
    int insertOwned(@Param("evalCase") EvalCase evalCase);

    @UpdateProvider(type=EvalDataSqlProvider.class, method="updateCase")
    int updateOwned(@Param("evalCase") EvalCase evalCase);

    @DeleteProvider(type=EvalDataSqlProvider.class, method="deleteCase")
    int deleteOwned(@Param("id") Long id);

    @DeleteProvider(type=EvalDataSqlProvider.class, method="deleteDatasetCases")
    int deleteByOwnedDataset(@Param("datasetId") Long datasetId);
}
