import Foundation

// MARK: - 서버 응답 모델
//
// 스마트팜 관제 서버(Python / Java 구현 공통)의 REST 응답을 그대로 옮긴 모델이다.
// 서버는 snake_case 로 응답하므로 디코더에서 `.convertFromSnakeCase` 를 사용한다.
// 값이 빠져도 화면이 깨지지 않도록 컨테이너 성격의 타입은 기본값을 채워 디코딩한다.

public struct Dashboard: Decodable, Sendable {
    /// 이 화면을 보낸 서버. 응답에는 없고 클라이언트가 채운다. 제어를 화면에 보이던 농장으로만 보내는 데 쓴다.
    public internal(set) var server: URL?
    public let serverTime: String?
    public let localTime: String?
    public let site: Site?
    public let user: User?
    public let status: SystemStatus
    public let weather: Weather
    public let notices: [Notice]
    public let alarms: [Alarm]
    public let quickControls: [Device]
    public let devices: [Device]
    public let sensors: SensorGroups
    public let automations: [AutomationRule]
    public let schedules: [ScheduleRule]
    public let logs: [ControlLog]
    public let summary: Summary
    public let today: TodaySummary

    private enum CodingKeys: String, CodingKey {
        case serverTime, localTime, site, user, status, weather, notices, alarms
        case quickControls, devices, sensors, automations, schedules, logs, summary, today
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        serverTime = container.optional(String.self, forKey: .serverTime)
        localTime = container.optional(String.self, forKey: .localTime)
        site = container.optional(Site.self, forKey: .site)
        user = container.optional(User.self, forKey: .user)
        status = container.value(SystemStatus.self, forKey: .status, default: SystemStatus.unknown)
        weather = container.value(Weather.self, forKey: .weather, default: Weather.empty)
        notices = container.value([Notice].self, forKey: .notices, default: [])
        alarms = container.value([Alarm].self, forKey: .alarms, default: [])
        quickControls = container.value([Device].self, forKey: .quickControls, default: [])
        devices = container.value([Device].self, forKey: .devices, default: [])
        sensors = container.value(SensorGroups.self, forKey: .sensors, default: SensorGroups.empty)
        automations = container.value([AutomationRule].self, forKey: .automations, default: [])
        schedules = container.value([ScheduleRule].self, forKey: .schedules, default: [])
        logs = container.value([ControlLog].self, forKey: .logs, default: [])
        summary = container.value(Summary.self, forKey: .summary, default: Summary.zero)
        today = container.value(TodaySummary.self, forKey: .today, default: TodaySummary.empty)
    }
}

public struct Site: Decodable, Sendable {
    public let id: Int
    public let code: String
    public let name: String
    public let timezone: String
    public let houses: [House]

    private enum CodingKeys: String, CodingKey { case id, code, name, timezone, houses }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = container.value(Int.self, forKey: .id, default: 0)
        code = container.value(String.self, forKey: .code, default: "")
        name = container.value(String.self, forKey: .name, default: "")
        timezone = container.value(String.self, forKey: .timezone, default: "Asia/Seoul")
        houses = container.value([House].self, forKey: .houses, default: [])
    }
}

public struct House: Decodable, Identifiable, Sendable {
    public let id: Int
    public let name: String
    public let crop: String?
}

/// 로그인한 사용자. 토큰이 없거나 만료됐으면 서버가 null 을 준다.
public struct User: Decodable, Sendable {
    public let username: String
    public let displayName: String
    /// admin | operator | viewer
    public let role: String

    /// 조회만 가능한 계정인지. 권한 검사는 서버가 하고, 여기서는 안내에만 쓴다.
    public var isViewer: Bool { role == "viewer" }

    private enum CodingKeys: String, CodingKey { case username, displayName, role }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        username = container.value(String.self, forKey: .username, default: "")
        displayName = container.value(String.self, forKey: .displayName, default: username)
        role = container.value(String.self, forKey: .role, default: "")
    }
}

