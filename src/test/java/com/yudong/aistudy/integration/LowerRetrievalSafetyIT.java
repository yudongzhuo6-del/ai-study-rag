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
import com.yudong.aistudy.rag.retriever.*;
import com.yudong.aistudy.rag.keyword.*;
import com.yudong.aistudy.rag.vectorindex.*;
import com.yudong.aistudy.config.properties.VectorIndexProperties;
import com.yudong.aistudy.config.properties.Bm25Properties;
import com.yudong.aistudy.service.impl.RedisCacheServiceImpl;
import com.yudong.aistudy.model.dto.retrieval.RetrieveResult;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import org.testcontainers.containers.GenericContainer;
import java.time.Duration;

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
@SpringBootTest(classes = LowerRetrievalSafetyIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=", "rag.retrieve.cache-enabled=true",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class LowerRetrievalSafetyIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("lower_retrieval_safety");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("rag.vector-index.enabled", () -> true);
        registry.add("rag.vector-index.base-url", () -> "http://qdrant.test");
        registry.add("rag.vector-index.collection-name", () -> "chunks");
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("security.jwt.private-key-base64", () -> JwtTestKeys.PRIVATE_KEY_BASE64);
        registry.add("security.jwt.public-key-base64", () -> JwtTestKeys.PUBLIC_KEY_BASE64);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EnableConfigurationProperties({RetrieveProperties.class, CitationProperties.class, ContextCompressionProperties.class, VectorIndexProperties.class, Bm25Properties.class})
    @MapperScan("com.yudong.aistudy.mapper")
    @Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, CurrentUser.class,
            DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
            JwtTokenService.class, RestSecurityHandler.class, AuthController.class, AuthServiceImpl.class,
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class,
            ChatController.class, ChatServiceImpl.class, DocumentRetrieveServiceImpl.class,
            DocumentAccessService.class, RetrievalScopeService.class, com.yudong.aistudy.service.RetrievalResultGuard.class,
            RuleBasedCitationValidator.class, RuleBasedContextCompressionServiceImpl.class,
            RedisCacheServiceImpl.class, QdrantVectorIndexServiceImpl.class,
            IndexedVectorRetrieverServiceImpl.class, InMemoryVectorRetrieverServiceImpl.class,
            VectorRetrieverRouterServiceImpl.class, DatabaseKeywordRetrieverServiceImpl.class,
            HybridRetrieverServiceImpl.class, Bm25StatisticsService.class, Bm25Scorer.class, KeywordScorer.class})
    static class TestApplication {
        @Bean RestTemplate qdrantHttp() { return new RestTemplate(); }
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired DocumentRetrieveService retrieval;
    @MockBean QueryRewriteService rewrite;
    @MockBean EmbeddingService embedding;
    @Autowired HybridRetrieverService hybrid;
    @Autowired IndexedVectorRetrieverServiceImpl indexed;
    @SpyBean InMemoryVectorRetrieverServiceImpl memory;
    @Autowired DatabaseKeywordRetrieverServiceImpl keyword;
    @Autowired VectorRetrieverRouterServiceImpl router;
    @Autowired QdrantVectorIndexServiceImpl qdrant;
    @Autowired Bm25StatisticsService statistics;
    @Autowired RetrievalScopeService scopes;
    @Autowired RestTemplate qdrantHttp;
    @Autowired StringRedisTemplate redis;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    private MockRestServiceServer server;
    @MockBean RerankService rerank;
    @Autowired RedisCacheService cache;
    @MockBean RealLlmService llm;
    private long ak, ak2, bk, ad, ad2, bd;
    private User alice;
    private User bob;

    @BeforeEach
    void registerUsers() {
        SecurityContextHolder.clearContext();
        server = MockRestServiceServer.bindTo(qdrantHttp).build();
        var keys = redis.keys("rag:*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
        jdbc.update("DELETE FROM document_chunk");
        jdbc.update("DELETE FROM document");
        jdbc.update("DELETE FROM knowledge_base");
        alice = registerAndLogin();
        bob = registerAndLogin();
        ak = create(alice, "Alice one");
        ak2 = create(alice, "Alice two");
        bk = create(bob, "Bob");
        ad = document(alice.id(), ak, 1, "shared ALICE_ONE", "txt");
        ad2 = document(alice.id(), ak2, 1, "shared ALICE_TWO", "md");
        bd = document(bob.id(), bk, 1, "shared BOB_PRIVATE", "txt");
        when(rewrite.rewrite(anyString())).thenReturn(new QueryRewriteResult());
        when(embedding.embed(anyString())).thenReturn("0.1,0.2");
        doAnswer(call -> {
            List<RetrievedChunk> hits = call.getArgument(1);
            hits.forEach(hit -> hit.setFinalScore(1.0));
            return hits;
        }).when(rerank).rerank(anyString(), anyList());
        when(llm.chat(anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
        authenticate(alice);

    }

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void directMemoryAndKeywordQueriesAreScopedForBothUsers() {
        assertDocs(memory.retrieveTopK(request(ad)), ad);
        assertDocs(keyword.retrieveTopK(request(ad)), ad);
        authenticate(bob);
        assertDocs(memory.retrieveTopK(request(bd)), bd);
        assertDocs(keyword.retrieveTopK(request(bd)), bd);
        assert404(() -> memory.retrieveTopK(request(ad)));
        assert404(() -> keyword.retrieveTopK(request(ad)));
    }

    @Test
    void everyLowerEntryTreatsEmptyScopeAsEmptyWithoutQueryingQdrantOrCaches() {
        RetrieverRequest empty = request();
        assertThat(memory.retrieveTopK(empty)).isEmpty();
        assertThat(keyword.retrieveTopK(empty)).isEmpty();
        assertThat(indexed.retrieveTopK(empty)).isEmpty();
        assertThat(router.retrieveTopK(empty)).isEmpty();
        assertThat(hybrid.retrieve(empty)).isEmpty();
        assertThat(qdrant.search(new double[]{.1, .2}, 5, List.of())).isEmpty();
        assertThat(statistics.getTotalChunkCount(List.of(), ak)).isZero();
        assertThat(statistics.getDocumentFrequency("shared", List.of(), ak)).isZero();
        assertThat(statistics.getAverageDocumentLength(List.of(), ak)).isZero();
        assertThat(redis.keys("rag:*")).isEmpty();
        server.verify(); // Any unexpected HTTP call fails the test immediately.
    }

    @Test
    void directCallsRejectForgedForeignScopeAndMissingAuthentication() {
        assert404(() -> indexed.retrieveTopK(request(bd)));
        assert404(() -> qdrant.search(new double[]{.1, .2}, 5, List.of(bd)));
        assert404(() -> statistics.getTotalChunkCount(List.of(bd), bk));
        assert404(() -> statistics.getDocumentFrequency("shared", List.of(bd), bk));
        assert404(() -> statistics.getAverageDocumentLength(List.of(bd), bk));
        SecurityContextHolder.clearContext();
        for (Runnable call : List.<Runnable>of(
                () -> memory.retrieveTopK(request(ad)), () -> indexed.retrieveTopK(request(ad)),
                () -> keyword.retrieveTopK(request(ad)), () -> router.retrieveTopK(request(ad)),
                () -> statistics.getTotalChunkCount(List.of(ad), ak),
                () -> qdrant.search(new double[]{.1,.2}, 5, List.of(ad)))) {
            assertThat(assertThrows(BusinessException.class, call::run).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        server.verify();
    }

    @Test
    void qdrantAndMysqlRehydrationDiscardForeignFailedAndMissingChunks() {
        long failed = document(alice.id(), ak, 2, "shared FAILED", "txt");
        expectHits(List.of(chunkId(ad), chunkId(bd), chunkId(failed), Long.MAX_VALUE), List.of(ad));
        assertDocs(indexed.retrieveTopK(request(ad)), ad);
        expectHits(List.of(chunkId(bd), chunkId(ad)), List.of(ad));
        assertThat(qdrant.search(new double[]{.1, .2}, 5, List.of(ad)))
                .extracting(VectorIndexSearchResult::getChunkId).containsExactly(chunkId(ad));
        server.verify();
    }

    @Test
    void qdrantServiceFailureFallsBackUsingExactlyTheSameDocumentIds() {
        server.expect(requestTo(searchUrl())).andExpect(jsonPath("$.filter.must[0].match.any[0]").value(ad))
                .andRespond(withServerError());
        assertDocs(router.retrieveTopK(request(ad)), ad);
        var captured = org.mockito.ArgumentCaptor.forClass(RetrieverRequest.class);
        verify(memory).retrieveTopK(captured.capture());
        assertThat(captured.getValue().getFilter().effectiveDocumentIds()).containsExactly(ad);
        server.verify();
    }

    @Test
    void authorizationErrorsDoNotTriggerFallback() {
        assert404(() -> router.retrieveTopK(request(bd)));
        verify(memory, never()).retrieveTopK(any());
        server.expect(requestTo(searchUrl())).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThrows(org.springframework.web.client.HttpClientErrorException.class,
                () -> router.retrieveTopK(request(ad)));
        verify(memory, never()).retrieveTopK(any());
        server.verify();
    }

    @Test
    void statisticsUseUserBoundVersionedScopesAndNeverGlobalCounts() {
        jdbc.update("INSERT INTO document_chunk(document_id,content,chunk_index,vector_id) VALUES (?, 'shared SECOND_B',2,'0.1,0.2')", bd);
        assertThat(statistics.getTotalChunkCount(List.of(ad), ak)).isEqualTo(1);
        assertThat(statistics.getDocumentFrequency("shared", List.of(ad), ak)).isEqualTo(1);
        assertThat(statistics.getAverageDocumentLength(List.of(ad), ak)).isPositive();
        assertThat(redis.keys("rag:bm25:kb:" + ak + ":*")).allMatch(key -> key.contains(":v2:"));
        jdbc.update("UPDATE document SET status=2 WHERE id=?", ad);
        assertThat(statistics.getTotalChunkCount(List.of(ad), ak)).isZero(); // Cached count cannot bypass status.
        authenticate(bob);
        assertThat(statistics.getTotalChunkCount(List.of(bd), bk)).isEqualTo(2);
        assert404(() -> statistics.getTotalChunkCount(List.of(ad), ak));
        assertThat(redis.keys("rag:*")).noneMatch(key -> key.contains("GLOBAL"));
    }

    @Test
    void cachedForeignAndForgedBodiesAreReplacedByCurrentMysqlContent() throws Exception {
        expectHits(List.of(chunkId(ad)), List.of(ad));
        assertSources(ask(alice, Map.of("documentId", ad, "knowledgeBaseId", ak)), ad);
        String key = redis.keys("rag:retrieve:kb:" + ak + ":v2:*").iterator().next();
        RetrieveResult poisoned = cache.get(key, RetrieveResult.class);
        RetrievedChunk own = poisoned.getChunks().get(0);
        own.getChunk().setContent("BOB_PRIVATE_FORGED_BODY");
        own.getChunk().setDocumentId(bd);
        DocumentChunk foreign = new DocumentChunk();
        foreign.setId(chunkId(bd)); foreign.setDocumentId(bd); foreign.setContent("BOB_PRIVATE");
        RetrievedChunk injected = new RetrievedChunk(); injected.setChunk(foreign);
        poisoned.setChunks(List.of(own, injected));
        cache.set(key, poisoned, Duration.ofMinutes(5));
        clearInvocations(llm, rerank, embedding);
        ResponseEntity<JsonNode> response = ask(alice, Map.of("documentId", ad, "knowledgeBaseId", ak));
        assertSources(response, ad);
        assertThat(data(response).path("sources").get(0).path("content").asText()).isEqualTo("shared ALICE_ONE");
        verify(llm).chat(anyString(), argThat(context -> context.contains("ALICE_ONE") && !context.contains("BOB_PRIVATE")));
        verifyNoInteractions(embedding, rerank); // Cache hit, but body was still read from MySQL.
        server.verify();
    }

    @Test
    void oldCacheNamespaceIsIgnoredAndAbCacheKeysRemainSeparate() {
        cache.set("rag:retrieve:kb:" + ak + ":legacy", Map.of("chunks", List.of()), Duration.ofMinutes(5));
        expectHits(List.of(chunkId(ad)), List.of(ad));
        assertSources(ask(alice, Map.of("documentId", ad, "knowledgeBaseId", ak)), ad);
        expectHits(List.of(chunkId(bd)), List.of(bd));
        assertSources(ask(bob, Map.of("documentId", bd, "knowledgeBaseId", bk)), bd);
        assertThat(redis.keys("rag:retrieve:kb:" + ak + ":v2:*")).hasSize(1);
        assertThat(redis.keys("rag:retrieve:kb:" + bk + ":v2:*")).hasSize(1);
        server.verify();
    }

    @Test
    void foreignHitsNeverReachRerankLlmOrSources() {
        expectHits(List.of(chunkId(ad), chunkId(bd)), List.of(ad));
        ResponseEntity<JsonNode> response = ask(alice, Map.of("documentId", ad));
        assertSources(response, ad);
        verify(rerank).rerank(anyString(), argThat(hits -> hits.stream()
                .allMatch(hit -> hit.getChunk().getDocumentId().equals(ad) && !hit.getChunk().getContent().contains("BOB_PRIVATE"))));
        verify(llm).chat(anyString(), argThat(context -> !context.contains("BOB_PRIVATE")));
        server.verify();
    }

    @Test
    void statusChangeDuringRerankCannotReachGenerationOrSources() {
        expectHits(List.of(chunkId(ad)), List.of(ad));
        doAnswer(call -> { jdbc.update("UPDATE document SET status=2 WHERE id=?", ad); return call.getArgument(1); })
                .when(rerank).rerank(anyString(), anyList());
        assertSources(ask(alice, Map.of("documentId", ad)));
        verify(llm).chat(anyString(), eq(""));
        server.verify();
    }

    @Test
    void ownershipChangeDuringGenerationPreventsAnswerReturn() {
        expectHits(List.of(chunkId(ad)), List.of(ad));
        when(llm.chat(anyString(), anyString())).thenAnswer(call -> {
            jdbc.update("UPDATE knowledge_base SET user_id=? WHERE id=?", bob.id(), ak);
            return "already generated";
        });
        assertThat(ask(alice, Map.of("documentId", ad)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        server.verify();
    }

    @Test
    void cacheHitWithDeletedSliceCannotReturnOldText() {
        expectHits(List.of(chunkId(ad)), List.of(ad));
        assertSources(ask(alice, Map.of("documentId", ad, "knowledgeBaseId", ak)), ad);
        jdbc.update("DELETE FROM document_chunk WHERE document_id=?", ad);
        clearInvocations(llm);
        assertSources(ask(alice, Map.of("documentId", ad, "knowledgeBaseId", ak)));
        verify(llm).chat(anyString(), eq(""));
        server.verify();
    }

    private void authenticate(User user) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("established-test-identity").header("alg", "RS256")
                        .subject(Long.toString(user.id())).build(), List.of()));
    }

    private RetrieverRequest request(Long... ids) {
        RetrieverRequest request = new RetrieverRequest();
        request.setQuestion("shared"); request.setQueryVector(new double[]{.1,.2});
        request.setVectorTopK(10); request.setKeywordTopK(10); request.setHybridTopK(10);
        RetrieveFilter filter = new RetrieveFilter(); filter.setDocumentIds(List.of(ids));
        filter.setUserId(bob.id()); // Deliberately untrusted; the current identity must win.
        request.setFilter(filter);
        return request;
    }

    private void assertDocs(List<RetrievedChunk> hits, Long... ids) {
        assertThat(hits).extracting(hit -> hit.getChunk().getDocumentId()).containsExactlyInAnyOrder(ids);
    }

    private void assert404(Runnable action) {
        assertThat(assertThrows(BusinessException.class, action::run).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private long chunkId(long documentId) {
        return jdbc.queryForObject("SELECT MIN(id) FROM document_chunk WHERE document_id=?", Long.class, documentId);
    }

    private String searchUrl() { return "http://qdrant.test/collections/chunks/points/search"; }

    private void expectHits(List<Long> chunkIds, List<Long> documentIds) {
        server.verify();
        server.reset();
        server.expect(requestTo(searchUrl())).andExpect(request -> {
            JsonNode body = json.readTree(((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString());
            List<Long> sent = new ArrayList<>();
            body.at("/filter/must/0/match/any").forEach(id -> sent.add(id.asLong()));
            assertThat(sent).containsExactlyElementsOf(documentIds);
        }).andRespond(withSuccess("{\"result\":" + chunkIds.stream()
                .map(id -> "{\"id\":" + id + ",\"score\":0.9}").collect(java.util.stream.Collectors.joining(",", "[", "]")) + "}",
                MediaType.APPLICATION_JSON));
    }

    private long document(long userId, long kb, int status, String content, String type) {
        jdbc.update("INSERT INTO document(name, user_id, knowledge_base_id, status, type) VALUES ('test',?,?,?,?)",
                userId, kb, status, type);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM document", Long.class);
        jdbc.update("INSERT INTO document_chunk(document_id, content, chunk_index, vector_id) VALUES (?,?,1,'0.1,0.2')", id, content);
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
                .map(source -> source.path("documentId").asLong()).toList()).containsExactlyInAnyOrder(ids);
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
