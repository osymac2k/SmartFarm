package kr.smartfarm.repository;

import java.util.List;
import java.util.Optional;
import kr.smartfarm.domain.Records.AppUser;
import kr.smartfarm.domain.Records.House;
import kr.smartfarm.domain.Records.Site;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** 사업장 / 온실(동) / 사용자 조회. */
@Repository
public class SiteRepository extends JdbcSupport {

    private static final RowMapper<Site> SITE = (rs, rowNum) -> new Site(
            rs.getLong("id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("timezone"),
            nullableDouble(rs, "latitude"),
            nullableDouble(rs, "longitude"));

    private static final RowMapper<House> HOUSE = (rs, rowNum) -> new House(
            rs.getLong("id"),
            rs.getLong("site_id"),
            rs.getString("name"),
            rs.getString("crop"),
            rs.getInt("sort_order"));

    private static final RowMapper<AppUser> USER = (rs, rowNum) -> new AppUser(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("display_name"),
            rs.getString("password_hash"),
            rs.getString("role"));

    public SiteRepository(JdbcTemplate jdbc) {
        super(jdbc);
    }

    public Optional<Site> findSite(long siteId) {
        return jdbc.query(
                        "SELECT id, code, name, timezone, latitude, longitude FROM site WHERE id = ?", SITE, siteId)
                .stream()
                .findFirst();
    }

    public List<Site> findAllSites() {
        return jdbc.query("SELECT id, code, name, timezone, latitude, longitude FROM site ORDER BY id", SITE);
    }

    public List<House> findHouses(long siteId) {
        return jdbc.query(
                """
                SELECT id, site_id, name, crop, sort_order
                  FROM house
                 WHERE site_id = ?
                 ORDER BY sort_order, id
                """,
                HOUSE,
                siteId);
    }

    public Optional<House> findHouse(long houseId) {
        return jdbc.query("SELECT id, site_id, name, crop, sort_order FROM house WHERE id = ?", HOUSE, houseId).stream()
                .findFirst();
    }

    public List<AppUser> findAllUsers() {
        return jdbc.query("SELECT id, username, display_name, password_hash, role FROM app_user ORDER BY id", USER);
    }

    public Optional<AppUser> findUser(String username) {
        return jdbc.query(
                        "SELECT id, username, display_name, password_hash, role FROM app_user WHERE username = ?",
                        USER,
                        username)
                .stream()
                .findFirst();
    }
}
