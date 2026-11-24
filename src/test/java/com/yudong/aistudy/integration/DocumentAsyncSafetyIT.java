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
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import com.yudong.aistudy.config.properties.DocumentUploadProperties;
import com.yudong.aistudy.config.properties.MinioProperties;
import com.yudong.aistudy.controller.DocumentController;
import com.yudong.aistudy.controller.FileController;
import com.yudong.aistudy.service.*;
import com.yudong.aistudy.service.impl.DocumentServiceImpl;
import com.yudong.aistudy.storage.ObjectStorageService;
import com.yudong.aistudy.rag.vectorindex.VectorIndexService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import java.util.concurrent.Executor;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import com.yudong.aistudy.model.DocumentTask;
import com.yudong.aistudy.model.entity.Document;
import com.yudong.aistudy.model.entity.DocumentChunk;
import com.yudong.aistudy.config.properties.ChunkDedupProperties;
import com.yudong.aistudy.config.properties.DocumentProcessingProperties;
import com.yudong.aistudy.service.impl.DocumentChunkServiceImpl;
import com.yudong.aistudy.rag.embedding.EmbeddingService;
import com.yudong.aistudy.rag.chunk.ChunkDedupService;
import com.yudong.aistudy.rag.split.SemanticTextSplitterService;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.security.core.context.SecurityContextHolder;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(classes = DocumentAsyncSafetyIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class DocumentAsyncSafetyIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("document_async_safety");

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
    @EnableConfigurationProperties({DocumentUploadProperties.class, MinioProperties.class, ChunkDedupProperties.class})
    @MapperScan("com.yudong.aistudy.mapper")
    @Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, CurrentUser.class,
            DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
            JwtTokenService.class, RestSecurityHandler.class, AuthController.class, AuthServiceImpl.class,
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class,
            DocumentController.class, FileController.class, DocumentServiceImpl.class,
            DocumentAccessService.class, DocumentProcessingService.class, DocumentUploadValidationService.class, DocumentChunkServiceImpl.class})
    static class TestApplication {}

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @MockBean ObjectStorageService storage;
    @MockBean VectorIndexService vectors;
    @MockBean RedisCacheService cache;
    @Autowired DocumentChunkService chunks;
    @Autowired DocumentProcessingService processing;
    @MockBean EmbeddingService embedding;
    @MockBean SemanticTextSplitterService splitter;
    @MockBean ChunkDedupService dedup;
    @SpyBean com.yudong.aistudy.mapper.DocumentChunkMapper chunkMapper;
    private final ConcurrentLinkedQueue<Runnable> queued = new ConcurrentLinkedQueue<>();
    private long kb;
    @MockBean(name = "documentTaskExecutor") Executor executor;
    private User alice;
    private User bob;

    @BeforeEach
    void registerUsers() {
        jdbc.update("DELETE FROM document_chunk");
        jdbc.update("DELETE FROM document");
        jdbc.update("DELETE FROM knowledge_base");
        alice = registerAndLogin();
        bob = registerAndLogin();
        kb = create(alice, "Async");
        queued.clear();
        SecurityContextHolder.clearContext();
        doAnswer(call -> { queued.add(call.getArgument(0)); return null; }).when(executor).execute(any());
        when(storage.download(anyString())).thenAnswer(call -> new ByteArrayInputStream("text".getBytes()));
        when(splitter.split(anyString())).thenReturn(List.of("first", "second"));
        when(dedup.dedup(anyList())).thenAnswer(call -> call.getArgument(0));
        when(dedup.calculateHash(anyString())).thenAnswer(call -> call.getArgument(0));
        doReturn("0.1,0.2").when(embedding).embed(anyString());
    }

    @Test
    void normalTaskRunsOnThreadWithoutSecurityContext() throws Exception {
        long id = document(alice.id(), kb, 0);
        assertThat(processing.submit(id)).isTrue();
        Runnable task = queued.remove();
        CompletableFuture.runAsync(() -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            task.run();
        }).get(10, TimeUnit.SECONDS);
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
        assertThat(chunkCount(id)).isEqualTo(2);
        verify(vectors, times(2)).upsertChunk(any(), any());
    }

    @Test
    void concurrentSubmissionsAndDuplicateExecutionOnlyPublishOnce() throws Exception {
        long id = document(alice.id(), kb, 0);
        CompletableFuture<?>[] submissions = new CompletableFuture[8];
        for (int i = 0; i < submissions.length; i++) {
            submissions[i] = CompletableFuture.runAsync(() -> processing.submit(id));
        }
        CompletableFuture.allOf(submissions).get(10, TimeUnit.SECONDS);
        assertThat(queued).hasSize(1);
        Runnable task = queued.remove();
        CompletableFuture.allOf(CompletableFuture.runAsync(task), CompletableFuture.runAsync(task))
                .get(10, TimeUnit.SECONDS);
        assertThat(chunkCount(id)).isEqualTo(2);
        verify(storage, times(1)).download(anyString());
        verify(vectors, times(2)).upsertChunk(any(), any());
    }

    @Test
    void missingForeignAndInvalidStatusNeverEnterQueue() {
        long foreignKb = create(bob, "Bob");
        long inconsistent = document(alice.id(), foreignKb, 0);
        assertThat(processing.submit(Long.MAX_VALUE)).isFalse();
        assertThat(processing.submit(inconsistent)).isFalse();
        for (int state : new int[]{1, 2, 3}) {
            assertThat(processing.submit(document(alice.id(), kb, state))).isFalse();
        }
        assertThat(queued).isEmpty();
        verifyNoInteractions(storage, vectors, embedding);
    }

    @Test
    void deletedOrOwnershipChangedQueuedTasksCannotWrite() {
        long deleted = document(alice.id(), kb, 0), changed = document(alice.id(), kb, 0);
        processing.submit(deleted);
        processing.submit(changed);
        jdbc.update("DELETE FROM document WHERE id=?", deleted);
        jdbc.update("UPDATE knowledge_base SET user_id=? WHERE id=?", bob.id(), kb);
        queued.forEach(Runnable::run);
        assertThat(chunkCount(deleted) + chunkCount(changed)).isZero();
        verifyNoInteractions(storage, vectors, embedding);
    }

    @Test
    void queueStateAndStorageChangesInvalidateTask() {
        long state = document(alice.id(), kb, 0), storageChanged = document(alice.id(), kb, 0);
        processing.submit(state);
        processing.submit(storageChanged);
        jdbc.update("UPDATE document SET status=1 WHERE id=?", state);
        jdbc.update("UPDATE document SET object_key='different' WHERE id=?", storageChanged);
        queued.forEach(Runnable::run);
        verifyNoInteractions(storage, vectors, embedding);
        assertThat(chunkCount(state) + chunkCount(storageChanged)).isZero();
    }

    @Test
    void recoveryReplacesProcessingAndQueuedAttemptsAndIgnoresBadOwners() {
        long pending = document(alice.id(), kb, 0), running = document(alice.id(), kb, 3);
        long invalid = document(bob.id(), kb, 0);
        processing.submit(pending);
        Runnable old = queued.remove();
        jdbc.update("UPDATE document SET process_token='old-running' WHERE id=?", running);
        DocumentProcessingProperties properties = new DocumentProcessingProperties();
        properties.setRecoveryEnabled(true);
        new DocumentProcessingRecovery(mapper, processing, properties).recoverUnfinishedDocuments();
        assertThat(queued).hasSize(2);
        old.run();
        verifyNoInteractions(storage, vectors);
        queued.forEach(Runnable::run);
        assertThat(mapper.selectById(pending).getStatus()).isEqualTo(1);
        assertThat(mapper.selectById(running).getStatus()).isEqualTo(1);
        assertThat(chunkCount(invalid)).isZero();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void recoveryInvalidatesRunningWorkerWithoutDeletingNewResults(boolean failOldWorker) throws Exception {
        long id = document(alice.id(), kb, 0);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(embedding.embed(anyString())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                if (failOldWorker) throw new IllegalStateException("old worker failed after replacement");
            }
            return "0.1,0.2";
        });
        processing.submit(id);
        CompletableFuture<Void> old = CompletableFuture.runAsync(queued.remove());
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            Document snapshot = mapper.selectById(id);
            processing.recover(snapshot);
            queued.remove().run();
            Document success = mapper.selectById(id);
            assertThat(success.getStatus()).isEqualTo(1);
            clearInvocations(vectors);
            release.countDown();
            old.get(10, TimeUnit.SECONDS);
            assertThat(mapper.selectById(id)).isEqualTo(success);
            assertThat(chunkCount(id)).isEqualTo(2);
            verifyNoInteractions(vectors);
        } finally {
            release.countDown();
            old.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void staleRecoverySnapshotCannotResetCompletedTask() {
        long id = document(alice.id(), kb, 0);
        processing.submit(id);
        Document snapshot = mapper.selectById(id);
        queued.remove().run();
        processing.recover(snapshot);
        assertThat(queued).isEmpty();
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
    }

    @Test
    void changedOwnershipDuringEmbeddingPreventsPublication() {
        long id = document(alice.id(), kb, 0);
        when(embedding.embed(anyString())).thenAnswer(call -> {
            jdbc.update("UPDATE document SET user_id=? WHERE id=?", bob.id(), id);
            return "0.1,0.2";
        });
        processing.submit(id);
        queued.remove().run();
        assertThat(chunkCount(id)).isZero();
        verifyNoInteractions(vectors);
    }

    @Test
    void parsingFailureMarksFailedWithoutChunks() {
        long id = document(alice.id(), kb, 0);
        jdbc.update("UPDATE document SET name='broken.pdf' WHERE id=?", id);
        processing.submit(id);
        queued.remove().run();
        assertFailedWithoutChunks(id);
        verify(vectors, never()).upsertChunk(any(), any());
    }

    @Test
    void embeddingFailureCanRetryWithNewToken() {
        long id = document(alice.id(), kb, 0);
        when(embedding.embed(anyString())).thenThrow(new IllegalStateException("embedding unavailable"));
        processing.submit(id);
        queued.remove().run();
        assertFailedWithoutChunks(id);
        String oldToken = mapper.selectById(id).getProcessToken();
        doReturn("0.1,0.2").when(embedding).embed(anyString());
        assertThat(post("/document/" + id + "/retry", alice.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mapper.selectById(id).getProcessToken()).isNotEqualTo(oldToken);
        queued.remove().run();
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
        assertThat(chunkCount(id)).isEqualTo(2);
    }

    @Test
    void mysqlInsertFailureRollsBackChunksAndCleansPartialVectors() {
        long id = document(alice.id(), kb, 0);
        doThrow(new org.springframework.dao.DataIntegrityViolationException("insert failure"))
                .when(chunkMapper).insert(argThat((DocumentChunk chunk) -> chunk != null && chunk.getChunkIndex() == 2));
        processing.submit(id);
        queued.remove().run();
        assertFailedWithoutChunks(id);
        verify(vectors, times(1)).upsertChunk(any(), any());
        verify(vectors, atLeast(2)).deleteByDocumentId(id);
    }

    @Test
    void qdrantFailureRollsBackChunksAndCleansPartialVectors() {
        long id = document(alice.id(), kb, 0);
        doThrow(new IllegalStateException("qdrant unavailable")).when(vectors).upsertChunk(any(), any());
        processing.submit(id);
        queued.remove().run();
        assertFailedWithoutChunks(id);
        verify(vectors, atLeast(2)).deleteByDocumentId(id);
    }

    @Test
    void cacheFailureDoesNotUndoCommittedSuccess() {
        long id = document(alice.id(), kb, 0);
        when(cache.deleteByPrefix(anyString())).thenThrow(new IllegalStateException("redis unavailable"));
        processing.submit(id);
        queued.remove().run();
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
        assertThat(chunkCount(id)).isEqualTo(2);
    }

    @Test
    void recoveryCannotResetTaskWhileItPublishes() throws Exception {
        long id = document(alice.id(), kb, 0);
        CountDownLatch publishing = new CountDownLatch(1), release = new CountDownLatch(1);
        doAnswer(call -> {
            publishing.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return null;
        }).when(vectors).upsertChunk(any(), any());
        processing.submit(id);
        CompletableFuture<Void> worker = CompletableFuture.runAsync(queued.remove());
        CompletableFuture<Void> recovery = null;
        try {
            assertThat(publishing.await(5, TimeUnit.SECONDS)).isTrue();
            Document snapshot = mapper.selectById(id);
            CountDownLatch recoveryStarted = new CountDownLatch(1);
            recovery = CompletableFuture.runAsync(() -> {
                recoveryStarted.countDown();
                processing.recover(snapshot);
            });
            assertThat(recoveryStarted.await(5, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            worker.get(10, TimeUnit.SECONDS);
            recovery.get(10, TimeUnit.SECONDS);
            assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
            assertThat(queued).isEmpty();
            assertThat(chunkCount(id)).isEqualTo(2);
        } finally {
            release.countDown();
            worker.get(10, TimeUnit.SECONDS);
            if (recovery != null) recovery.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void disabledAccountCannotRunQueuedWork() {
        long id = document(alice.id(), kb, 0);
        processing.submit(id);
        jdbc.update("UPDATE app_user SET enabled=0 WHERE id=?", alice.id());
        queued.remove().run();
        assertThat(chunkCount(id)).isZero();
        verifyNoInteractions(storage, vectors, embedding);
    }

    @Test
    void reusableChunksMustHaveTheSameOwnerAndKnowledgeBase() {
        String content = "A sufficiently long identical chunk for deduplication verification";
        long foreign = document(bob.id(), kb, 1);
        jdbc.update("INSERT INTO document_chunk(document_id, content, chunk_index, content_hash, vector_id) VALUES (?,?,1,?,?)",
                foreign, content, "same-hash", "9.0,9.0");
        when(splitter.split(anyString())).thenReturn(List.of(content));
        when(dedup.calculateHash(content)).thenReturn("same-hash");
        long id = document(alice.id(), kb, 0);
        processing.submit(id);
        queued.remove().run();
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(1);
        verify(embedding).embed(content);
        assertThat(jdbc.queryForObject("SELECT vector_id FROM document_chunk WHERE document_id=?", String.class, id))
                .isEqualTo("0.1,0.2");
        // A subsequent document of the same owner can reuse the successfully published vector.
        clearInvocations(embedding);
        long own = document(alice.id(), kb, 0);
        processing.submit(own);
        queued.remove().run();
        assertThat(mapper.selectById(own).getStatus()).isEqualTo(1);
        verifyNoInteractions(embedding);
    }

    private long chunkCount(long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM document_chunk WHERE document_id=?", Long.class, id);
    }

    private void assertFailedWithoutChunks(long id) {
        assertThat(mapper.selectById(id).getStatus()).isEqualTo(2);
        assertThat(mapper.selectById(id).getProcessError()).isNotBlank();
        assertThat(chunkCount(id)).isZero();
    }

    @Autowired com.yudong.aistudy.mapper.DocumentMapper mapper;

    private long document(long userId, long kb, int status) {
        jdbc.update("INSERT INTO document(name, user_id, knowledge_base_id, status, storage_type) VALUES ('test',?,?,?,'MINIO')",
                userId, kb, status);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM document", Long.class);
        jdbc.update("UPDATE document SET object_key=? WHERE id=?", "object-" + id, id);
        return id;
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