public struct SystemStatus: Decodable, Sendable {
    public let state: String
    public let label: String
    public let lastReadingAt: String?
    /// 값이 들어오지 않는 센서 이름.
    public let staleSensors: [String]
    public let serverLabel: String
    public let unacknowledgedAlarms: Int

    public static let unknown = SystemStatus(
        state: "unknown", label: "-", lastReadingAt: nil, staleSensors: [], serverLabel: "-", unacknowledgedAlarms: 0
    )

    public init(
        state: String, label: String, lastReadingAt: String?, staleSensors: [String],
        serverLabel: String, unacknowledgedAlarms: Int
    ) {
        self.state = state
        self.label = label
        self.lastReadingAt = lastReadingAt
        self.staleSensors = staleSensors
        self.serverLabel = serverLabel
        self.unacknowledgedAlarms = unacknowledgedAlarms
    }

    private enum CodingKeys: String, CodingKey {
        case state, label, lastReadingAt, staleSensors, serverLabel, unacknowledgedAlarms
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        state = container.value(String.self, forKey: .state, default: "unknown")
        label = container.value(String.self, forKey: .label, default: "-")
        lastReadingAt = container.optional(String.self, forKey: .lastReadingAt)
        staleSensors = container.value([String].self, forKey: .staleSensors, default: [])
        serverLabel = container.value(String.self, forKey: .serverLabel, default: "-")
        unacknowledgedAlarms = container.value(Int.self, forKey: .unacknowledgedAlarms, default: 0)
    }
}

public struct Health: Decodable, Sendable {
    public let ok: Bool
    public let serverTime: String?
    public let label: String
    public let unacknowledgedAlarms: Int
}

public struct Weather: Decodable, Sendable {
    public let current: WeatherCurrent?
    public let forecast: [WeatherForecast]

    public static let empty = Weather(current: nil, forecast: [])

    public init(current: WeatherCurrent?, forecast: [WeatherForecast]) {
        self.current = current
        self.forecast = forecast
    }

    private enum CodingKeys: String, CodingKey { case current, forecast }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        current = container.optional(WeatherCurrent.self, forKey: .current)
        forecast = container.value([WeatherForecast].self, forKey: .forecast, default: [])
    }
}

public struct WeatherCurrent: Decodable, Sendable {
    public let observedAt: String?
    public let temperature: Double?
    public let humidity: Double?
    public let condition: String?
    public let precipitation: String?
    public let windSpeed: Double?
    public let windDir: String?
}

public struct WeatherForecast: Decodable, Identifiable, Sendable {
    public let forecastDate: String
    public let condition: String?
    public let tempMin: Double?
    public let tempMax: Double?
    public let dayLabel: String?

    public var id: String { forecastDate }
}

public struct Notice: Decodable, Identifiable, Sendable {
    public let id: Int
    public let category: String
    public let title: String
    public let body: String?
    public let publishedAt: String?
}

public struct Alarm: Decodable, Identifiable, Sendable {
    public let id: Int
    public let sensorId: Int
    public let sensorName: String
    public let level: String
    public let levelLabel: String
    public let value: Double?
    public let unit: String
    public let message: String
    public let occurredAt: String?
    public let acknowledged: Bool
}

public struct Device: Decodable, Identifiable, Sendable {
    public let id: Int
    public let code: String
    public let name: String
    public let deviceType: String
    public let controlKind: String
    public let state: String
    public let stateLabel: String
    public let active: Bool
    public let houseId: Int
    public let houseName: String
    public let isQuick: Bool
    public let updatedAt: String?

    /// 열림/닫힘 장비인지(아니면 켜짐/꺼짐).
    public var isOpenClose: Bool { controlKind == "openclose" }

    public var activateAction: String { isOpenClose ? "open" : "on" }
    public var deactivateAction: String { isOpenClose ? "close" : "off" }
}

