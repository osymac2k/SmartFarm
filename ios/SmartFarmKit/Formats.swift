import Foundation

/// 화면 표기 포맷.
///
/// 서버는 UTC ISO-8601 로 응답하고, 표시할 때 사업장 표준시로 바꾼다.
public enum Formats {

    public static let defaultTimeZone = TimeZone(identifier: "Asia/Seoul") ?? .current

    public static func timeZone(_ identifier: String?) -> TimeZone {
        guard let identifier, let zone = TimeZone(identifier: identifier) else { return defaultTimeZone }
        return zone
    }

    /// ISO-8601(UTC) 문자열 파싱. 날짜만 있는 값(공지 등)도 처리한다.
    public static func date(from iso: String?) -> Date? {
        guard let iso, !iso.isEmpty else { return nil }
        let text = iso.trimmingCharacters(in: .whitespaces)

        let withFraction = ISO8601DateFormatter()
        withFraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = withFraction.date(from: text) { return date }

        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        if let date = plain.date(from: text) { return date }

        let dateOnly = DateFormatter()
        dateOnly.locale = Locale(identifier: "en_US_POSIX")
        dateOnly.timeZone = TimeZone(identifier: "UTC")
        dateOnly.dateFormat = "yyyy-MM-dd"
        return dateOnly.date(from: text)
    }

    private static func formatted(_ iso: String?, _ pattern: String, _ zone: TimeZone) -> String {
        guard let date = date(from: iso) else { return "-" }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ko_KR")
        formatter.timeZone = zone
        formatter.dateFormat = pattern
        return formatter.string(from: date)
    }

    /// 예) 2026. 09. 06. (일) 17:12:50
    public static func clock(_ iso: String?, zone: TimeZone = defaultTimeZone) -> String {
        formatted(iso, "yyyy. MM. dd. (E) HH:mm:ss", zone)
    }

    /// 예) 09-06 16:25
    public static func shortStamp(_ iso: String?, zone: TimeZone = defaultTimeZone) -> String {
        formatted(iso, "MM-dd HH:mm", zone)
    }

    /// 예) 17:12
    public static func hourMinute(_ iso: String?, zone: TimeZone = defaultTimeZone) -> String {
        formatted(iso, "HH:mm", zone)
    }

    /// 예) 2026-08-04
    public static func day(_ iso: String?, zone: TimeZone = defaultTimeZone) -> String {
        formatted(iso, "yyyy-MM-dd", zone)
    }

    /// 금일 요약의 전일 대비 추세 기호.
    public static func trendSymbol(_ trend: String?) -> String {
        switch trend {
        case "up": return "↑"
        case "down": return "↓"
        default: return ""
        }
    }

    /// 센서 값 표기. 서버가 display 를 주면 그대로 쓰고, 없으면 단위를 붙여 만든다.
    public static func sensorValue(display: String?, value: Double?, unit: String?, decimals: Int = 1) -> String {
        if let display, !display.isEmpty, display != "-" { return display }
        guard let value else { return "-" }
        return String(format: "%.\(decimals)f%@", value, unit ?? "")
    }

    /// 열림/켜짐 계열 상태인지. 빠른 제어 카드 강조에 사용한다.
    public static func isActiveState(_ state: String?) -> Bool {
        state == "open" || state == "on"
    }

    /// 자동/일정 제어 목록의 동작 색 구분용 키.
    public static func actionKind(_ action: String?) -> String {
        switch action {
        case "open", "on": return "open"
        case "close", "off": return "close"
        case "stop": return "stop"
        default: return "none"
        }
    }
}
