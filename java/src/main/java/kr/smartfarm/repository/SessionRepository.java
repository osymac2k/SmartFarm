package kr.smartfarm.repository;

import java.util.Optional;
import kr.smartfarm.domain.Records.AppUser;
import kr.smartfarm.domain.Records.SessionUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 로그인 세션 SQL. */
@Repository
public class SessionRepository extends JdbcSupport {

    public SessionRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    /** 세션을 만든다. user 를 읽은 뒤에 비밀번호가 바뀌었다면 만들지 않고 false. */
    public boolean create(String tokenHash, AppUser user, String createdAt, String expiresAt) {
        return jdbc.update(
                        """
                        INSERT INTO auth_session (token_hash, user_id, created_at, expires_at)
                        SELECT ?, id, ?, ? FROM app_user WHERE id = ? AND password_hash = ?
                        """,
                        tokenHash, createdAt, expiresAt, user.id(), user.passwordHash())
                == 1;
    }

    public Optional<SessionUser> findUser(String tokenHash, String nowIso) {
        return jdbc
                .query(
                        """
                        SELECT u.username, u.display_name, u.role
                          FROM auth_session s
                          JOIN app_user u ON u.id = s.user_id
                         WHERE s.token_hash = ? AND s.expires_at > ?
                        """,
                        (rs, rowNum) -> new SessionUser(
                                rs.getString("username"), rs.getString("display_name"), rs.getString("role")),
                        tokenHash,
                        nowIso)
                .stream()
                .findFirst();
    }

    public void delete(String tokenHash) {
        jdbc.update("DELETE FROM auth_session WHERE token_hash = ?", tokenHash);
    }

    public void deleteExpired(String nowIso) {
        jdbc.update("DELETE FROM auth_session WHERE expires_at <= ?", nowIso);
    }

    /** 비밀번호를 바꾸고 기존 로그인을 모두 끊는다. */
    @Transactional
    public void setPassword(long userId, String passwordHash) {
        jdbc.update("UPDATE app_user SET password_hash = ? WHERE id = ?", passwordHash, userId);
        jdbc.update("DELETE FROM auth_session WHERE user_id = ?", userId);
    }
}