public struct SensorGroups: Decodable, Sendable {
    public let external: [Sensor]
    /// `internal` 은 Swift 예약어라 이름을 바꾸고 JSON 키만 그대로 맞춘다.
    public let houseGroups: [HouseSensors]
    public let all: [Sensor]

    public static let empty = SensorGroups(external: [], houseGroups: [], all: [])

    public init(external: [Sensor], houseGroups: [HouseSensors], all: [Sensor]) {
        self.external = external
        self.houseGroups = houseGroups
        self.all = all
    }

    private enum CodingKeys: String, CodingKey {
        case external
        case houseGroups = "internal"
        case all
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        external = container.value([Sensor].self, forKey: .external, default: [])
        houseGroups = container.value([HouseSensors].self, forKey: .houseGroups, default: [])
        all = container.value([Sensor].self, forKey: .all, default: [])
    }
}

public struct HouseSensors: Decodable, Identifiable, Sendable {
    public let houseId: Int
    public let houseName: String
    public let crop: String?
    public let sensors: [Sensor]

    public var id: Int { houseId }
}

public struct Sensor: Decodable, Identifiable, Sendable {
    public let sensorId: Int
    public let code: String
    public let name: String
    public let sensorType: String
    public let scope: String
    public let unit: String
    public let value: Double?
    public let stateText: String?
    public let display: String
    public let icon: String
    public let houseId: Int?
    public let houseName: String?
    public let measuredAt: String?

    public var id: Int { sensorId }

    /// 동 이름을 앞에 붙인 표시 이름. 예) 1동 온도1
    public var qualifiedName: String {
        guard let houseName, !houseName.isEmpty else { return name }
        return "\(houseName) \(name)"
    }
}

public struct AutomationRule: Decodable, Identifiable, Sendable {
    public let id: Int
    public let name: String
    public let houseName: String
    public let deviceName: String
    public let conditionText: String
    public let action: String
    public let actionLabel: String
    public let enabled: Bool
    public let lastFiredAt: String?
}

public struct ScheduleRule: Decodable, Identifiable, Sendable {
    public let id: Int
    public let name: String
    public let houseName: String
    public let deviceName: String
    public let scheduleLabel: String
    public let action: String
    public let actionLabel: String
    public let enabled: Bool
    public let nextRunAt: String?
}

public struct ControlLog: Decodable, Identifiable, Sendable {
    public let id: Int
    public let deviceName: String
    public let houseName: String
    public let action: String
    public let actionLabel: String
    public let source: String
    public let sourceLabel: String
    public let result: String
    public let actor: String?
    public let message: String?
    public let createdAt: String?

    /// 서버가 실행하지 않은 제어. 이유는 `message` 에 있다.
    public var isFailed: Bool { result == "failed" }
}

public struct Summary: Decodable, Sendable {
    public let houses: Int
    public let sensors: Int
    public let automations: Int
    public let schedules: Int
    public let devices: Int

    public static let zero = Summary(houses: 0, sensors: 0, automations: 0, schedules: 0, devices: 0)

    public init(houses: Int, sensors: Int, automations: Int, schedules: Int, devices: Int) {
        self.houses = houses
        self.sensors = sensors
        self.automations = automations
        self.schedules = schedules
        self.devices = devices
    }

    private enum CodingKeys: String, CodingKey { case houses, sensors, automations, schedules, devices }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        houses = container.value(Int.self, forKey: .houses, default: 0)
        sensors = container.value(Int.self, forKey: .sensors, default: 0)
        automations = container.value(Int.self, forKey: .automations, default: 0)
        schedules = container.value(Int.self, forKey: .schedules, default: 0)
        devices = container.value(Int.self, forKey: .devices, default: 0)
    }
}

public struct TodaySummary: Decodable, Sendable {
    public let avgTemperature: Double?
    public let avgHumidity: Double?
    public let temperatureTrend: String
    public let humidityTrend: String
    public let precipitationLabel: String
    public let solarLabel: String

