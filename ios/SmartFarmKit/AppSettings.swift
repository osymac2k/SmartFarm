import Foundation

/// 앱 설정 값.
public struct AppSettings: Equatable, Sendable {
    public var baseURLText: String
    /// 마지막으로 로그인한 아이디. 로그인 칸을 미리 채우는 데만 쓴다.
    public var username: String
    public var refreshSeconds: Int

    /// 시뮬레이터에서 개발 PC 의 서버를 가리키는 기본 주소.
    public static let defaultBaseURL = "http://127.0.0.1:8000"

    public init(
        baseURLText: String = AppSettings.defaultBaseURL,
        username: String = "",
        refreshSeconds: Int = 10
    ) {
        self.baseURLText = baseURLText
        self.username = username
        self.refreshSeconds = refreshSeconds
    }

    public var baseURL: URL? { normalizedBaseURL(baseURLText) }

    public var clampedRefreshSeconds: Int { min(max(refreshSeconds, 5), 120) }
}

/// UserDefaults 에 설정을 저장한다.
public final class SettingsStore: @unchecked Sendable {

    private enum Key {
        static let baseURL = "smartfarm.baseUrl"
        static let username = "smartfarm.username"
        static let refreshSeconds = "smartfarm.refreshSeconds"
    }

    private let defaults: UserDefaults

    public init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    public func load() -> AppSettings {
        var settings = AppSettings()
        if let baseURL = defaults.string(forKey: Key.baseURL), !baseURL.isEmpty {
            settings.baseURLText = baseURL
        }
        if let username = defaults.string(forKey: Key.username), !username.isEmpty {
            settings.username = username
        }
        let refresh = defaults.integer(forKey: Key.refreshSeconds)
        if refresh > 0 {
            settings.refreshSeconds = refresh
        }
        return settings
    }

    public func save(_ settings: AppSettings) {
        defaults.set(settings.baseURLText.trimmingCharacters(in: .whitespacesAndNewlines), forKey: Key.baseURL)
        defaults.set(settings.username.trimmingCharacters(in: .whitespacesAndNewlines), forKey: Key.username)
        defaults.set(settings.clampedRefreshSeconds, forKey: Key.refreshSeconds)
    }
}
