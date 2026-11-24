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
@SpringBootTest(classes = KnowledgeBaseIsolationIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.import=",
                "mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl"})
class KnowledgeBaseIsolationIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.39")
            .withDatabaseName("knowledge_base_isolation");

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
            KnowledgeBaseController.class, KnowledgeBaseServiceImpl.class, GlobalExceptionHandler.class})
    static class TestApplication {}

    @Autowired TestRestTemplate http;
    private User alice;
    private User bob;

    @BeforeEach
    void registerUsers() {
        alice = registerAndLogin();
        bob = registerAndLogin();
    }

    @Test
    void newUsersHaveEmptyLists() {
        assertThat(data(get("/knowledge-base/list", alice.token())).isEmpty()).isTrue();
        assertThat(data(get("/knowledge-base/list", bob.token())).isEmpty()).isTrue();
    }

    @Test
    void usersSeeOnlyTheirOwnListsAndDetails() {
        long a1 = create(alice, "Alice one");
        long a2 = create(alice, "Alice two");
        long b1 = create(bob, "Bob one");
        assertIds(alice, a2, a1);
        assertIds(bob, b1);
        assertThat(data(get("/knowledge-base/" + a1, alice.token())).path("userId").asLong())
                .isEqualTo(alice.id());
        assertThat(data(get("/knowledge-base/" + b1, bob.token())).path("userId").asLong())
                .isEqualTo(bob.id());

        JsonNode missing = notFound(get("/knowledge-base/" + Long.MAX_VALUE, alice.token()));
        assertThat(notFound(get("/knowledge-base/" + b1, alice.token()))).isEqualTo(missing);
        assertThat(notFound(get("/knowledge-base/" + a1, bob.token()))).isEqualTo(missing);
    }

    @Test
    void forgedOwnerInBodyOrQueryCannotChangeOwnershipOrScope() {
        JsonNode created = data(post("/knowledge-base", alice.token(),
                Map.of("name", "Owned by Alice", "userId", bob.id())));
        long id = created.path("id").asLong();
        assertThat(created.path("userId").asLong()).isEqualTo(alice.id());
        assertIds(alice, id);
        assertIds(bob);
        assertThat(data(get("/knowledge-base/" + id + "?userId=" + bob.id(), alice.token()))
                .path("userId").asLong()).isEqualTo(alice.id());
        assertThat(data(get("/knowledge-base/list?userId=" + alice.id(), bob.token())).isEmpty()).isTrue();
        notFound(get("/knowledge-base/" + id + "?userId=" + alice.id(), bob.token()));
    }

    @Test
    void allThreeEndpointsRejectUnauthenticatedRequests() {
        long id = create(alice, "Private");
        for (ResponseEntity<JsonNode> response : java.util.List.of(
                post("/knowledge-base", null, Map.of("name", "Anonymous", "userId", alice.id())),
                get("/knowledge-base/list", null), get("/knowledge-base/" + id, null))) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(response.getBody().path("code").asInt()).isEqualTo(401);
        }
        assertIds(alice, id);
    }

    @Test
    void nonexistentAndNonpositiveIdsReturn404() {
        for (long id : new long[]{Long.MAX_VALUE, 0, -1}) {
            notFound(get("/knowledge-base/" + id, alice.token()));
        }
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

    private void assertIds(User user, Long... expected) {
        JsonNode list = data(get("/knowledge-base/list", user.token()));
        assertThat(list.isArray()).isTrue();
        assertThat(StreamSupport.stream(list.spliterator(), false).map(item -> item.path("id").asLong()).toList())
                .containsExactly(expected);
    }

    private JsonNode data(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data");
    }

    private JsonNode notFound(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().path("code").asInt()).isEqualTo(404);
        assertThat(response.getBody().path("message").asText()).isEqualTo("Knowledge base not found");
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
