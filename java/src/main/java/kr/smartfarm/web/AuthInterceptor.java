package kr.smartfarm.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import kr.smartfarm.service.AuthService;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 상태를 바꾸는 /api 요청의 로그인 검사(적용 경로는 WebConfig).
 *
 * <p>엔드포인트마다 따로 검사하지 않고 여기서 한 번에 막는다. 새 엔드포인트를 추가해도 빠뜨릴 수 없고,
 * 요청 본문을 해석하기 전에 실행된다.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    /** 로그인한 사용자(SessionUser)를 담는 요청 속성. */
    public static final String USER = "smartfarm.user";

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final AuthService auth;

    public AuthInterceptor(AuthService auth) {
        this.auth = auth;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!READ_METHODS.contains(request.getMethod())) {
            request.setAttribute(USER, auth.requireOperator(request.getHeader(HttpHeaders.AUTHORIZATION)));
        }
        return true;
    }
}
