import XCTest
@testable import SmartFarmKit

final class FormatsTests: XCTestCase {

    private let seoul = TimeZone(identifier: "Asia/Seoul")!

    func testUTCIsShownInSiteTimeZone() {
        XCTAssertEqual(Formats.shortStamp("2026-09-06T16:25:00Z", zone: seoul), "09-07 01:25")
        XCTAssertEqual(Formats.hourMinute("2026-09-06T16:25:00Z", zone: seoul), "01:25")
        XCTAssertEqual(Formats.day("2026-09-06T16:25:00Z", zone: seoul), "2026-09-07")
    }

    func testMissingOrBrokenValues() {
        XCTAssertEqual(Formats.shortStamp(nil, zone: seoul), "-")
        XCTAssertEqual(Formats.clock("깨진값", zone: seoul), "-")
        XCTAssertNil(Formats.date(from: ""))
    }

    func testDateOnlyValueIsParsed() {
        XCTAssertNotNil(Formats.date(from: "2026-08-04"))
    }

    func testSensorValueFormatting() {
        XCTAssertEqual(Formats.sensorValue(display: "27.4°C", value: 27.42, unit: "°C"), "27.4°C")
        XCTAssertEqual(Formats.sensorValue(display: nil, value: 27.42, unit: "°C"), "27.4°C")
        XCTAssertEqual(Formats.sensorValue(display: nil, value: 1.82, unit: "dS/m", decimals: 2), "1.82dS/m")
        XCTAssertEqual(Formats.sensorValue(display: "-", value: nil, unit: "°C"), "-")
    }

    func testStateAndActionKinds() {
        XCTAssertTrue(Formats.isActiveState("open"))
        XCTAssertTrue(Formats.isActiveState("on"))
        XCTAssertFalse(Formats.isActiveState("closed"))
        XCTAssertEqual(Formats.actionKind("on"), "open")
        XCTAssertEqual(Formats.actionKind("off"), "close")
        XCTAssertEqual(Formats.actionKind("stop"), "stop")
    }

    func testTrendSymbols() {
        XCTAssertEqual(Formats.trendSymbol("up"), "↑")
        XCTAssertEqual(Formats.trendSymbol("down"), "↓")
        XCTAssertEqual(Formats.trendSymbol("flat"), "")
    }

    func testBaseURLNormalization() {
        XCTAssertEqual(normalizedBaseURL("192.168.0.10:8000")?.absoluteString, "http://192.168.0.10:8000/")
        XCTAssertEqual(normalizedBaseURL("http://127.0.0.1:8000/")?.absoluteString, "http://127.0.0.1:8000/")
        XCTAssertEqual(normalizedBaseURL("https://farm.example.com")?.absoluteString, "https://farm.example.com/")
        XCTAssertEqual(normalizedBaseURL(" HTTPS://farm.example.com/a ")?.absoluteString, "https://farm.example.com/a/")
        XCTAssertEqual(normalizedBaseURL("HTTP://192.168.0.10:65535")?.absoluteString, "http://192.168.0.10:65535/")
        XCTAssertEqual(normalizedBaseURL("[::1]:8000")?.absoluteString, "http://[::1]:8000/")
        XCTAssertEqual(normalizedBaseURL("Farm.Example.com:8000/A")?.absoluteString, "http://farm.example.com:8000/A/")
        XCTAssertEqual(normalizedBaseURL("https-farm.local")?.absoluteString, "http://https-farm.local/")
    }

    func testUnusableBaseURLIsRejected() {
        let unusable = [
            "", "   ", "http://", "HTTP://", "https:///", "/", "?", "농장 서버",
            "http:/192.168.0.10:8000", "http:192.168.0.10:8000", "http://http://192.168.0.10", "ftp://192.168.0.10",
            "http//192.168.0.10:8000", "HTTPS//farm.example.com", "http.//192.168.0.10:8000", "http/192.168.0.10:8000",
            "htp//192.168.0.10:8000", "http:8000", "https",
            "192.168.0.10:0", "192.168.0.10:65536", "192.168.0.10:99999999999999999999", "192.168.0.10:포트",
            "http://192.168.0.10:8000/?a=1", "http://192.168.0.10:8000/#/", "http://farmer@192.168.0.10:8000",
        ]
        for text in unusable {
            XCTAssertNil(normalizedBaseURL(text), text)
        }
    }

    func testSettingsStoreRoundTrip() throws {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: "smartfarm.tests"))
        defaults.removePersistentDomain(forName: "smartfarm.tests")
        let store = SettingsStore(defaults: defaults)

        XCTAssertEqual(store.load().baseURLText, AppSettings.defaultBaseURL)

        store.save(AppSettings(baseURLText: "192.168.0.10:8000", username: "farmer", refreshSeconds: 300))
        let loaded = store.load()

        XCTAssertEqual(loaded.baseURLText, "192.168.0.10:8000")
        XCTAssertEqual(loaded.username, "farmer")
        XCTAssertEqual(loaded.clampedRefreshSeconds, 120)   // 상한 적용
        defaults.removePersistentDomain(forName: "smartfarm.tests")
    }
}
