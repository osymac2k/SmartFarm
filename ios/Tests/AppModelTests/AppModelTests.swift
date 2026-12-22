import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import SmartFarmAppModel
import SmartFarmKit

/// 서버 변경·로그인 만료·늦은 응답이 겹쳐도 화면 상태가 맞는지 가짜 서버로 확인한다(네트워크 없음).
@MainActor
final class AppModelTests: XCTestCase {

    private let serverA = URL(string: "http://farm-a/")!
    private let serverB = URL(string: "http://farm-b/")!
    private let suiteName = "smartfarm.appmodel.tests"
    private var store: SettingsStore!
    private var tokens: InMemoryTokenStore!
    private var session: URLSession!
    private var model: AppModel!

    override func setUp() async throws {
        FakeServer.reset()
        tokens = InMemoryTokenStore()
        tokens.save("토큰A", for: serverA)
        store = SettingsStore(defaults: try XCTUnwrap(UserDefaults(suiteName: suiteName)))
        store.save(AppSettings(baseURLText: "farm-a", refreshSeconds: 60))
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [FakeServer.self]
        session = URLSession(configuration: configuration)
        model = AppModel(store: store, tokens: tokens, session: session)
    }

    override func tearDown() async throws {
        model.stopPolling()
        model = nil
        UserDefaults(suiteName: suiteName)?.removePersistentDomain(forName: suiteName)
    }

    private func wait(_ seconds: Double) async {
        try? await Task.sleep(for: .seconds(seconds))
    }

    // MARK: - 서버 변경

    func testServerChangeHidesOldScreenAndIgnoresLateResponse() async {
        await model.refresh()
        model.isChartVisible = true
        await model.loadChart()
        XCTAssertEqual(model.dashboard?.site?.name, "farm-a")
        XCTAssertNotNil(model.readings)

        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a"), delay: 0.15)
        FakeServer.replies["farm-a/api/sensors/1/readings"] = .init(FakeServer.readings, delay: 0.15)
        FakeServer.replies["farm-b/api/dashboard"] = .init(FakeServer.dashboard("farm-b", user: nil), delay: 0.4)
        let lateDashboard = Task { await model.refresh() }
        let lateChart = Task { await model.loadChart() }
        await wait(0.05)
        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 60)

        guard case .loading = model.state else { return XCTFail("이전 서버 화면이 남아 있다") }
        XCTAssertNil(model.readings)

        await lateDashboard.value
        await lateChart.value
        guard case .loading = model.state else { return XCTFail("늦은 응답이 화면에 나왔다") }
        XCTAssertNil(model.readings)

