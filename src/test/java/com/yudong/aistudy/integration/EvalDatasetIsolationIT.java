package com.yudong.aistudy.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.yudong.aistudy.common.exception.GlobalExceptionHandler;
import com.yudong.aistudy.config.JwtConfig;
import com.yudong.aistudy.config.PasswordConfig;
import com.yudong.aistudy.config.SecurityConfig;
import com.yudong.aistudy.controller.AuthController;
import com.yudong.aistudy.controller.KnowledgeBaseController;
import com.yudong.aistudy.security.*;
import com.yudong.aistudy.service.impl.AuthServiceImpl;
import com.yudong.aistudy.service.impl.KnowledgeBaseServiceImpl;
import com.yudong.aistudy.support.JwtTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import com.yudong.aistudy.controller.EvalController;
import com.yudong.aistudy.service.*;
import com.yudong.aistudy.service.impl.EvalRunServiceImpl;
import com.yudong.aistudy.service.impl.EvalMetricServiceImpl;
import com.yudong.aistudy.rag.citation.RuleBasedCitationValidator;
import com.yudong.aistudy.mapper.EvalDatasetMapper;
import com.yudong.aistudy.mapper.EvalCaseMapper;
import com.yudong.aistudy.model.entity.EvalDataset;
import com.yudong.aistudy.model.entity.EvalCase;
import com.yudong.aistudy.model.vo.chat.ChatAnswerVO;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(classes = EvalDatasetIsolationIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class EvalDatasetIsolationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("eval_dataset_isolation");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("security.jwt.private-key-base64", () -> JwtTestKeys.PRIVATE_KEY_BASE64);
        registry.add("security.jwt.public-key-base64", () -> JwtTestKeys.PUBLIC_KEY_BASE64);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan("com.yudong.aistudy.mapper")
    @Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, CurrentUser.class,
            DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
            JwtTokenService.class, RestSecurityHandler.class, AuthController.class, AuthServiceImpl.class,
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class,
            EvalController.class, EvalDatasetService.class, DocumentAccessService.class,
            com.yudong.aistudy.service.EvalRunAccessService.class,
            com.yudong.aistudy.service.RetrievalScopeService.class,
            com.yudong.aistudy.service.impl.EvalDiagnosisServiceImpl.class, EvalRunServiceImpl.class, EvalMetricServiceImpl.class, RuleBasedCitationValidator.class})
    static class TestApplication {}

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired EvalDatasetMapper datasets;
    @Autowired EvalCaseMapper cases;
    @Autowired EvalDatasetService service;
    @MockBean ChatService chat;
    @MockBean EvalJudgeService judge;
    private long ak, bk;
    private User alice;
    private User bob;

    @BeforeEach
    void registerUsers() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM eval_case_result");
        jdbc.update("DELETE FROM eval_run");
        jdbc.update("DELETE FROM eval_case");
        jdbc.update("DELETE FROM eval_dataset");
        alice = registerAndLogin();
        bob = registerAndLogin();
        ak = create(alice, "Alice KB");
        bk = create(bob, "Bob KB");
        ChatAnswerVO answer = new ChatAnswerVO();
        answer.setAnswer("test answer"); answer.setSources(List.of());
        when(chat.ask(anyString(), any())).thenReturn(answer);
    }

    @AfterEach
    void clearIdentity() { SecurityContextHolder.clearContext(); }

    @Test
    void creationUsesServerIdentityAndSupportsUnboundDatasets() {
        JsonNode a = data(post("/eval/datasets", alice.token(), Map.of("name", "Alice", "userId", bob.id(), "knowledgeBaseId", ak)));
        long aid = a.path("id").asLong();
        assertThat(a.path("userId").asLong()).isEqualTo(alice.id());
        long bid = dataset(bob, null);
        assertIds(get("/eval/datasets", alice.token()), aid);
        assertIds(get("/eval/datasets", bob.token()), bid);
        assertThat(data(get("/eval/datasets/" + bid, bob.token())).path("knowledgeBaseId").isNull()).isTrue();
    }

    @Test
    void ownDatasetCrudDeletesUnreferencedCasesTogether() {
        long id = dataset(alice, ak);
        long c = evalCase(alice, id);
        JsonNode updated = data(put("/eval/datasets/" + id, alice.token(), Map.of("name", "Renamed", "description", "Updated", "userId", bob.id())));
        assertThat(updated.path("name").asText()).isEqualTo("Renamed");
        assertThat(updated.path("userId").asLong()).isEqualTo(alice.id());
        assertThat(updated.path("knowledgeBaseId").isNull()).isTrue();
        assertThat(delete("/eval/datasets/" + id, alice.token()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assert404(get("/eval/datasets/" + id, alice.token()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_case WHERE id=?", Integer.class, c)).isZero();
    }

    @Test
    void caseCrudCannotMoveCaseOrChangeItsOwner() {
        long id = dataset(alice, ak), other = dataset(bob, bk);
        long c = evalCase(alice, id);
        assertThat(data(get("/eval/cases/" + c, alice.token())).path("enabled").asInt()).isEqualTo(1);
        JsonNode updated = data(put("/eval/cases/" + c, alice.token(),
                Map.of("question", "Updated question", "enabled", 0, "datasetId", other, "userId", bob.id())));
        assertThat(updated.path("datasetId").asLong()).isEqualTo(id);
        assertThat(updated.path("enabled").asInt()).isZero();
        assertIds(get("/eval/datasets/" + id + "/cases", alice.token()), c);
        assertThat(delete("/eval/cases/" + c, alice.token()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assert404(get("/eval/cases/" + c, alice.token()));
    }

    @Test
    void allForeignAndMissingCrudOperationsReturnSame404WithoutWrites() {
        long ds = dataset(bob, bk), c = evalCase(bob, ds);
        var beforeDs = jdbc.queryForMap("SELECT * FROM eval_dataset WHERE id=?", ds);
        var beforeCase = jdbc.queryForMap("SELECT * FROM eval_case WHERE id=?", c);
        JsonNode expected = assert404(get("/eval/datasets/" + ds, alice.token()));
        for (long id : new long[]{ds, Long.MAX_VALUE}) {
            assertThat(assert404(get("/eval/datasets/" + id, alice.token()))).isEqualTo(expected);
            assertThat(assert404(put("/eval/datasets/" + id, alice.token(), Map.of("name", "Hacked", "userId", bob.id())))).isEqualTo(expected);
            assertThat(assert404(delete("/eval/datasets/" + id, alice.token()))).isEqualTo(expected);
            assertThat(assert404(get("/eval/datasets/" + id + "/cases", alice.token()))).isEqualTo(expected);
            assertThat(assert404(post("/eval/cases", alice.token(), Map.of("datasetId", id, "question", "Hacked")))).isEqualTo(expected);
        }
        for (long id : new long[]{c, Long.MAX_VALUE}) {
            assertThat(assert404(get("/eval/cases/" + id, alice.token()))).isEqualTo(expected);
            assertThat(assert404(put("/eval/cases/" + id, alice.token(), Map.of("question", "Hacked")))).isEqualTo(expected);
            assertThat(assert404(delete("/eval/cases/" + id, alice.token()))).isEqualTo(expected);
        }
        assertThat(jdbc.queryForMap("SELECT * FROM eval_dataset WHERE id=?", ds)).isEqualTo(beforeDs);
        assertThat(jdbc.queryForMap("SELECT * FROM eval_case WHERE id=?", c)).isEqualTo(beforeCase);
        verifyNoInteractions(chat, judge);
    }

    @Test
    void foreignKnowledgeBaseCannotBeAttachedOnCreateOrUpdate() {
        long id = dataset(alice, ak);
        assert404(post("/eval/datasets", alice.token(), Map.of("name", "Bad", "knowledgeBaseId", bk)));
        assert404(put("/eval/datasets/" + id, alice.token(), Map.of("name", "Bad", "knowledgeBaseId", bk)));
        assertThat(data(get("/eval/datasets/" + id, alice.token())).path("knowledgeBaseId").asLong()).isEqualTo(ak);
    }

    @Test
    void unauthenticatedCrudIs401AndLeavesDataUnchanged() {
        long ds = dataset(alice, ak), c = evalCase(alice, ds);
        for (ResponseEntity<JsonNode> response : List.of(
                post("/eval/datasets", null, Map.of("name", "Bad")), get("/eval/datasets", null),
                get("/eval/datasets/" + ds, null), put("/eval/datasets/" + ds, null, Map.of("name", "Bad")),
                delete("/eval/datasets/" + ds, null), post("/eval/cases", null, Map.of("datasetId", ds, "question", "Bad")),
                get("/eval/datasets/" + ds + "/cases", null), get("/eval/cases/" + c, null),
                put("/eval/cases/" + c, null, Map.of("question", "Bad")), delete("/eval/cases/" + c, null))) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_dataset", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_case", Integer.class)).isEqualTo(1);
    }

    @Test
    void historicalNullOwnerAndInconsistentKnowledgeBaseAreHidden() {
        jdbc.update("INSERT INTO eval_dataset(id,name,knowledge_base_id,user_id) VALUES (900001,'legacy',?,NULL),(900002,'bad link',?,?)", ak, bk, alice.id());
        jdbc.update("INSERT INTO eval_case(id,dataset_id,question) VALUES (900001,900001,'legacy question'),(900002,900002,'bad question')");
        for (User user : List.of(alice, bob)) {
            assertIds(get("/eval/datasets", user.token()));
            for (long id : new long[]{900001, 900002}) {
                assert404(get("/eval/datasets/" + id, user.token()));
                assert404(get("/eval/cases/" + id, user.token()));
                assert404(put("/eval/datasets/" + id, user.token(), Map.of("name", "claim", "userId", user.id())));
                assert404(delete("/eval/datasets/" + id, user.token()));
                assert404(post("/eval/cases", user.token(), Map.of("datasetId", id, "question", "claim")));
            }
        }
    }

    @Test
    void directMapperCallsCannotChooseAnotherUsersIdentity() {
        long a = dataset(alice, ak), b = dataset(bob, bk), bc = evalCase(bob, b);
        authenticate(alice);
        assertThat(datasets.selectOwned(b)).isNull();
        assertThat(datasets.selectMine()).extracting(EvalDataset::getId).containsExactly(a);
        assertThat(cases.selectOwned(bc)).isNull();
        assertThat(cases.selectByOwnedDataset(b)).isEmpty();
        assertThat(cases.selectEnabledByOwnedDataset(b)).isEmpty();
        EvalDataset foreign = new EvalDataset(); foreign.setId(b); foreign.setName("Hacked"); foreign.setUserId(bob.id());
        assertThat(datasets.updateOwned(foreign)).isZero();
        assertThat(datasets.deleteOwned(b)).isZero();
        EvalCase fcase = new EvalCase(); fcase.setId(bc); fcase.setDatasetId(b); fcase.setQuestion("Hacked"); fcase.setEnabled(1);
        assertThat(cases.insertOwned(fcase)).isZero();
        assertThat(cases.updateOwned(fcase)).isZero();
        assertThat(cases.deleteOwned(bc)).isZero();
        assertThat(cases.deleteByOwnedDataset(b)).isZero();
        EvalDataset forged = new EvalDataset(); forged.setName("Server assigned"); forged.setUserId(bob.id());
        assertThat(datasets.insertOwned(forged)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT user_id FROM eval_dataset WHERE id=?", Long.class, forged.getId())).isEqualTo(alice.id());
        authenticate(bob);
        assertThat(datasets.selectOwned(a)).isNull();
        assertThat(cases.selectOwned(bc)).isNotNull();
    }

    @Test
    void directMapperWithoutAuthenticationFailsBeforeDataAccess() {
        for (Runnable operation : List.<Runnable>of(() -> datasets.selectMine(), () -> datasets.selectOwned(1L),
                () -> cases.selectByOwnedDataset(1L), () -> cases.selectEnabledByOwnedDataset(1L),
                () -> datasets.deleteOwned(1L), () -> cases.deleteByOwnedDataset(1L))) {
            assertThatThrownBy(operation::run).hasRootCauseInstanceOf(com.yudong.aistudy.common.exception.BusinessException.class);
        }
        assertThatThrownBy(() -> service.listDatasets()).isInstanceOf(com.yudong.aistudy.common.exception.BusinessException.class);
    }

    @Test
    void invalidFieldsAndForeignGoldenDocumentCannotBeWritten() {
        long ds = dataset(alice, ak);
        jdbc.update("INSERT INTO document(id,name,user_id,knowledge_base_id,status) VALUES (910001,'Bob doc',?,?,1)", bob.id(), bk);
        assert404(post("/eval/cases", alice.token(), Map.of("datasetId", ds, "question", "Q", "goldenChunks",
                List.of(Map.of("documentId", 910001, "chunkIndex", 1)))));
        assertThat(post("/eval/datasets", alice.token(), Map.of("name", " ")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/eval/datasets", alice.token(), Map.of("name", "x".repeat(129))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/eval/cases", alice.token(), Map.of("datasetId", ds, "question", " ")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_case", Integer.class)).isZero();
    }

    @Test
    void existingEvaluationRunsOwnEnabledCasesAndHistoryPreventsDestructiveDeletion() {
        long ds = dataset(alice, ak), c = evalCase(alice, ds), disabled = evalCase(alice, ds);
        assertThat(put("/eval/cases/" + disabled, alice.token(), Map.of("question", "Disabled", "enabled", 0)).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode summary = data(post("/eval/runs", alice.token(), Map.of("datasetId", ds, "runName", "Regression")));
        assertThat(summary.path("caseCount").asInt()).isEqualTo(1);
        verify(chat, times(1)).ask(anyString(), any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_case_result", Integer.class)).isEqualTo(1);
        assertThat(delete("/eval/cases/" + c, alice.token()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(delete("/eval/datasets/" + ds, alice.token()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        // The failed parent deletion must roll back deletion of unreferenced child cases as well.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_case WHERE dataset_id=?", Integer.class, ds)).isEqualTo(2);
        assertThat(data(get("/eval/cases/" + disabled, alice.token())).path("enabled").asInt()).isZero();
    }

    @Test
    void evaluationRunsResultsAndDiagnosisAreOwnerOnly() {
        long ds = dataset(alice, ak);
        evalCase(alice, ds);
        var request = Map.of("datasetId", ds, "runName", "Owner test");
        assert404(post("/eval/runs", bob.token(), request));
        assert404(post("/eval/runs", alice.token(),
                Map.of("datasetId", ds, "filter", Map.of("knowledgeBaseId", bk))));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM eval_run", Integer.class)).isZero();
        long id = data(post("/eval/runs", alice.token(), request)).path("runId").asLong();
        String path = "/eval/runs/" + id;
        assertThat(data(get(path + "/results", alice.token())).size()).isEqualTo(1);
        assertThat(get(path + "/diagnosis", alice.token()).getStatusCode()).isEqualTo(HttpStatus.OK);
        for (String endpoint : List.of("/results", "/diagnosis")) {
            assert404(get(path + endpoint, bob.token()));
            assertThat(get(path + endpoint, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        jdbc.update("UPDATE eval_run SET user_id=NULL WHERE id=?", id);
        assert404(get(path + "/results", alice.token()));
        assert404(get(path + "/diagnosis", alice.token()));
    }

    private void authenticate(User user) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("established-test-identity").header("alg", "RS256").subject(Long.toString(user.id())).build(), List.of()));
    }

    private long dataset(User user, Long kb) {
        Map<String,Object> dto = new java.util.HashMap<>(); dto.put("name", "Dataset");
        if (kb != null) dto.put("knowledgeBaseId", kb);
        return data(post("/eval/datasets", user.token(), dto)).path("id").asLong();
    }

    private long evalCase(User user, long datasetId) {
        return data(post("/eval/cases", user.token(), Map.of("datasetId", datasetId, "question", "Question", "expectedAnswer", "Expected")))
                .path("id").asLong();
    }

    private void assertIds(ResponseEntity<JsonNode> response, Long... ids) {
        JsonNode list = data(response);
        assertThat(StreamSupport.stream(list.spliterator(), false).map(item -> item.path("id").asLong()).toList())
                .containsExactly(ids);
    }

    private JsonNode assert404(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        return response.getBody();
    }

    private ResponseEntity<JsonNode> put(String path, String token, Object body) {
        return http.exchange(path, HttpMethod.PUT, new HttpEntity<>(body, headers(token)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> delete(String path, String token) {
        return http.exchange(path, HttpMethod.DELETE, new HttpEntity<>(headers(token)), JsonNode.class);
    }

    private User registerAndLogin() {
        Map<String, String> credentials = Map.of("username", "user_" + UUID.randomUUID().toString().replace("-", ""),
                "password", "integration-test-password");
        long id = data(post("/auth/register", null, credentials)).path("id").asLong();
        String token = data(post("/auth/login", null, credentials)).path("accessToken").asText();
        assertThat(token).isNotBlank();
        return new User(id, token);
    }

    private long create(User user, String name) {
        return data(post("/knowledge-base", user.token(), Map.of("name", name))).path("id").asLong();
    }

    private JsonNode data(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data");
    }

    private ResponseEntity<JsonNode> get(String path, String token) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(token)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> post(String path, String token, Object body) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(token)), JsonNode.class);
    }

    private HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) headers.setBearerAuth(token);
        return headers;
    }

    private record User(long id, String token) {}
}
