package kr.smartfarm.repository;

import java.util.List;
import kr.smartfarm.domain.Records.Notice;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 공지사항 SQL. */
@Repository
public class NoticeRepository extends JdbcSupport {

    private static final RowMapper<Notice> NOTICE = (rs, rowNum) -> new Notice(
            rs.getLong("id"),
            rs.getString("category"),
            rs.getString("title"),
            rs.getString("body"),
            rs.getString("published_at"),
            rs.getBoolean("is_pinned"));

    public NoticeRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public List<Notice> findAll(long siteId, int limit) {
        return jdbc.query(
                """
                SELECT id, category, title, body, published_at, is_pinned
                  FROM notice
                 WHERE site_id = ? OR site_id IS NULL
                 ORDER BY is_pinned DESC, published_at DESC, id DESC
                 LIMIT ?
                """,
                NOTICE,
                siteId,
                limit);
    }

    public long create(long siteId, String category, String title, String body, String publishedAt, boolean pinned) {
        return insert(
                """
                INSERT INTO notice (site_id, category, title, body, published_at, is_pinned)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                siteId, category, title, body, publishedAt, pinned ? 1 : 0);
    }
}
