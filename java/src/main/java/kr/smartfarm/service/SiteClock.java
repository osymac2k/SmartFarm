package kr.smartfarm.service;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.repository.SiteRepository;
import kr.smartfarm.util.TimeUtil;
import org.springframework.stereotype.Service;

/** 사업장 표준시(site.timezone). 일정 판정·화면·시뮬레이터가 같은 표준시를 쓰게 한다. */
@Service
public class SiteClock {

    private final SiteRepository sites;
    private final SmartFarmProperties properties;
    private final Clock clock;

    public SiteClock(SiteRepository sites, SmartFarmProperties properties, Clock clock) {
        this.sites = sites;
        this.properties = properties;
        this.clock = clock;
    }

    public ZonedDateTime now() {
        return TimeUtil.localNow(clock, zone());
    }

    public ZoneId zone() {
        return sites.findSite(properties.getSiteId())
                .filter(site -> !site.timezone().isEmpty())
                .map(site -> ZoneId.of(site.timezone()))
                .orElseGet(properties::zone);
    }
}
