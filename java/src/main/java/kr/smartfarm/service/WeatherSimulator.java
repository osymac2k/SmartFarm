package kr.smartfarm.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Random;
import kr.smartfarm.config.SmartFarmProperties;
import kr.smartfarm.repository.WeatherRepository;
import kr.smartfarm.util.TimeUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 기상청 연동 대체용 - 사업장 기상정보를 갱신한다. */
@Service
public class WeatherSimulator {

    private static final List<String> CONDITIONS = List.of("맑음", "구름많음", "흐림", "비");
    private static final List<String> WIND_DIRECTIONS = List.of("N", "NE", "E", "SE", "S", "SW", "W", "NW");

    private final WeatherRepository weather;
    private final SmartFarmProperties properties;
    private final Clock clock;
    private final Random random;

    @Autowired
    public WeatherSimulator(WeatherRepository weather, SmartFarmProperties properties, Clock clock) {
        this(weather, properties, clock, new Random());
    }

    public WeatherSimulator(
            WeatherRepository weather, SmartFarmProperties properties, Clock clock, Random random) {
        this.weather = weather;
        this.properties = properties;
        this.clock = clock;
        this.random = random;
    }

    public void tick(boolean raining) {
        Instant moment = TimeUtil.nowUtc(clock);
        ZonedDateTime local = moment.atZone(properties.zone());
        double day = SensorSimulator.diurnal(local.getHour() + local.getMinute() / 60.0);

        double temperature = round(21.0 + 8.0 * day + random.nextDouble(-0.6, 0.6), 1);
        double humidity = Math.round((raining ? 88.0 : 70.0) - 20.0 * day + random.nextDouble(-3, 3));
        String condition = raining ? "비" : (day > 0.3 ? CONDITIONS.get(0) : CONDITIONS.get(1));
        String observedAt = TimeUtil.toIso(moment.truncatedTo(ChronoUnit.MINUTES));

        weather.upsertCurrent(
                properties.getSiteId(),
                observedAt,
                temperature,
                humidity,
                condition,
                raining ? "%smm".formatted(round(random.nextDouble(0.5, 4.0), 1)) : "강수없음",
                round(2.0 + 3.0 * random.nextDouble(), 1),
                WIND_DIRECTIONS.get(random.nextInt(WIND_DIRECTIONS.size())));

        for (int offset = 0; offset < 3; offset++) {
            String date = local.plusDays(offset).toLocalDate().toString();
            String forecastCondition =
                    (raining && offset == 0) ? "비" : CONDITIONS.get(random.nextInt(CONDITIONS.size() - 1));
            weather.upsertForecast(
                    properties.getSiteId(),
                    date,
                    forecastCondition,
                    round(19.0 + random.nextDouble(-1.5, 2.0), 1),
                    round(28.0 + random.nextDouble(-2.0, 1.5), 1));
        }
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(value * factor) / factor;
    }
}