    public static let empty = TodaySummary(
        avgTemperature: nil, avgHumidity: nil, temperatureTrend: "flat",
        humidityTrend: "flat", precipitationLabel: "-", solarLabel: "-"
    )

    public init(
        avgTemperature: Double?, avgHumidity: Double?, temperatureTrend: String,
        humidityTrend: String, precipitationLabel: String, solarLabel: String
    ) {
        self.avgTemperature = avgTemperature
        self.avgHumidity = avgHumidity
        self.temperatureTrend = temperatureTrend
        self.humidityTrend = humidityTrend
        self.precipitationLabel = precipitationLabel
        self.solarLabel = solarLabel
    }

    private enum CodingKeys: String, CodingKey {
        case avgTemperature, avgHumidity, temperatureTrend, humidityTrend, precipitationLabel, solarLabel
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        avgTemperature = container.optional(Double.self, forKey: .avgTemperature)
        avgHumidity = container.optional(Double.self, forKey: .avgHumidity)
        temperatureTrend = container.value(String.self, forKey: .temperatureTrend, default: "flat")
        humidityTrend = container.value(String.self, forKey: .humidityTrend, default: "flat")
        precipitationLabel = container.value(String.self, forKey: .precipitationLabel, default: "-")
        solarLabel = container.value(String.self, forKey: .solarLabel, default: "-")
    }
}

// MARK: - 센서 시계열

public struct Readings: Decodable, Sendable {
    public let sensor: SensorMeta
    public let range: String
    public let start: String?
    public let stats: ReadingStats
    public let points: [ReadingPoint]
}

public struct SensorMeta: Decodable, Sendable {
    public let id: Int
    public let code: String
    public let name: String
    public let sensorType: String
    public let scope: String
    public let unit: String
    public let houseName: String?
}

public struct ReadingStats: Decodable, Sendable {
    public let samples: Int
    public let avgValue: Double?
    public let minValue: Double?
    public let maxValue: Double?
}

public struct ReadingPoint: Decodable, Identifiable, Sendable {
    public let measuredAt: String
    public let value: Double?

    public var id: String { measuredAt }
}

// MARK: - 로그인

public struct LoginResponse: Decodable, Sendable {
    public let token: String
    public let expiresAt: String?
    public let username: String
    public let displayName: String
    public let role: String
}

// MARK: - 제어 결과 / 기타 응답

public struct ControlResult: Decodable, Sendable {
    public let deviceId: Int
    public let deviceName: String
    public let action: String
    public let actionLabel: String
    public let prevStateLabel: String
    public let nextState: String
    public let nextStateLabel: String
    public let changed: Bool
    public let result: String
    public let message: String
}

public struct EnabledResponse: Decodable, Sendable {
    public let id: Int
    public let enabled: Bool
}

public struct AcknowledgeAllResponse: Decodable, Sendable {
    public let acknowledged: Int
}

public struct EngineTick: Decodable, Sendable {
    public let tickAt: String?
    public let readings: Int
    public let automation: [EngineAction]
    public let schedule: [EngineAction]
}

public struct EngineAction: Decodable, Sendable {
    public let deviceName: String?
    public let actionLabel: String?
    /// 실행하지 않은 이유. 실행했으면 nil.
    public let error: String?
}

public struct ServerError: Decodable, Sendable {
    public let detail: String?
}

// MARK: - 디코딩 도우미

extension KeyedDecodingContainer {
    /// 키가 없거나 타입이 달라도 기본값으로 대체한다.
    func value<T: Decodable>(_ type: T.Type, forKey key: Key, default defaultValue: T) -> T {
        (try? decodeIfPresent(T.self, forKey: key)) ?? defaultValue
    }

    /// 키가 없거나 타입이 달라도 nil 로 처리한다.
    func optional<T: Decodable>(_ type: T.Type, forKey key: Key) -> T? {
        try? decodeIfPresent(T.self, forKey: key)
    }
}
