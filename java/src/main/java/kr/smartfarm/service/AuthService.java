package kr.smartfarm.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.domain.Records.AppUser;
import kr.smartfarm.domain.Records.SessionUser;
import kr.smartfarm.repository.SessionRepository;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.util.PasswordHasher;
import kr.smartfarm.util.TimeUtil;
import kr.smartfarm.web.Views.LoginView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 로그인 세션과 제어 권한.
 *
 * <p>조회는 로그인 없이 가능하고, 상태를 바꾸는 요청은 모두 로그인이 필요하다(AuthInterceptor).
 * 토큰은 {@code Authorization: Bearer} 헤더로만 받는다. 쿠키를 쓰지 않으므로
 * 다른 웹 페이지가 사용자의 브라우저를 통해 장비를 조작할 수 없다.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private static final String DEMO_PASSWORD = "smartfarm";
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final Set<String> CONTROL_ROLES = Set.of("admin", "operator");
    private static final int MAX_FAILURES = 5;
    private static final Duration LOCK_TIME = Duration.ofSeconds(60);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DUMMY_HASH = PasswordHasher.hash(newToken());

    private final SessionRepository sessions;
    private final SiteRepository sites;
    private final SmartFarmProperties properties;
    private final Clock clock;

    private final Map<LoginKey, Failures> failures = new HashMap<>();

    public AuthService(
            SessionRepository sessions, SiteRepository sites, SmartFarmProperties properties, Clock clock) {
        this.sessions = sessions;
        this.sites = sites;
        this.properties = properties;
        this.clock = clock;
    }

    public LoginView login(String username, String password, String client) {
        Instant now = TimeUtil.nowUtc(clock);
        LoginKey key = new LoginKey(client, username);
        if (!tryAcquire(key, now)) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 많습니다. 1분 뒤 다시 시도하세요.");
        }

        AppUser user = sites.findUser(username).orElse(null);
        // 없는 아이디도 같은 시간이 걸리게 해 아이디 존재 여부를 숨긴다
        String stored = user != null ? user.passwordHash() : DUMMY_HASH;
        boolean valid = PasswordHasher.verify(password, stored) && user != null;
        String token = newToken();
        String nowIso = TimeUtil.toIso(now);
        String expiresAt = TimeUtil.toIso(now.plus(Duration.ofHours(properties.getSessionHours())));
        // 확인하는 사이에 비밀번호가 바뀌었다면 세션이 만들어지지 않는다
        if (!valid || !sessions.create(hashToken(token), user, nowIso, expiresAt)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다.");
        }
        resetFailures(key);
        sessions.deleteExpired(nowIso);
        return new LoginView(token, expiresAt, user.username(), user.displayName(), user.role());
    }

    public void logout(String authorization) {
        bearerToken(authorization).ifPresent(token -> sessions.delete(hashToken(token)));
    }

    /** 로그인한 사용자. 토큰이 없거나 만료됐으면 비어 있다. */
    public Optional<SessionUser> findUser(String authorization) {
        return bearerToken(authorization)
                .flatMap(token -> sessions.findUser(hashToken(token), TimeUtil.toIso(TimeUtil.nowUtc(clock))));
    }

    public SessionUser requireUser(String authorization) {
        return findUser(authorization)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."));
    }

    /** 상태를 바꾸는 모든 요청에 필요한 권한. */
    public SessionUser requireOperator(String authorization) {
        SessionUser user = requireUser(authorization);
        if (!CONTROL_ROLES.contains(user.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "제어 권한이 없는 계정입니다.");
        }
        return user;
    }

    /** 비밀번호를 바꾸고 그 계정의 로그인을 모두 해제한다. */
    public void changePassword(String username, String password) {
        AppUser user = sites.findUser(username)
                .orElseThrow(() -> new NotFoundException("계정을 찾을 수 없습니다: " + username));
        if (password != null && password.indexOf('\uFFFD') >= 0) { // 입력을 잘못된 문자 집합으로 읽었다
            throw new IllegalArgumentException("비밀번호의 글자를 읽을 수 없습니다. 환경변수 LANG=C.UTF-8 을 지정하고 다시 실행하세요.");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.equals(DEMO_PASSWORD)) {
            throw new IllegalArgumentException("8자 이상이고 데모 비밀번호와 다른 값을 입력하세요.");
        }
        sessions.setPassword(user.id(), PasswordHasher.hash(password));
    }

    /** 공개된 데모 비밀번호를 그대로 쓰는 계정. */
    public List<String> demoPasswordUsers() {
        return sites.findAllUsers().stream()
                .filter(user -> PasswordHasher.verify(DEMO_PASSWORD, user.passwordHash()))
                .map(AppUser::username)
                .toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnDemoPasswords() {
        for (String username : demoPasswordUsers()) {
            log.warn(
                    "{} 계정이 공개된 데모 비밀번호를 쓰고 있습니다. 다른 기기에서 접속하게 하기 전에 바꾸세요: "
                            + "java -jar smartfarm.jar --task=set-password --username={}",
                    username,
                    username);
        }
    }

    // ---------------------------------------------------------------- 연속 실패 제한
    /** 시도 1회를 먼저 세고 허용 여부를 돌려준다. 동시에 보낸 시도도 빠짐없이 센다. */
    private synchronized boolean tryAcquire(LoginKey key, Instant now) {
        // 오래된 기록을 정리해 메모리가 계속 늘지 않게 한다
        failures.values().removeIf(failed -> !failed.isRecent(now));
        Failures failed = failures.getOrDefault(key, new Failures(0, now));
        if (failed.count() >= MAX_FAILURES) {
            return false;
        }
        failures.put(key, new Failures(failed.count() + 1, now));
        return true;
    }

    private synchronized void resetFailures(LoginKey key) {
        failures.remove(key);
    }

    private record LoginKey(String client, String username) {
    }

    private record Failures(int count, Instant last) {

        boolean isRecent(Instant now) {
            return Duration.between(last, now).compareTo(LOCK_TIME) < 0;
        }
    }

    // ---------------------------------------------------------------- 토큰
    private static Optional<String> bearerToken(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        return Optional.of(authorization.substring(7).strip()).filter(token -> !token.isEmpty());
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hashToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("토큰 해시를 계산할 수 없습니다.", e);
        }
    }
}
