package com.yudong.aistudy.mapper;

import com.yudong.aistudy.mapper.provider.EvalDataSqlProvider;
import com.yudong.aistudy.model.entity.EvalDataset;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface EvalDatasetMapper {
    @SelectProvider(type=EvalDataSqlProvider.class, method="selectDataset")
    EvalDataset selectOwned(@Param("id") Long id);

    @SelectProvider(type=EvalDataSqlProvider.class, method="lockDataset")
    EvalDataset lockOwned(@Param("id") Long id);

    @SelectProvider(type=EvalDataSqlProvider.class, method="listDatasets")
    List<EvalDataset> selectMine();

    @InsertProvider(type=EvalDataSqlProvider.class, method="insertDataset")
    @Options(useGeneratedKeys=true, keyProperty="dataset.id", keyColumn="id")
    int insertOwned(@Param("dataset") EvalDataset dataset);

    @UpdateProvider(type=EvalDataSqlProvider.class, method="updateDataset")
    int updateOwned(@Param("dataset") EvalDataset dataset);

    @DeleteProvider(type=EvalDataSqlProvider.class, method="deleteDataset")
    int deleteOwned(@Param("id") Long id);
}
