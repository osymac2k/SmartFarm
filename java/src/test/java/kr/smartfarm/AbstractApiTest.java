package kr.smartfarm;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import kr.smartfarm.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** REST API 테스트 공통. */
abstract class AbstractApiTest extends AbstractIntegrationTest {

    @Autowired
    WebApplicationContext context;

    @Autowired
    AuthService auth;

    /** 로그인하지 않은 클라이언트. */
    protected MockMvc anonymous;

    /** 관리자로 로그인한 클라이언트. */
    protected MockMvc mvc;

    @BeforeEach
    void createClients() {
        anonymous = builder().build();
        mvc = loggedIn("smartfarm");
    }

    protected MockMvc loggedIn(String password) {
        String token = auth.login("evk0402", password, "127.0.0.1").token();
        return builder()
                .defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .build();
    }

    private DefaultMockMvcBuilder builder() {
        return MockMvcBuilders.webAppContextSetup(context)
                .defaultResponseCharacterEncoding(StandardCharsets.UTF_8);
    }
}
