package com.yudong.aistudy.integration;

import com.yudong.aistudy.model.entity.Document;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.yudong.aistudy.mapper.DocumentChunkMapper;
import com.yudong.aistudy.mapper.DocumentMapper;
import com.yudong.aistudy.mapper.KnowledgeBaseMapper;
import com.yudong.aistudy.model.DocumentStatus;
import com.yudong.aistudy.model.entity.DocumentChunk;
import com.yudong.aistudy.model.entity.KnowledgeBase;
import com.yudong.aistudy.rag.embedding.EmbeddingService;
import com.yudong.aistudy.rag.vector.VectorUtils;
import com.yudong.aistudy.rag.vectorindex.VectorIndexService;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import com.yudong.aistudy.support.JwtTestKeys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Real infrastructure and HTTP endpoints; only the remote model provider is a local stub. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=",
        "spring.flyway.baseline-on-migrate=false",
        "rag.vector-index.enabled=true",
        "rag.vector-index.initialize-on-startup=true",
        "rag.vector-index.collection-name=integration_chunks",
        "rag.vector-index.dimension=1024",
        "rag.vector-index.distance=Cosine",
        "storage.minio.bucket=integration-documents",
        "storage.minio.access-key=integration",
        "storage.minio.secret-key=integration-secret",
        "openai.embedding.api-key=integration-only",
        "openai.embedding.model=integration-embedding",
        "llm.api-key=integration-only",
        "rag.rerank.api-key=integration-only",
        "rag.query-rewrite.llm-api-key=integration-only",
        "eval.judge.api-key=integration-only",
        "eval.judge.enabled=false",
        "rag.rerank.enabled=false",
        "rag.query-rewrite.enabled=false",
        "rag.splitter.semantic-enabled=false",
        "rag.embedding.cache-enabled=true",
        "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"
})
class DocumentPipelineIT {

    // Digests pin the tested images; no fixed host ports, reusable containers or local data mounts.
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("rag_integration");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(
            "redis:7-alpine@sha256:858f009f9709ce576febc734aa78b8f6d624b82571f9ddb6bda4377c833b3499")
            .withExposedPorts(6379).waitingFor(Wait.forListeningPort());

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>(
            "quay.io/minio/minio@sha256:14cea493d9a34af32f524e538b8346cf79f3321eff8e708c1e2960462bd8936e")
            .withEnv("MINIO_ROOT_USER", "integration")
            .withEnv("MINIO_ROOT_PASSWORD", "integration-secret")
            .withCommand("server", "/data")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    @Container
    static final GenericContainer<?> QDRANT = new GenericContainer<>(
            "qdrant/qdrant@sha256:12364fe851b9f17356fc88189fc06d1b521262e04659ec7345975b00c9246a10")
            .withExposedPorts(6333)
            .waitingFor(Wait.forHttp("/readyz").forPort(6333));

    static final AtomicBoolean FAIL_EMBEDDING = new AtomicBoolean();
    static final AtomicInteger EMBEDDING_CALLS = new AtomicInteger();
    static final MockWebServer MODEL = modelServer();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.private-key-base64", () -> JwtTestKeys.PRIVATE_KEY_BASE64);
        registry.add("security.jwt.public-key-base64", () -> JwtTestKeys.PUBLIC_KEY_BASE64);
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("storage.minio.endpoint", () -> url(MINIO, 9000));
        registry.add("rag.vector-index.base-url", () -> url(QDRANT, 6333));
        registry.add("openai.embedding.base-url", () -> MODEL.url("/embeddings").toString());
        // Any unintended LLM calls fail locally instead of reaching a real provider.
        registry.add("llm.base-url", () -> MODEL.url("/chat").toString());
        registry.add("eval.judge.base-url", () -> MODEL.url("/judge").toString());
        registry.add("rag.rerank.base-url", () -> MODEL.url("/rerank").toString());
        registry.add("rag.query-rewrite.llm-base-url", () -> MODEL.url("/rewrite").toString());
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired KnowledgeBaseMapper knowledgeBases;
    @Autowired DocumentMapper documents;
    @Autowired DocumentChunkMapper chunks;
    @Autowired StringRedisTemplate redis;
    @Autowired MinioClient minio;
    @Autowired EmbeddingService embeddings;
    @Autowired VectorIndexService vectors;

    private ClientHttpRequestInterceptor bearerInterceptor;
    private String loginUsername;
    private long loginUserId;
    private String loginToken;

