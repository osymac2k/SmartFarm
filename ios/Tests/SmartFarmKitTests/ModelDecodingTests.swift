import XCTest
@testable import SmartFarmKit

/// 실제 서버 응답(고정 샘플)이 모델로 그대로 디코딩되는지 확인한다.
final class ModelDecodingTests: XCTestCase {

    private func decoder() -> JSONDecoder {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return decoder
    }

    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(
            Bundle.module.url(forResource: name, withExtension: "json"),
            "샘플 없음: \(name).json"
        )
        return try Data(contentsOf: url)
    }

    func testDashboardDecoding() throws {
        let dashboard = try decoder().decode(Dashboard.self, from: fixture("dashboard"))

        XCTAssertEqual(dashboard.site?.name, "다온정보기술 사무실")
        XCTAssertEqual(dashboard.site?.timezone, "Asia/Seoul")
        XCTAssertEqual(dashboard.user?.username, "evk0402")
        XCTAssertEqual(dashboard.summary.sensors, 8)
        XCTAssertEqual(dashboard.summary.automations, 7)
        XCTAssertEqual(dashboard.summary.schedules, 19)
        XCTAssertEqual(dashboard.quickControls.count, 4)
        XCTAssertEqual(dashboard.sensors.external.map(\.name), ["외부온도", "외부습도", "감우"])
        XCTAssertEqual(dashboard.sensors.houseGroups.first?.houseName, "1동")
        XCTAssertEqual(dashboard.automations.first?.conditionText, "감우 = 비안옴 | 온도1 > 30")
        XCTAssertEqual(dashboard.schedules.first?.scheduleLabel, "매일 10:55")
        XCTAssertFalse(dashboard.status.label.isEmpty)
    }

    func testReadingsDecoding() throws {
        let readings = try decoder().decode(Readings.self, from: fixture("readings"))

        XCTAssertEqual(readings.sensor.name, "외부온도")
        XCTAssertEqual(readings.range, "6h")
        XCTAssertFalse(readings.points.isEmpty)
        XCTAssertTrue(readings.points.allSatisfy { !$0.measuredAt.isEmpty })
    }

    func testUnknownFieldsAndMissingKeysAreTolerated() throws {
        let json = Data(#"{"site":{"name":"테스트 농장"},"unknown_field":123,"summary":{"sensors":3}}"#.utf8)

        let dashboard = try decoder().decode(Dashboard.self, from: json)

        XCTAssertEqual(dashboard.site?.name, "테스트 농장")
        XCTAssertEqual(dashboard.summary.sensors, 3)
        XCTAssertTrue(dashboard.alarms.isEmpty)
        XCTAssertEqual(dashboard.status.label, "-")
    }

    func testQuickControlStateMapping() throws {
        let dashboard = try decoder().decode(Dashboard.self, from: fixture("dashboard"))
        let light = try XCTUnwrap(dashboard.quickControls.first { $0.code == "LIGHT" })

        XCTAssertTrue(light.isOpenClose)
        XCTAssertEqual(light.active, Formats.isActiveState(light.state))
    }
}