        await wait(0.6)
        XCTAssertEqual(model.dashboard?.site?.name, "farm-b")
        XCTAssertNil(model.staleMessage)
    }

    func testUnreachableNewServerDoesNotShowOldDashboard() async {
        await model.refresh()
        FakeServer.replies["farm-b/api/dashboard"] = .init("", failure: .cannotConnectToHost)

        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 60)
        await wait(0.1)

        guard case .failed = model.state else { return XCTFail("실패 화면이 아니다") }
        XCTAssertNil(model.dashboard)
    }

    func testTokenIsSentOnlyToTheServerThatIssuedIt() async {
        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 60)
        await wait(0.1)
        XCTAssertFalse(model.isLoggedIn)
        model.updateSettings(baseURLText: "HTTP://Farm-A", refreshSeconds: 60)
        await wait(0.1)
        XCTAssertTrue(model.isLoggedIn)

        XCTAssertEqual(Set(FakeServer.authorizations(host: "farm-a")), ["Bearer 토큰A"])
        XCTAssertEqual(Set(FakeServer.authorizations(host: "farm-b")), [nil])
    }

    func testSettingsSurviveRestart() async {
        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 30)
        await wait(0.1)

        XCTAssertEqual(store.load().baseURL, serverB)
        XCTAssertEqual(store.load().refreshSeconds, 30)
    }

    func testInvalidAddressIsNotSaved() async {
        for text in ["   ", "http://", "http:/farm-b", "http//farm-b", "ftp://farm-b", "farm-b:99999"] {
            model.toast = nil
            model.updateSettings(baseURLText: text, refreshSeconds: 60)

            XCTAssertEqual(model.settings.baseURL, serverA, text)
            XCTAssertEqual(store.load().baseURL, serverA, text)
            XCTAssertEqual(model.toast, APIError.invalidBaseURL.message, text)
        }
    }

    // MARK: - 폴링

    func testPollingRunsOnceAndStops() async {
        store.save(AppSettings(baseURLText: "farm-a", refreshSeconds: 5))
        model = AppModel(store: store, tokens: tokens, session: session)
        store.save(AppSettings(baseURLText: "farm-b", refreshSeconds: 5))
        let stopped = AppModel(store: store, tokens: tokens, session: session)

        model.startPolling()
        model.startPolling()
        stopped.startPolling()
        await wait(0.2)
        stopped.stopPolling()
        XCTAssertEqual(FakeServer.authorizations(host: "farm-a").count, 1)
        XCTAssertEqual(FakeServer.authorizations(host: "farm-b").count, 1)

        await wait(5.3)
        XCTAssertEqual(FakeServer.authorizations(host: "farm-a").count, 2)
        XCTAssertEqual(FakeServer.authorizations(host: "farm-b").count, 1)
    }

    func testStoppingPollingDuringRequestIsNotAFailure() async {
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a"), delay: 0.2)

        model.startPolling()
        await wait(0.1)
        model.stopPolling()
        await wait(0.3)

        guard case .loading = model.state else { return XCTFail("중단한 조회가 화면에 나왔다") }

        model.startPolling()
        await wait(0.4)
        XCTAssertNotNil(model.dashboard)
    }

    // MARK: - 응답 순서와 실패

    func testLateResponseDoesNotReplaceNewerScreen() async {
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("이전 상태"), delay: 0.2)
        let slow = Task { await model.refresh() }
        await wait(0.05)
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("최신 상태"))
        await model.refresh()
        await slow.value

        XCTAssertEqual(model.dashboard?.site?.name, "최신 상태")
    }

    func testFailedRefreshKeepsScreenAndMarksItStale() async {
        await model.refresh()
        FakeServer.replies["farm-a/api/dashboard"] = .init(#"{"detail":"점검 중"}"#, status: 503)
        await model.refresh()

        XCTAssertNotNil(model.dashboard)
        XCTAssertEqual(model.staleMessage, "점검 중")

        FakeServer.replies["farm-a/api/dashboard"] = nil
        await model.refresh()
        XCTAssertNil(model.staleMessage)
    }

    // MARK: - 로그인

    func testLoginUsesTypedAddressAndSavesIt() async throws {
        await model.refresh()

        let ok = await model.logIn(baseURLText: "farm-b", username: " farmer ", password: "비밀번호")
        await wait(0.1)

        XCTAssertTrue(ok)
        XCTAssertEqual(model.settings.baseURL, serverB)
        XCTAssertEqual(model.settings.username, "farmer")
        XCTAssertEqual(model.dashboard?.site?.name, "farm-b")
        XCTAssertEqual(tokens.token(for: serverB), "farm-b 토큰")
        XCTAssertEqual(tokens.token(for: serverA), "토큰A")
        XCTAssertEqual(store.load().baseURL, serverB)
        XCTAssertEqual(store.load().username, "farmer")
        // 로그인 요청에 이전 서버의 토큰을 붙이지 않는다.
        XCTAssertEqual(FakeServer.authorizations(host: "farm-b"), [nil, "Bearer farm-b 토큰"])
    }

    func testFailedLoginChangesNothing() async {
        FakeServer.replies["farm-b/api/auth/login"] = .init(#"{"detail":"아이디 또는 비밀번호가 올바르지 않습니다."}"#, status: 401)

        let ok = await model.logIn(baseURLText: "farm-b", username: "farmer", password: "틀림")

        XCTAssertFalse(ok)
        XCTAssertEqual(model.toast, "아이디 또는 비밀번호가 올바르지 않습니다.")
        XCTAssertEqual(model.settings.baseURL, serverA)
        XCTAssertEqual(store.load().baseURL, serverA)
        XCTAssertTrue(model.isLoggedIn)
    }

    func testUnauthorizedControlClearsTokenAndTellsWhereToLogIn() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(#"{"detail":"로그인이 필요합니다."}"#, status: 401)
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a", user: nil))

        model.toggleDevice(device, on: serverA)
        await wait(0.1)

        XCTAssertFalse(model.isLoggedIn)
        XCTAssertNil(model.user)
        XCTAssertNil(tokens.token(for: serverA))
        XCTAssertEqual(model.toast, "로그인이 필요합니다. 설정 탭에서 로그인하세요.")
        XCTAssertFalse(model.isBusy(.device(1)))
    }

    func testViewerKeepsLoginWhenControlIsForbidden() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(#"{"detail":"제어 권한이 없는 계정입니다."}"#, status: 403)

        model.toggleDevice(device, on: serverA)
        await wait(0.1)

        XCTAssertTrue(model.isLoggedIn)
        XCTAssertEqual(model.toast, "제어 권한이 없는 계정입니다.")
    }

    func testLateUnauthorizedDoesNotClearNewLogin() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(#"{"detail":"로그인이 필요합니다."}"#, status: 401, delay: 0.2)

        model.toggleDevice(device, on: serverA)
        await wait(0.05)
        _ = await model.logIn(baseURLText: "farm-a", username: "farmer", password: "비밀번호")
        await wait(0.3)

        XCTAssertTrue(model.isLoggedIn)
        XCTAssertEqual(tokens.token(for: serverA), "farm-a 토큰")
    }

    func testExpiredLoginIsClearedOnRefresh() async {
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a", user: nil))

        await model.refresh()

        XCTAssertFalse(model.isLoggedIn)
        XCTAssertNil(tokens.token(for: serverA))
        XCTAssertNotNil(model.dashboard)
    }

    func testLogoutWorksWithoutServer() async {
        await model.refresh()
        XCTAssertEqual(model.user?.username, "farmer")
        FakeServer.replies["farm-a/api/auth/logout"] = .init("", failure: .cannotConnectToHost)
        FakeServer.replies["farm-a/api/dashboard"] = .init("", failure: .cannotConnectToHost)

        model.logOut()
        await wait(0.1)

        XCTAssertFalse(model.isLoggedIn)
        XCTAssertNil(model.user)
        XCTAssertNil(tokens.token(for: serverA))
        XCTAssertEqual(FakeServer.authorizations(host: "farm-a", path: "/api/auth/logout"), ["Bearer 토큰A"])
    }

    func testConnectionTestUsesTypedAddress() async {
        model.testConnection(baseURLText: "farm-b")
        await wait(0.1)

        XCTAssertEqual(FakeServer.authorizations(host: "farm-b", path: "/api/health"), [nil])
        XCTAssertTrue(FakeServer.authorizations(host: "farm-a").isEmpty)
        XCTAssertEqual(model.settings.baseURL, serverA)
        XCTAssertEqual(model.toast?.hasPrefix("연결 성공"), true)
    }

    // MARK: - 제어

    func testTapSendsOppositeOfDisplayedState() async throws {
        let cases = [
            ("openclose", "closed", "open"), ("openclose", "open", "close"),
            ("onoff", "off", "on"), ("onoff", "on", "off"),
        ]
        for (kind, shown, expected) in cases {
            FakeServer.reset()
            FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a", kind: kind, state: shown))
            await model.refresh()
            // 화면이 갱신되기 전에 서버에서 이미 바뀌어 있어도 눌렀을 때의 의도대로 보낸다.
            FakeServer.replies["farm-a/api/devices/1/control"] = .init(FakeServer.alreadyOpenResult)

            model.toggleDevice(try XCTUnwrap(model.dashboard?.devices.first), on: serverA)
            await wait(0.1)

            XCTAssertEqual(FakeServer.controls(), ["POST farm-a/api/devices/1/control \(expected)"], "\(kind) \(shown)")
            XCTAssertEqual(model.toast, "이미 열림 상태입니다.")
        }
    }

    func testSwitchChangesOnlyItsOwnRule() async throws {
        await model.refresh()
        let rule = try XCTUnwrap(model.dashboard?.automations.first)
        let schedule = try XCTUnwrap(model.dashboard?.schedules.first)

        for enabled in [false, true] {
            FakeServer.replies["farm-a/api/automations/2/enabled"] = .init(#"{"id":2,"enabled":\#(enabled)}"#)
            FakeServer.replies["farm-a/api/schedules/3/enabled"] = .init(#"{"id":3,"enabled":\#(enabled)}"#)

            model.setAutomationEnabled(rule, enabled: enabled, on: serverA)
            XCTAssertTrue(model.isBusy(.automation(2)))
            await wait(0.1)
            XCTAssertEqual(model.toast, "규칙 \(enabled ? "사용" : "미사용")")

            model.setScheduleEnabled(schedule, enabled: enabled, on: serverA)
            XCTAssertTrue(model.isBusy(.schedule(3)))
            await wait(0.1)
            XCTAssertEqual(model.toast, "일정 \(enabled ? "사용" : "미사용")")
        }

        XCTAssertEqual(FakeServer.controls(), [
            "PATCH farm-a/api/automations/2/enabled false", "PATCH farm-a/api/schedules/3/enabled false",
            "PATCH farm-a/api/automations/2/enabled true", "PATCH farm-a/api/schedules/3/enabled true",
        ])
    }

    func testRetapAfterLostReplyRepeatsTheSameAction() async throws {
        await model.refresh()
        FakeServer.replies["farm-a/api/devices/1/control"] = .init("", failure: .timedOut)
        FakeServer.replies["farm-a/api/dashboard"] = .init("", failure: .timedOut)

        for _ in 1...2 {
            model.toggleDevice(try XCTUnwrap(model.dashboard?.devices.first), on: serverA)
            await wait(0.1)
            XCTAssertFalse(model.isBusy(.device(1)))
            XCTAssertNotNil(model.staleMessage)
        }

        let open = "POST farm-a/api/devices/1/control open"
        XCTAssertEqual(FakeServer.controls(), [open, open])
    }

    func testControlStaysBusyUntilFollowingRefreshEnds() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/dashboard"] = .init(FakeServer.dashboard("farm-a", state: "open"), delay: 0.2)
        let results: [FakeServer.Reply] = [.init(FakeServer.controlResult), .init("", failure: .timedOut)]

        for (index, result) in results.enumerated() {
            FakeServer.replies["farm-a/api/devices/1/control"] = result
            model.controlDevice(device, action: "open", on: serverA)
            await wait(0.1)
            XCTAssertNotNil(model.toast)
            XCTAssertTrue(model.isBusy(.device(1)))
            await wait(0.25)
            XCTAssertFalse(model.isBusy(.device(1)))
            XCTAssertEqual(model.dashboard?.devices.first?.active, true)
            XCTAssertEqual(FakeServer.authorizations(host: "farm-a", path: "/api/dashboard").count, index + 2)
        }
    }

    func testBusyIsPerKindAndSecondTapIsIgnored() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(FakeServer.controlResult, delay: 0.1)

        model.toggleDevice(device, on: serverA)
        model.toggleDevice(device, on: serverA)

        XCTAssertTrue(model.isBusy(.device(1)))
        XCTAssertFalse(model.isBusy(.automation(1)))
        XCTAssertFalse(model.isBusy(.schedule(1)))
        await wait(0.3)
        XCTAssertFalse(model.isBusy(.device(1)))
        XCTAssertEqual(FakeServer.controls().count, 1)
    }

    func testControlOfPreviousScreenIsNotSentToNewServer() async throws {
        await model.refresh()
        let old = try XCTUnwrap(model.dashboard)
        XCTAssertEqual(old.server, serverA)
        let device = try XCTUnwrap(old.devices.first)
        let rule = try XCTUnwrap(old.automations.first), schedule = try XCTUnwrap(old.schedules.first)
        _ = await model.logIn(baseURLText: "farm-b", username: "farmer", password: "비밀번호")
        await wait(0.1)
        XCTAssertEqual(model.dashboard?.server, serverB)

        let taps: [() -> Void] = [
            { self.model.toggleDevice(device, on: old.server) },
            { self.model.controlDevice(device, action: "open", on: old.server) },
            { self.model.setAutomationEnabled(rule, enabled: false, on: old.server) },
            { self.model.setScheduleEnabled(schedule, enabled: false, on: old.server) },
            { self.model.acknowledgeAllAlarms(on: old.server) },
            { self.model.runEngineTick(on: old.server) },
        ]
        for tap in taps {
            model.toast = nil
            tap()
            await wait(0.05)
            XCTAssertEqual(model.toast, "서버가 바뀌어 실행하지 않았습니다. 화면을 확인하고 다시 누르세요.")
        }

        XCTAssertEqual(FakeServer.controls(), [])
        XCTAssertFalse(model.isBusy(.device(1)))
    }

    func testResultFromOldServerIsLabelled() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(FakeServer.controlResult, delay: 0.1)

        model.toggleDevice(device, on: serverA)
        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 60)
        XCTAssertFalse(model.isBusy(.device(1)))
        await wait(0.3)

        XCTAssertEqual(model.toast, "이전 서버: 선풍기 → 열림")
    }

    func testControlStaysBusyAfterLeavingAndReturning() async throws {
        await model.refresh()
        let device = try XCTUnwrap(model.dashboard?.devices.first)
        FakeServer.replies["farm-a/api/devices/1/control"] = .init(FakeServer.controlResult, delay: 0.2)

        model.toggleDevice(device, on: serverA)
        model.updateSettings(baseURLText: "farm-b", refreshSeconds: 60)
        await wait(0.05)
        model.updateSettings(baseURLText: "farm-a", refreshSeconds: 60)
        await wait(0.05)
        XCTAssertTrue(model.isBusy(.device(1)))

        await wait(0.3)
        XCTAssertFalse(model.isBusy(.device(1)))
        XCTAssertEqual(model.toast, "선풍기 → 열림")
    }

    func testEngineResultCountsOnlyExecutedControls() async {
        await model.refresh()
        FakeServer.replies["farm-a/api/engine/tick"] = .init(#"{"tick_at":"2026-12-22T00:00:00Z","readings":8,"automation":[{"rule_id":1,"device_name":"조명","action_label":"열림"},{"rule_id":2,"rule_name":"환기","error":"비활성 장비입니다: 선풍기"}],"schedule":[{"schedule_id":1,"device_name":"선풍기","action_label":"열림","changed":false,"error":"자동 제어 조건(감우 = 비내림)이 충족되어 실행하지 않았습니다."},{"schedule_id":null,"schedule_name":"삭제된 일정","device_name":"환풍기","action_label":"닫힘","is_end":true,"changed":true},{"schedule_id":2,"schedule_name":"조명 끄기","device_name":"조명","action_label":"닫힘","is_end":true,"changed":false}]}"#)

        model.runEngineTick(on: serverA)
        XCTAssertTrue(model.isBusy(.engine))
        await wait(0.1)

        XCTAssertEqual(model.toast, "엔진 실행: 자동 1건 / 일정 2건")
        XCTAssertFalse(model.isBusy(.engine))
        XCTAssertEqual(FakeServer.authorizations(host: "farm-a", path: "/api/dashboard").count, 2)
    }

    // MARK: - 차트

    func testChartIsRefreshedWithDashboardOnlyWhileVisible() async {
        await model.refresh()
        XCTAssertEqual(model.chartRequest.sensorID, 1)
        await model.loadChart()
        await model.refresh()
        await wait(0.05)
        XCTAssertEqual(FakeServer.authorizations(host: "farm-a", path: "/api/sensors/1/readings").count, 1)

        model.isChartVisible = true
        FakeServer.replies["farm-a/api/sensors/1/readings"] = .init(#"{"detail":"조회 실패"}"#, status: 500, delay: 0.1)
        await model.refresh()
        XCTAssertNotNil(model.readings)     // 새 결과를 기다리는 동안 보던 차트를 유지한다
        await wait(0.2)

        XCTAssertEqual(FakeServer.authorizations(host: "farm-a", path: "/api/sensors/1/readings").count, 2)
        XCTAssertNotNil(model.readings)
        XCTAssertEqual(model.chartError, "조회 실패")
    }

    func testLateChartOfPreviousSelectionIsIgnored() async {
        await model.refresh()
        FakeServer.replies["farm-a/api/sensors/1/readings"] = .init(FakeServer.readings, delay: 0.1)
        let slow = Task { await model.loadChart() }
        await wait(0.05)
        model.selectChart(sensorID: 2, range: "24h")
        await slow.value

        XCTAssertNil(model.readings)
    }
}

final class InMemoryTokenStore: TokenStore {
    private var tokens: [URL: String] = [:]

    func token(for server: URL) -> String? { tokens[server] }
    func save(_ token: String, for server: URL) { tokens[server] = token }
    func removeToken(for server: URL) { tokens[server] = nil }
}

/// 호스트 이름이 다른 가짜 서버 여러 대. 응답을 늦추거나 실패시킬 수 있다.
final class FakeServer: URLProtocol, @unchecked Sendable {

    struct Reply {
        let json: String
        let status: Int
        let delay: Double
        let failure: URLError.Code?

        init(_ json: String, status: Int = 200, delay: Double = 0, failure: URLError.Code? = nil) {
            self.json = json
            self.status = status
            self.delay = delay
            self.failure = failure
        }
    }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var storedReplies: [String: Reply] = [:]
    nonisolated(unsafe) private static var requests: [URLRequest] = []

    private let stopLock = NSLock()
    private var isStopped = false

    /// "호스트/경로" 별 응답. 정하지 않은 경로는 정상 응답을 준다.
    static var replies: [String: Reply] {
        get { lock.withLock { storedReplies } }
        set { lock.withLock { storedReplies = newValue } }
    }

    static func reset() {
        lock.withLock {
            storedReplies = [:]
            requests = []
        }
    }

    /// 받은 요청의 Authorization 헤더(없으면 nil). 받은 순서대로.
    static func authorizations(host: String, path: String? = nil) -> [String?] {
        lock.withLock { requests }
            .filter { $0.url?.host == host && (path == nil || $0.url?.path == path) }
            .map { $0.value(forHTTPHeaderField: "Authorization") }
    }

    /// 받은 제어 요청. "메서드 호스트/경로 값" 형식이고, 동작이나 사용 여부가 없는 요청은 경로까지만 적는다.
    static func controls() -> [String] {
        lock.withLock { requests }
            .filter { $0.httpMethod != "GET" && $0.url?.path.hasPrefix("/api/auth/") == false }
            .map { request in
                let body = (try? JSONSerialization.jsonObject(with: body(of: request))) as? [String: Any]
                let target = "\(request.httpMethod ?? "") \(request.url?.host ?? "")\(request.url?.path ?? "")"
                let value = body?["action"] as? String ?? (body?["enabled"] as? Bool).map { "\($0)" }
                return value.map { "\(target) \($0)" } ?? target
            }
    }

    /// URLSession 이 넘겨주는 요청에는 본문이 스트림으로만 들어 있을 수 있다.
    private static func body(of request: URLRequest) -> Data {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var buffer = [UInt8](repeating: 0, count: 4096)
        let count = stream.read(&buffer, maxLength: buffer.count)
        return Data(buffer.prefix(max(0, count)))
    }

    static func dashboard(
        _ name: String, user: String? = "farmer", kind: String = "openclose", state: String = "closed"
    ) -> String {
        let user = user.map { #"{"username":"\#($0)","display_name":"농부","role":"operator"}"# } ?? "null"
        let sensors = [1, 2].map {
            #"{"sensor_id":\#($0),"code":"S\#($0)","name":"온도\#($0)","sensor_type":"temperature","scope":"external","unit":"°C","display":"20.0°C","icon":"thermometer"}"#
        }.joined(separator: ",")
        let device = #"{"id":1,"code":"FAN","name":"선풍기","device_type":"fan","control_kind":"\#(kind)","state":"\#(state)","state_label":"\#(state)","active":\#(Formats.isActiveState(state)),"house_id":1,"house_name":"1동","is_quick":true}"#
        let rule = #"{"id":2,"name":"규칙","house_name":"1동","device_name":"선풍기","condition_text":"온도1 > 30","action":"open","action_label":"열림","enabled":true}"#
        let schedule = #"{"id":3,"name":"일정","house_name":"1동","device_name":"선풍기","schedule_label":"매일 10:55","action":"open","action_label":"열림","enabled":true}"#
        return #"{"site":{"name":"\#(name)"},"user":\#(user),"status":{"state":"normal","label":"정상"},"sensors":{"all":[\#(sensors)]},"devices":[\#(device)],"automations":[\#(rule)],"schedules":[\#(schedule)]}"#
    }

    static let readings = #"{"sensor":{"id":1,"code":"S1","name":"온도1","sensor_type":"temperature","scope":"external","unit":"°C"},"range":"24h","stats":{"samples":0},"points":[]}"#

    static let controlResult = #"{"device_id":1,"device_name":"선풍기","action":"open","action_label":"열림","prev_state_label":"닫힘","next_state":"open","next_state_label":"열림","changed":true,"result":"success","message":"선풍기 열림"}"#

    static let alreadyOpenResult = #"{"device_id":1,"device_name":"선풍기","action":"open","action_label":"열림","prev_state_label":"열림","next_state":"open","next_state_label":"열림","changed":false,"result":"skipped","message":"이미 열림 상태입니다."}"#

    private static func defaultReply(host: String, path: String) -> Reply {
        switch path {
        case "/api/dashboard": return Reply(dashboard(host))
        case "/api/health": return Reply(#"{"ok":true,"label":"정상","unacknowledged_alarms":0}"#)
        case "/api/auth/login":
            return Reply(#"{"token":"\#(host) 토큰","username":"farmer","display_name":"농부","role":"operator"}"#)
        case "/api/auth/logout": return Reply("", status: 204)
        case _ where path.hasSuffix("/readings"): return Reply(readings)
        default: return Reply(#"{"detail":"없는 경로"}"#, status: 404)
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let host = request.url?.host ?? "", path = request.url?.path ?? ""
        FakeServer.lock.withLock { FakeServer.requests.append(request) }
        let reply = FakeServer.replies[host + path] ?? FakeServer.defaultReply(host: host, path: path)
        DispatchQueue.global().asyncAfter(deadline: .now() + reply.delay) { [self] in
            stopLock.lock()
            defer { stopLock.unlock() }
            guard !isStopped else { return }
            if let code = reply.failure {
                client?.urlProtocol(self, didFailWithError: URLError(code))
                return
            }
            let response = HTTPURLResponse(
                url: request.url!, statusCode: reply.status, httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json"]
            )!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(reply.json.utf8))
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    /// 취소된 요청에 응답하면 리눅스용 Foundation 이 비정상 종료한다.
    override func stopLoading() { stopLock.withLock { isStopped = true } }
}
