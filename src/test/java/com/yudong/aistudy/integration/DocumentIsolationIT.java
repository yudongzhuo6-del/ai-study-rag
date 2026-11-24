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
@SpringBootTest(classes = DocumentIsolationIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class DocumentIsolationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("document_isolation");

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
    @EnableConfigurationProperties({DocumentUploadProperties.class, MinioProperties.class})
    @MapperScan("com.yudong.aistudy.mapper")
    @Import({SecurityConfig.class, JwtConfig.class, PasswordConfig.class, CurrentUser.class,
            DatabaseUserDetailsService.class, DatabaseJwtAuthenticationConverter.class,
            JwtTokenService.class, RestSecurityHandler.class, AuthController.class, AuthServiceImpl.class,
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class,
            DocumentController.class, FileController.class, DocumentServiceImpl.class,
            DocumentAccessService.class, DocumentProcessingService.class, DocumentUploadValidationService.class})
    static class TestApplication {}

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @MockBean ObjectStorageService storage;
    @MockBean VectorIndexService vectors;
    @MockBean RedisCacheService cache;
    @MockBean DocumentChunkService chunks;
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
    }

    @Test
    void usersCanOnlyListAndAccessTheirOwnDocuments() {
        long ak = create(alice, "Alice"), bk = create(bob, "Bob");
        long ad = document(alice.id(), ak, 1), bd = document(bob.id(), bk, 2);
        assertThat(data(get("/document/list?userId=" + bob.id(), alice.token())).size()).isEqualTo(1);
        assertThat(data(get("/document/list", alice.token())).get(0).path("id").asLong()).isEqualTo(ad);
        assertThat(data(get("/document/list", bob.token())).get(0).path("id").asLong()).isEqualTo(bd);
        assertThat(data(get("/document/list?knowledgeBaseId=" + ak, alice.token())).size()).isEqualTo(1);
        assertThat(get("/document/list?knowledgeBaseId=" + bk, alice.token()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/document/" + ad + "/status", alice.token()).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(storage.generatePresignedUrl("object-" + ad)).thenReturn("https://download.example/test");
        assertThat(data(get("/file/" + ad + "/download-url", alice.token())).asText())
                .isEqualTo("https://download.example/test");
        clearInvocations(storage, executor, vectors, cache, chunks);
        for (long id : new long[]{bd, Long.MAX_VALUE}) {
            notFound(get("/document/" + id + "/status?userId=" + bob.id(), alice.token()));
            notFound(get("/file/" + id + "/download-url?userId=" + bob.id(), alice.token()));
            notFound(post("/document/" + id + "/retry?userId=" + bob.id(), alice.token(), null));
            notFound(delete(id, alice.token(), bob.id()));
        }
        assertThat(jdbc.queryForObject("SELECT status FROM document WHERE id=?", Integer.class, bd)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document WHERE id=?", Integer.class, ad)).isEqualTo(1);
        verifyNoInteractions(storage, executor, vectors, cache, chunks);
    }

    @Test
    void inconsistentDocumentAndKnowledgeBaseOwnersAreRejected() {
        long bk = create(bob, "Bob");
        long inconsistent = document(alice.id(), bk, 2);
        notFound(get("/document/" + inconsistent + "/status", alice.token()));
        notFound(get("/file/" + inconsistent + "/download-url", alice.token()));
        notFound(post("/document/" + inconsistent + "/retry", alice.token(), null));
        notFound(delete(inconsistent, alice.token(), alice.id()));
        assertThat(data(get("/document/list", alice.token())).isEmpty()).isTrue();
        assertThat(data(get("/document/list", bob.token())).isEmpty()).isTrue();
        verifyNoInteractions(storage, executor, vectors, cache, chunks);
    }

    @Test
    void uploadUsesTokenIdentityAndRejectsForeignKnowledgeBaseBeforeSideEffects() {
        long ak = create(alice, "Alice"), bk = create(bob, "Bob");
        assertThat(upload(bk, bob.id(), alice.token()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document", Integer.class)).isZero();
        verifyNoInteractions(storage, executor, vectors, cache, chunks);
        when(storage.upload(any(), eq(alice.id()), eq(ak))).thenReturn("new-object");
        JsonNode created = data(upload(ak, bob.id(), alice.token()));
        long id = created.path("documentId").asLong();
        assertThat(jdbc.queryForObject("SELECT user_id FROM document WHERE id=?", Long.class, id)).isEqualTo(alice.id());
        verify(storage).upload(any(), eq(alice.id()), eq(ak));
        verify(executor).execute(any(Runnable.class));
        assertThat(data(get("/document/list", bob.token())).isEmpty()).isTrue();
    }

    @Test
    void ownRetryAndDeleteWorkAndMutationsRecheckBothOwners() {
        long ak = create(alice, "Alice"), bk = create(bob, "Bob");
        long failed = document(alice.id(), ak, 2), success = document(alice.id(), ak, 1);
        assertThat(post("/document/" + failed + "/retry?userId=" + bob.id(), alice.token(), null)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT status FROM document WHERE id=?", Integer.class, failed)).isZero();
        verify(executor).execute(any(Runnable.class));
        assertThat(delete(success, alice.token(), bob.id()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document WHERE id=?", Integer.class, success)).isZero();
        verify(storage).delete("object-" + success);
        verify(vectors).deleteByDocumentId(success);
        // Direct mapper calls prove the mutation SQL itself checks document AND knowledge-base owner.
        long foreign = document(bob.id(), bk, 2), inconsistent = document(alice.id(), bk, 2);
        assertThat(mapper.retryOwned(foreign, alice.id(), bk)).isZero();
        assertThat(mapper.deleteOwned(foreign, alice.id(), bk)).isZero();
        assertThat(mapper.retryOwned(inconsistent, alice.id(), bk)).isZero();
        assertThat(mapper.deleteOwned(inconsistent, alice.id(), bk)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM document WHERE id=?", Integer.class, foreign)).isEqualTo(2);
    }

    @Test
    void unauthenticatedRequestsAndOldAddEndpointCannotCauseSideEffects() {
        long ak = create(alice, "Alice"), id = document(alice.id(), ak, 2);
        for (ResponseEntity<JsonNode> response : java.util.List.of(
                get("/document/list", null), get("/document/" + id + "/status", null),
                get("/file/" + id + "/download-url", null),
                post("/document/" + id + "/retry", null, null), delete(id, null, alice.id()),
                upload(ak, alice.id(), null))) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        ResponseEntity<JsonNode> old = post("/document/add", alice.token(),
                Map.of("userId", bob.id(), "knowledgeBaseId", ak, "objectKey", "forged-key", "fileUrl", "/etc/passwd"));
        assertThat(old.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM document", Integer.class)).isEqualTo(1);
        verifyNoInteractions(storage, executor, vectors, cache, chunks);
    }

    @Autowired com.yudong.aistudy.mapper.DocumentMapper mapper;

    private long document(long userId, long kb, int status) {
        jdbc.update("INSERT INTO document(name, user_id, knowledge_base_id, status, storage_type) VALUES ('test',?,?,?,'MINIO')",
                userId, kb, status);
        long id = jdbc.queryForObject("SELECT MAX(id) FROM document", Long.class);
        jdbc.update("UPDATE document SET object_key=? WHERE id=?", "object-" + id, id);
        return id;
    }

    private ResponseEntity<JsonNode> delete(long id, String token, long forgedUser) {
        return http.exchange("/document/delete/" + id + "?userId=" + forgedUser,
                HttpMethod.DELETE, new HttpEntity<>(headers(token)), JsonNode.class);
    }

    private ResponseEntity<JsonNode> upload(long kb, long forgedUser, String token) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource("sample text".getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            @Override public String getFilename() { return "notes.txt"; }
        });
        body.add("knowledgeBaseId", Long.toString(kb));
        body.add("userId", Long.toString(forgedUser));
        HttpHeaders headers = headers(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return http.exchange("/file/upload", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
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

    private JsonNode notFound(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().path("code").asInt()).isEqualTo(404);
        assertThat(response.getBody().path("message").asText()).isEqualTo("Document not found");
        return response.getBody();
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
