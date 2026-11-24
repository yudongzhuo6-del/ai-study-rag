package com.yudong.aistudy.mapper.provider;

import com.yudong.aistudy.security.CurrentUser;

/** All mapped reads/writes obtain identity at SQL construction, including direct mapper calls. */
public class EvalDataSqlProvider {
    private String owner() {
        // CurrentUser is stateless. MyBatis creates providers, so reuse its existing SecurityContext reader.
        // Only a validated positive Long becomes a SQL literal; request fields remain bound parameters.
        return new CurrentUser().requireUserId().toString();
    }

    private String scope(String user) {
        return "ds.user_id = " + user + " AND (ds.knowledge_base_id IS NULL OR EXISTS "
                + "(SELECT 1 FROM knowledge_base k WHERE k.id = ds.knowledge_base_id AND k.user_id = " + user + "))";
    }

    private String validTarget(String user) {
        return "(#{dataset.knowledgeBaseId} IS NULL OR EXISTS (SELECT 1 FROM knowledge_base k "
                + "WHERE k.id = #{dataset.knowledgeBaseId} AND k.user_id = " + user + "))";
    }

    public String selectDataset() {
        return "SELECT ds.* FROM eval_dataset ds WHERE ds.id = #{id} AND " + scope(owner());
    }

    public String lockDataset() { return selectDataset() + " FOR UPDATE"; }

    public String listDatasets() {
        return "SELECT ds.* FROM eval_dataset ds WHERE " + scope(owner()) + " ORDER BY ds.id DESC";
    }

    public String insertDataset() {
        String user = owner();
        return "INSERT INTO eval_dataset(user_id,name,description,knowledge_base_id,create_time) "
                + "SELECT " + user + ",#{dataset.name},#{dataset.description},#{dataset.knowledgeBaseId},CURRENT_TIMESTAMP "
                + "WHERE " + validTarget(user);
    }

    public String updateDataset() {
        String user = owner();
        return "UPDATE eval_dataset ds SET name=#{dataset.name},description=#{dataset.description},"
                + "knowledge_base_id=#{dataset.knowledgeBaseId} WHERE ds.id=#{dataset.id} AND "
                + scope(user) + " AND " + validTarget(user);
    }

    public String deleteDataset() {
        return "DELETE ds FROM eval_dataset ds WHERE ds.id=#{id} AND " + scope(owner())
                + " AND NOT EXISTS (SELECT 1 FROM eval_run r WHERE r.dataset_id=ds.id)"
                + " AND NOT EXISTS (SELECT 1 FROM eval_case_result cr JOIN eval_case c ON c.id=cr.case_id "
                + "WHERE c.dataset_id=ds.id)";
    }

    public String selectCase() {
        return "SELECT c.* FROM eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "WHERE c.id=#{id} AND " + scope(owner());
    }

    public String listCases() {
        return "SELECT c.* FROM eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "WHERE c.dataset_id=#{datasetId} AND " + scope(owner()) + " ORDER BY c.id ASC";
    }

    public String enabledCases() {
        return "SELECT c.* FROM eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "WHERE c.dataset_id=#{datasetId} AND c.enabled=1 AND " + scope(owner()) + " ORDER BY c.id ASC";
    }

    public String insertCase() {
        return "INSERT INTO eval_case(dataset_id,question,expected_answer,golden_chunks,required_keywords,"
                + "question_type,difficulty,enabled,create_time) SELECT ds.id,#{evalCase.question},"
                + "#{evalCase.expectedAnswer},#{evalCase.goldenChunks},#{evalCase.requiredKeywords},"
                + "#{evalCase.questionType},#{evalCase.difficulty},1,CURRENT_TIMESTAMP FROM eval_dataset ds "
                + "WHERE ds.id=#{evalCase.datasetId} AND " + scope(owner());
    }

    public String updateCase() {
        return "UPDATE eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "SET c.question=#{evalCase.question},c.expected_answer=#{evalCase.expectedAnswer},"
                + "c.golden_chunks=#{evalCase.goldenChunks},c.required_keywords=#{evalCase.requiredKeywords},"
                + "c.question_type=#{evalCase.questionType},c.difficulty=#{evalCase.difficulty},"
                + "c.enabled=#{evalCase.enabled} WHERE c.id=#{evalCase.id} AND " + scope(owner());
    }

    public String deleteCase() {
        return "DELETE c FROM eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "WHERE c.id=#{id} AND " + scope(owner())
                + " AND NOT EXISTS (SELECT 1 FROM eval_case_result cr WHERE cr.case_id=c.id)";
    }

    public String deleteDatasetCases() {
        return "DELETE c FROM eval_case c JOIN eval_dataset ds ON ds.id=c.dataset_id "
                + "WHERE c.dataset_id=#{datasetId} AND " + scope(owner())
                + " AND NOT EXISTS (SELECT 1 FROM eval_case_result cr WHERE cr.case_id=c.id)";
    }
}
