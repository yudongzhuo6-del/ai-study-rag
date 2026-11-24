package com.yudong.aistudy.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yudong.aistudy.model.entity.Document;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface DocumentMapper extends BaseMapper<Document> {

    @Select("SELECT d.* FROM document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "WHERE d.id = #{id} AND d.user_id = #{userId} AND k.user_id = #{userId}")
    Document selectOwned(@Param("id") Long id, @Param("userId") Long userId);

    @Select("<script>SELECT d.* FROM document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "WHERE d.user_id = #{userId} AND k.user_id = #{userId} "
            + "<if test='knowledgeBaseId != null'>AND d.knowledge_base_id = #{knowledgeBaseId} </if>"
            + "ORDER BY d.id DESC</script>")
    List<Document> selectOwnedList(@Param("userId") Long userId,
                                  @Param("knowledgeBaseId") Long knowledgeBaseId);

    @Select("<script>SELECT d.id FROM document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "WHERE d.user_id = #{userId} AND k.user_id = #{userId} AND d.status = 1 "
            + "<if test='knowledgeBaseIds.size() > 0'>AND d.knowledge_base_id IN "
            + "<foreach collection='knowledgeBaseIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></if> "
            + "<if test='documentIds.size() > 0'>AND d.id IN "
            + "<foreach collection='documentIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></if> "
            + "<if test='documentTypes.size() > 0'>AND d.type IN "
            + "<foreach collection='documentTypes' item='type' open='(' separator=',' close=')'>#{type}</foreach></if> "
            + "ORDER BY d.id</script>")
    List<Long> selectOwnedSuccessIds(@Param("userId") Long userId,
                                     @Param("knowledgeBaseIds") List<Long> knowledgeBaseIds,
                                     @Param("documentIds") List<Long> documentIds,
                                     @Param("documentTypes") List<String> documentTypes);

    @Delete("DELETE d FROM document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "WHERE d.id = #{id} AND d.user_id = #{userId} AND k.user_id = #{userId} "
            + "AND d.knowledge_base_id = #{knowledgeBaseId} AND (d.status IS NULL OR d.status NOT IN (0, 3))")
    int deleteOwned(@Param("id") Long id, @Param("userId") Long userId,
                    @Param("knowledgeBaseId") Long knowledgeBaseId);

    @Update("UPDATE document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "SET d.status = 0, d.process_error = NULL, d.process_token = NULL WHERE d.id = #{id} "
            + "AND d.user_id = #{userId} AND k.user_id = #{userId} "
            + "AND d.knowledge_base_id = #{knowledgeBaseId} AND d.status = 2")
    int retryOwned(@Param("id") Long id, @Param("userId") Long userId,
                   @Param("knowledgeBaseId") Long knowledgeBaseId);

    String TASK_JOIN = " FROM document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "JOIN app_user u ON u.id = d.user_id AND u.enabled = 1 ";
    String TASK_OWNER = "d.id = #{task.documentId} AND d.user_id = #{task.userId} "
            + "AND d.knowledge_base_id = #{task.knowledgeBaseId} AND k.user_id = #{task.userId} "
            + "AND BINARY COALESCE(NULLIF(d.object_key, ''), d.file_url) = BINARY #{task.objectKey}";
    String TASK_CURRENT = TASK_OWNER + " AND d.process_token = #{task.token}";

    @Select("SELECT d.*" + TASK_JOIN + "WHERE d.id = #{id} AND d.user_id = k.user_id AND d.user_id > 0")
    Document selectProcessable(@Param("id") Long id);

    @Update("UPDATE document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "JOIN app_user u ON u.id = d.user_id AND u.enabled = 1 "
            + "SET d.process_token = #{task.token}, d.process_error = NULL WHERE " + TASK_OWNER
            + " AND d.status = 0 AND d.process_token IS NULL")
    int reserveTask(@Param("task") com.yudong.aistudy.model.DocumentTask task);

    @Update("<script>UPDATE document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "JOIN app_user u ON u.id = d.user_id AND u.enabled = 1 "
            + "SET d.process_token = #{task.token}, d.status = 0, d.process_error = NULL WHERE " + TASK_OWNER
            + " AND d.status = #{oldStatus} AND d.status IN (0,3) AND d.process_token &lt;=> #{oldToken}</script>")
    int replaceTask(@Param("task") com.yudong.aistudy.model.DocumentTask task,
                    @Param("oldToken") String oldToken, @Param("oldStatus") int oldStatus);

    @Update("UPDATE document d JOIN knowledge_base k ON k.id = d.knowledge_base_id "
            + "JOIN app_user u ON u.id = d.user_id AND u.enabled = 1 "
            + "SET d.status = #{nextStatus}, d.process_error = #{error} WHERE " + TASK_CURRENT
            + " AND d.status = #{expectedStatus}")
    int transitionTask(@Param("task") com.yudong.aistudy.model.DocumentTask task,
                       @Param("expectedStatus") int expectedStatus, @Param("nextStatus") int nextStatus,
                       @Param("error") String error);

    @Select("SELECT d.*" + TASK_JOIN + "WHERE " + TASK_CURRENT + " AND d.status = 3")
    Document selectActiveTask(@Param("task") com.yudong.aistudy.model.DocumentTask task);

    // Locks document, knowledge base and account until the short publication/cleanup transaction finishes.
    @Select("SELECT d.*" + TASK_JOIN + "WHERE " + TASK_CURRENT + " AND d.status = 3 FOR UPDATE")
    Document lockActiveTask(@Param("task") com.yudong.aistudy.model.DocumentTask task);
}
