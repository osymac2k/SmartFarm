package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** 실제 포트로 접속해야 드러나는 동작. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.main.cloud-platform=kubernetes")
@DisplayName("웹 서버")
class ServerTest extends AbstractIntegrationTest {

    @LocalServerPort
    int port;

    @Test
    @DisplayName("꾸며 보낸 X-Forwarded-For 로는 로그인 제한을 피할 수 없다")
    void forwardedHeaderDoesNotBypassTheThrottle() throws Exception {
        List<Integer> statuses = new ArrayList<>();
        try (HttpClient http = HttpClient.newHttpClient()) {
            for (int count = 0; count < 6; count++) {
                HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", "192.0.2." + count)
                        .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"evk0402\",\"password\":\"wrong\"}"))
                        .build();
                statuses.add(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
        }
        assertThat(statuses).containsExactly(401, 401, 401, 401, 401, 429);
    }
}