    @BeforeEach
    void authenticateApiRequests() {
        loginUsername = "integration_" + UUID.randomUUID().toString().replace('-', '_');
        Map<String, String> credentials = Map.of("username", loginUsername, "password", "integration-test-password");
        assertThat(http.postForEntity("/auth/register", credentials, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> login = http.postForEntity("/auth/login", credentials, JsonNode.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        loginUserId = login.getBody().at("/data/user/id").asLong();
        loginToken = login.getBody().at("/data/accessToken").asText();
        assertThat(loginToken).isNotBlank();
        bearerInterceptor = (request, body, execution) -> {
            // Do not forward the API token to Qdrant or presigned MinIO URLs.
            if (request.getURI().toString().startsWith(http.getRootUri() + "/")) {
                request.getHeaders().setBearerAuth(loginToken);
            }
            return execution.execute(request, body);
        };
        http.getRestTemplate().getInterceptors().add(bearerInterceptor);
    }

    @AfterEach
    void removeApiAuthentication() {
        http.getRestTemplate().getInterceptors().remove(bearerInterceptor);
    }

    @Test
    void protectsBusinessEndpointsAndAuthenticatesAgainstRealDatabase() {
        TestRestTemplate anonymous = new TestRestTemplate();
        ResponseEntity<JsonNode> missing = anonymous.getForEntity(http.getRootUri() + "/test", JsonNode.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(missing.getBody().path("code").asInt()).isEqualTo(401);
        assertThat(http.getForEntity("/test", JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> wrongPassword = anonymous.postForEntity(http.getRootUri() + "/auth/login",
                Map.of("username", loginUsername, "password", "wrong-password"), JsonNode.class);
        assertThat(wrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPassword.getBody().path("message").asText()).isEqualTo("Invalid username or password");
    }

    @AfterAll
    static void stopModelServer() throws IOException {
        MODEL.shutdown();
    }

    @Test
    void initializesEmptyDatabaseAndQdrantOnStartup() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
        assertThat(jdbc.queryForList("SELECT type FROM flyway_schema_history", String.class))
                .containsOnly("SQL");
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class)).contains("document", "document_chunk", "knowledge_base", "chat_session",
                "chat_message", "eval_dataset", "eval_case", "eval_run", "eval_case_result", "app_user");
        assertThat(jdbc.queryForObject("SELECT data_type FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'document_chunk' AND column_name = 'vector_id'", String.class))
                .isEqualTo("mediumtext");

        JsonNode collection = http.getForObject(url(QDRANT, 6333) + "/collections/integration_chunks", JsonNode.class);
        assertThat(collection.at("/result/config/params/vectors/size").asInt()).isEqualTo(1024);
        assertThat(collection.at("/result/config/params/vectors/distance").asText()).isEqualTo("Cosine");
    }

    @Test
    void uploadsIndexesDownloadsCachesAndDeletesDocument() throws Exception {
        long kb = createKnowledgeBase();
        String text = "Integration test document " + UUID.randomUUID() + ". "
                + "This document verifies persistent storage, embedding cache and vector retrieval across real containers.";
        byte[] original = text.getBytes(StandardCharsets.UTF_8);
        String retrievalCache = "rag:retrieve:kb:" + kb + ":old";
        String bm25Cache = "rag:bm25:kb:" + kb + ":old";
        String unrelatedCache = "integration:unrelated:" + kb;
        redis.opsForValue().set(retrievalCache, "stale");
        redis.opsForValue().set(bm25Cache, "stale");
        redis.opsForValue().set(unrelatedCache, "keep");

        ResponseEntity<JsonNode> upload = upload(kb, original);
        assertThat(upload.getStatusCode()).isEqualTo(HttpStatus.OK);
        long id = upload.getBody().at("/data/documentId").asLong();
        assertThat(id).isPositive();
        awaitStatus(id, DocumentStatus.SUCCESS);
        assertThat(redis.hasKey(retrievalCache)).isFalse();
        assertThat(redis.hasKey(bm25Cache)).isFalse();
        assertThat(redis.opsForValue().get(unrelatedCache)).isEqualTo("keep");

        List<DocumentChunk> stored = chunks.selectList(new LambdaQueryWrapper<DocumentChunk>()
                .eq(DocumentChunk::getDocumentId, id));
        assertThat(stored).hasSize(1);
        DocumentChunk chunk = stored.get(0);
        double[] vector = VectorUtils.parseVector(chunk.getVectorId());
        assertThat(vector).hasSize(1024);
        assertThat(chunk.getVectorId().length()).isGreaterThan(128);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(inspectVectors(vector, 5, List.of(id)))
                        .anySatisfy(hit -> assertThat(hit.getChunkId()).isEqualTo(chunk.getId())));

        String cacheKey = "rag:embedding:integration-embedding:" + HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(chunk.getContent().getBytes(StandardCharsets.UTF_8)));
        assertThat(redis.opsForValue().get(cacheKey)).isEqualTo(chunk.getVectorId());
        assertThat(redis.getExpire(cacheKey)).isPositive();
        int callsBeforeCacheHit = EMBEDDING_CALLS.get();
        assertThat(embeddings.embed(chunk.getContent())).isEqualTo(chunk.getVectorId());
        assertThat(EMBEDDING_CALLS.get()).isEqualTo(callsBeforeCacheHit);

        JsonNode download = http.getForObject("/file/" + id + "/download-url?userId=1", JsonNode.class);
        // The signed URL is already encoded; using the String overload would encode it again.
        ResponseEntity<byte[]> file = http.getForEntity(URI.create(download.path("data").asText()), byte[].class);
        assertThat(file.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(file.getBody()).isEqualTo(original);
        assertThat(http.getForEntity("/file/" + id + "/download-url?userId=2", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(upload(kb, original).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document WHERE knowledge_base_id = ?", Integer.class, kb))
                .isEqualTo(1);

        String objectKey = documents.selectById(id).getObjectKey();
        redis.opsForValue().set(retrievalCache, "stale");
        redis.opsForValue().set(bm25Cache, "stale");
        ResponseEntity<JsonNode> deletion = http.exchange("/document/delete/" + id + "?userId=1",
                HttpMethod.DELETE, HttpEntity.EMPTY, JsonNode.class);
        assertThat(deletion.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(deletion.getBody().at("/data/fileDeleted").asBoolean()).isTrue();
        assertThat(documents.selectById(id)).isNull();
        assertThat(chunks.selectCount(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, id)))
                .isZero();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(inspectVectors(vector, 5, List.of(id))).isEmpty());
        ErrorResponseException missing = assertThrows(ErrorResponseException.class, () ->
                minio.statObject(StatObjectArgs.builder().bucket("integration-documents").object(objectKey).build()));
        assertThat(missing.errorResponse().code()).isEqualTo("NoSuchKey");
        assertThat(redis.hasKey(retrievalCache)).isFalse();
        assertThat(redis.hasKey(bm25Cache)).isFalse();
        assertThat(redis.opsForValue().get(unrelatedCache)).isEqualTo("keep");
    }

    @Test
    void failedEmbeddingCanBeRetriedWithoutReuploadingFile() {
        long kb = createKnowledgeBase();
        long id;
        FAIL_EMBEDDING.set(true);
        try {
            ResponseEntity<JsonNode> response = upload(kb, ("Retry fixture " + UUID.randomUUID())
                    .getBytes(StandardCharsets.UTF_8));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            id = response.getBody().at("/data/documentId").asLong();
            awaitStatus(id, DocumentStatus.FAILED);
            assertThat(documents.selectById(id).getProcessError()).contains("503");
            assertThat(chunks.selectCount(new LambdaQueryWrapper<DocumentChunk>()
                    .eq(DocumentChunk::getDocumentId, id))).isZero();
        } finally {
            FAIL_EMBEDDING.set(false);
        }
        assertThat(http.postForEntity("/document/" + id + "/retry?userId=1", null, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        awaitStatus(id, DocumentStatus.SUCCESS);
        assertThat(documents.selectById(id).getProcessError()).isNull();
        DocumentChunk chunk = chunks.selectOne(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, id));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(inspectVectors(VectorUtils.parseVector(chunk.getVectorId()), 5, List.of(id)))
                        .anySatisfy(hit -> assertThat(hit.getChunkId()).isEqualTo(chunk.getId())));
    }

    @Test
    void crossUserRequestsLeaveRealMinioAndPipelineDataUntouched() throws Exception {
        String aliceToken = loginToken;
        long aliceId = loginUserId;
        long ak = createKnowledgeBase();
        long ad = upload(ak, ("Alice " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8))
                .getBody().at("/data/documentId").asLong();
        awaitStatus(ad, DocumentStatus.SUCCESS);

        Map<String, String> credentials = Map.of("username", "bob_" + UUID.randomUUID().toString().replace('-', '_'),
                "password", "integration-test-password");
        assertThat(http.postForEntity("/auth/register", credentials, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode bob = http.postForObject("/auth/login", credentials, JsonNode.class);
        loginToken = bob.at("/data/accessToken").asText();
        loginUserId = bob.at("/data/user/id").asLong();
        long bk = createKnowledgeBase();
        long bd = upload(bk, ("Bob " + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8))
                .getBody().at("/data/documentId").asLong();
        awaitStatus(bd, DocumentStatus.SUCCESS);
        Document before = documents.selectById(bd);
        long chunkCount = chunks.selectCount(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, bd));
        int embeddingCalls = EMBEDDING_CALLS.get();

        loginToken = aliceToken;
        loginUserId = aliceId;
        assertThat(http.getForEntity("/document/" + bd + "/status?userId=" + before.getUserId(), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.getForEntity("/file/" + bd + "/download-url?userId=" + before.getUserId(), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.postForEntity("/document/" + bd + "/retry?userId=" + before.getUserId(), null, JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(http.exchange("/document/delete/" + bd + "?userId=" + before.getUserId(),
                HttpMethod.DELETE, HttpEntity.EMPTY, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(upload(bk, "forbidden upload".getBytes(StandardCharsets.UTF_8)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(documents.selectById(bd)).isEqualTo(before);
        assertThat(chunks.selectCount(new LambdaQueryWrapper<DocumentChunk>().eq(DocumentChunk::getDocumentId, bd)))
                .isEqualTo(chunkCount);
        assertThat(EMBEDDING_CALLS.get()).isEqualTo(embeddingCalls);
        assertThat(minio.statObject(StatObjectArgs.builder().bucket("integration-documents")
                .object(before.getObjectKey()).build()).size()).isEqualTo(before.getFileSize());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document WHERE knowledge_base_id=?", Integer.class, bk))
                .isEqualTo(1);
    }

    private List<com.yudong.aistudy.rag.vectorindex.VectorIndexSearchResult> inspectVectors(
            double[] vector, int topK, List<Long> documentIds) {
        JsonNode response = http.postForObject(url(QDRANT, 6333) + "/collections/integration_chunks/points/search",
                Map.of("vector", java.util.Arrays.stream(vector).boxed().toList(), "limit", topK,
                        "filter", Map.of("must", List.of(Map.of("key", "documentId", "match", Map.of("any", documentIds))))),
                JsonNode.class);
        List<com.yudong.aistudy.rag.vectorindex.VectorIndexSearchResult> results = new java.util.ArrayList<>();
        for (JsonNode point : response.path("result")) {
            var hit = new com.yudong.aistudy.rag.vectorindex.VectorIndexSearchResult();
            hit.setChunkId(point.path("id").asLong());
            hit.setScore(point.path("score").asDouble());
            results.add(hit);
        }
        return results;
    }

    private long createKnowledgeBase() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setName("Integration " + UUID.randomUUID());
        kb.setUserId(loginUserId);
        knowledgeBases.insert(kb);
        return kb.getId();
    }

    private ResponseEntity<JsonNode> upload(long kb, byte[] bytes) {
        ByteArrayResource file = new ByteArrayResource(bytes) {
            @Override public String getFilename() { return "integration.txt"; }
        };
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", file);
        body.add("userId", "1");
        body.add("knowledgeBaseId", Long.toString(kb));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return http.postForEntity("/file/upload", new HttpEntity<>(body, headers), JsonNode.class);
    }

    private void awaitStatus(long id, int expected) {
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            JsonNode status = http.getForObject("/document/" + id + "/status?userId=1", JsonNode.class);
            assertThat(status.at("/data/status").asInt(-1)).as("Document status: %s", status).isEqualTo(expected);
        });
    }

    private static String url(GenericContainer<?> container, int port) {
        return "http://" + container.getHost() + ":" + container.getMappedPort(port);
    }

    private static MockWebServer modelServer() {
        MockWebServer server = new MockWebServer();
        String vector = String.join(",", Collections.nCopies(1024, "0.03125"));
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if (!"POST".equals(request.getMethod()) || !"/embeddings".equals(request.getPath())) {
                    return new MockResponse().setResponseCode(404);
                }
                EMBEDDING_CALLS.incrementAndGet();
                if (FAIL_EMBEDDING.get()) {
                    return new MockResponse().setResponseCode(503).setBody("Synthetic embedding outage");
                }
                return new MockResponse().setHeader("Content-Type", "application/json")
                        .setBody("{\"data\":[{\"embedding\":[" + vector + "]}]}");
            }
        });
        try {
            server.start(java.net.InetAddress.getLoopbackAddress(), 0);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot start local model stub", e);
        }
        return server;
    }
}
