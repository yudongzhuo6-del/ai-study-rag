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
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.yudong.aistudy.config.properties.RetrieveProperties;
import com.yudong.aistudy.config.properties.CitationProperties;
import com.yudong.aistudy.config.properties.ContextCompressionProperties;
import com.yudong.aistudy.controller.ChatController;
import com.yudong.aistudy.service.DocumentAccessService;
import com.yudong.aistudy.service.DocumentRetrieveService;
import com.yudong.aistudy.service.RetrievalScopeService;
import com.yudong.aistudy.service.RedisCacheService;
import com.yudong.aistudy.service.impl.ChatServiceImpl;
import com.yudong.aistudy.service.impl.DocumentRetrieveServiceImpl;
import com.yudong.aistudy.model.dto.retrieval.RetrieveFilter;
import com.yudong.aistudy.model.dto.retrieval.RetrievedChunk;
import com.yudong.aistudy.model.entity.DocumentChunk;
import com.yudong.aistudy.rag.query.QueryRewriteService;
import com.yudong.aistudy.rag.query.QueryRewriteResult;
import com.yudong.aistudy.rag.retriever.HybridRetrieverService;
import com.yudong.aistudy.rag.retriever.RetrieverRequest;
import com.yudong.aistudy.rag.rerank.RerankService;
import com.yudong.aistudy.rag.embedding.EmbeddingService;
import com.yudong.aistudy.rag.llm.RealLlmService;
import com.yudong.aistudy.rag.citation.RuleBasedCitationValidator;
import com.yudong.aistudy.rag.compression.RuleBasedContextCompressionServiceImpl;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import java.util.List;
import java.util.ArrayList;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.yudong.aistudy.common.exception.BusinessException;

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
@SpringBootTest(classes = ChatRetrievalIsolationIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=", "rag.retrieve.cache-enabled=false",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class ChatRetrievalIsolationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("chat_retrieval_isolation");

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
    @EnableConfigurationProperties({RetrieveProperties.class, CitationProperties.class, ContextCompressionProperties.class})
    @MapperScan("com.yudong.aistudy.mapper")
    @Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, CurrentUser.class,
            DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
            JwtTokenService.class, RestSecurityHandler.class, AuthController.class, AuthServiceImpl.class,
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class,
            ChatController.class, ChatServiceImpl.class, DocumentRetrieveServiceImpl.class,
            DocumentAccessService.class, RetrievalScopeService.class, com.yudong.aistudy.service.RetrievalResultGuard.class,
            RuleBasedCitationValidator.class, RuleBasedContextCompressionServiceImpl.class})
    static class TestApplication {}

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired DocumentRetrieveService retrieval;
    @MockBean QueryRewriteService rewrite;
    @MockBean EmbeddingService embedding;
    @MockBean HybridRetrieverService hybrid;
    @MockBean RerankService rerank;
    @MockBean RedisCacheService cache;
    @MockBean RealLlmService llm;
    private long ak, ak2, bk, ad, ad2, bd;
    private User alice;
    private User bob;

    @BeforeEach
    void registerUsers() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM document_chunk");
        jdbc.update("DELETE FROM document");
        jdbc.update("DELETE FROM knowledge_base");
        alice = registerAndLogin();
        bob = registerAndLogin();
        ak = create(alice, "Alice one");
        ak2 = create(alice, "Alice two");
        bk = create(bob, "Bob");
        ad = document(alice.id(), ak, 1, "ALICE_ONE", "txt");
        ad2 = document(alice.id(), ak2, 1, "ALICE_TWO", "md");
        bd = document(bob.id(), bk, 1, "BOB_PRIVATE", "txt");
        when(rewrite.rewrite(anyString())).thenReturn(new QueryRewriteResult());
        when(embedding.embed(anyString())).thenReturn("0.1,0.2");
        when(hybrid.retrieve(any())).thenAnswer(call -> {
            RetrieverRequest request = call.getArgument(0);
            List<Long> ids = request.getFilter().effectiveDocumentIds();
            if (ids.isEmpty()) throw new AssertionError("Empty scope must never reach hybrid retrieval");
            List<RetrievedChunk> result = new ArrayList<>();
            for (Long id : ids) {
                result.addAll(jdbc.query("SELECT id, document_id, content, chunk_index FROM document_chunk WHERE document_id=?",
                        (rs, row) -> {
                            DocumentChunk chunk = new DocumentChunk();
                            chunk.setId(rs.getLong("id"));
                            chunk.setDocumentId(rs.getLong("document_id"));
                            chunk.setContent(rs.getString("content"));
                            chunk.setChunkIndex(rs.getInt("chunk_index"));
                            RetrievedChunk hit = new RetrievedChunk();
                            hit.setChunk(chunk);
                            hit.setFinalScore(1.0);
                            return hit;
                        }, id));
            }
            return result;
        });
        when(llm.chat(anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
    }

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void unscopedQuestionsOnlySeeCurrentUsersSuccessfulDocuments() {
        ResponseEntity<JsonNode> aliceAnswer = ask(alice, Map.of());
        assertSources(aliceAnswer, ad, ad2);
        assertThat(data(aliceAnswer).path("answer").asText())
                .contains("ALICE_ONE", "ALICE_TWO").doesNotContain("BOB_PRIVATE");
        ResponseEntity<JsonNode> bobAnswer = ask(bob, Map.of());
        assertSources(bobAnswer, bd);
        assertThat(data(bobAnswer).path("answer").asText())
                .contains("BOB_PRIVATE").doesNotContain("ALICE_ONE", "ALICE_TWO");
    }

    @Test
    void forgedUserIdCannotChangeIdentityOrRequestedResourceOwnership() {
        assertSources(ask(alice, Map.of("userId", bob.id())), ad, ad2);
        assert404(ask(alice, Map.of("userId", bob.id(), "knowledgeBaseId", bk)));
    }

    @Test
    void singularAndArrayScopesAreCombinedWithoutDroppingAnyId() {
        assertSources(ask(alice, Map.of("knowledgeBaseId", ak, "knowledgeBaseIds", List.of(ak2))), ad, ad2);
        assertSources(ask(alice, Map.of("documentId", ad, "documentIds", List.of(ad2))), ad, ad2);
        assertSources(ask(alice, Map.of("knowledgeBaseIds", List.of(ak, ak2), "documentIds", List.of(ad))), ad);
        assertSources(ask(alice, Map.of("documentTypes", List.of("md"))), ad2);
    }

    @Test
    void foreignAndMissingIdsIncludingMixedArraysAre404BeforeModelCalls() {
        for (Map<String, Object> scope : List.<Map<String, Object>>of(
                Map.of("knowledgeBaseId", bk), Map.of("knowledgeBaseIds", List.of(ak, bk)),
                Map.of("documentId", bd), Map.of("documentIds", List.of(ad, bd)),
                Map.of("knowledgeBaseId", Long.MAX_VALUE), Map.of("documentId", Long.MAX_VALUE),
                Map.of("documentIds", List.of(ad, Long.MAX_VALUE)), Map.of("documentId", 0),
                Map.of("knowledgeBaseIds", List.of(-1)))) {
            assert404(ask(alice, scope));
        }
        verifyNoInteractions(rewrite, embedding, hybrid, rerank, llm, cache);
    }

    @Test
    void emptyIntersectionNeverFallsBackToBroaderScope() {
        assertSources(ask(alice, Map.of("knowledgeBaseId", ak, "documentId", ad2)));
        assertSources(ask(alice, Map.of("knowledgeBaseId", ak, "documentType", "pdf")));
        verifyNoInteractions(rewrite, embedding, hybrid, rerank, cache);
        verify(llm, times(2)).chat(anyString(), eq(""));
    }

    @Test
    void emptyKnowledgeBaseAndUserWithoutDocumentsReturnEmptySources() {
        long emptyKb = create(alice, "Empty");
        assertSources(ask(alice, Map.of("knowledgeBaseId", emptyKb)));
        User newcomer = registerAndLogin();
        assertSources(ask(newcomer, Map.of()));
        verifyNoInteractions(rewrite, embedding, hybrid, rerank, cache);
    }

    @Test
    void pendingFailedAndProcessingDocumentsNeverEnterRetrieval() {
        for (int status : new int[]{0, 2, 3}) {
            long id = document(alice.id(), ak, status, "NOT_SUCCESS_" + status, "txt");
            assertSources(ask(alice, Map.of("documentId", id)));
        }
        verifyNoInteractions(rewrite, embedding, hybrid, rerank, cache);
    }

    @Test
    void documentAndKnowledgeBaseMustBothBelongToCurrentUser() {
        long inconsistent = document(alice.id(), bk, 1, "BAD_OWNER", "txt");
        assertSources(ask(alice, Map.of()), ad, ad2);
        assertSources(ask(bob, Map.of()), bd);
        assert404(ask(alice, Map.of("documentId", inconsistent)));
        assert404(ask(bob, Map.of("documentId", inconsistent)));
    }

    @Test
    void httpStatusFieldCannotSelectFailedDocuments() {
        long failed = document(alice.id(), ak, 2, "FAILED_PRIVATE", "txt");
        assertSources(ask(alice, Map.of("status", 2)), ad, ad2);
        assertSources(ask(alice, Map.of("status", 2, "documentId", failed)));
    }

    @Test
    void directServiceUsesJwtIdentityAndRejectsNonSuccessStatus() {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("test-authenticated-context").header("alg", "RS256")
                        .subject(Long.toString(alice.id())).build(), List.of()));
        RetrieveFilter filter = new RetrieveFilter();
        filter.setUserId(bob.id());
        assertThat(retrieval.retrieve("question", filter).getChunks())
                .extracting(hit -> hit.getChunk().getDocumentId()).containsExactly(ad, ad2);
        filter.setStatus(2);
        assertThat(assertThrows(BusinessException.class, () -> retrieval.retrieve("question", filter)).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        filter.setStatus(1);
        filter.setKnowledgeBaseId(bk);
        assertThat(assertThrows(BusinessException.class, () -> retrieval.retrieve("question", filter)).getStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void authenticationIsRequiredForHttpAndDirectServiceEvenWithEmptyQuestion() {
        assertThat(ask(null, Map.of()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(assertThrows(BusinessException.class, () -> retrieval.retrieve("", null)).getStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(rewrite, embedding, hybrid, rerank, llm, cache);
    }

    private long document(long userId, long kb, int status, String content, String type) {
        jdbc.update("INSERT INTO document(name, user_id, knowledge_base_id, status, type) VALUES ('test',?,?,?,?)",
                userId, kb, status, type);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM document", Long.class);
        jdbc.update("INSERT INTO document_chunk(document_id, content, chunk_index) VALUES (?,?,1)", id, content);
        return id;
    }

    private ResponseEntity<JsonNode> ask(User user, Map<String, Object> scope) {
        Map<String, Object> body = new java.util.HashMap<>(scope);
        body.put("question", "Which private notes are available?");
        return post("/chat/ask", user == null ? null : user.token(), body);
    }

    private void assertSources(ResponseEntity<JsonNode> response, Long... ids) {
        JsonNode answer = data(response);
        assertThat(answer.path("sources").isArray()).isTrue();
        assertThat(StreamSupport.stream(answer.path("sources").spliterator(), false)
                .map(source -> source.path("documentId").asLong()).toList()).containsExactly(ids);
    }

    private void assert404(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().path("code").asInt()).isEqualTo(404);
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
