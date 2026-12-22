import Foundation
import Observation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 앱 전역 상태.
///
/// 대시보드는 한 곳에서만 폴링해 모든 탭이 같은 데이터를 본다.
/// 제어 요청이 끝나면 즉시 다시 조회해 서버 상태와 화면을 맞춘다.
@Observable
@MainActor
final class AppModel {

    enum LoadState {
        case loading
        case ready(Dashboard)
        case failed(String)
    }

    /// 처리 중인 제어 대상. 장비와 규칙이 같은 번호를 쓸 수 있어 종류까지 구분한다.
    enum BusyKey: Hashable {
        case device(Int)
        case automation(Int)
        case schedule(Int)
        case alarms
        case engine
    }

    /// 처리 중인 제어. 서버를 바꿨다가 돌아와도 끝나지 않은 제어를 알 수 있도록 서버까지 구분한다.
    private struct RunningControl: Hashable {
        let server: URL?
        let key: BusyKey
    }

    /// 차트 탭에서 고른 센서와 구간.
    struct ChartRequest: Equatable {
        var sensorID: Int?
        var range = "24h"
    }

    private(set) var state: LoadState = .loading
    /// 마지막 조회가 실패해 이전 화면을 유지 중일 때 띄우는 안내.
    private(set) var staleMessage: String?
    private var running: Set<RunningControl> = []
    private(set) var isTestingConnection = false
    private(set) var isLoggingIn = false

    /// 서버가 확인해 준 로그인 사용자. 로그인 직후 첫 조회 전에는 nil 이다.
    private(set) var user: User?

    private(set) var chartRequest = ChartRequest()
    private(set) var readings: Readings?
    private(set) var chartError: String?
    /// 차트 탭이 보이는 동안에만 대시보드와 함께 차트를 갱신한다.
    var isChartVisible = false

    /// 화면 하단에 잠깐 띄우는 안내 메시지.
    var toast: String?

    private(set) var settings: AppSettings

    private let store: SettingsStore
    private let tokens: TokenStore
    private let session: URLSession
    private var client: SmartFarmClient
    private var pollTask: Task<Void, Never>?
    private var dashboardOrder = ResponseOrder()
    private var chartOrder = ResponseOrder()

    init(store: SettingsStore = SettingsStore(), tokens: TokenStore, session: URLSession = .shared) {
        let loaded = store.load()
        settings = loaded
        self.store = store
        self.tokens = tokens
        self.session = session
        client = SmartFarmClient(
            baseURL: loaded.baseURL,
            token: loaded.baseURL.flatMap { tokens.token(for: $0) },
            session: session
        )
    }

    var dashboard: Dashboard? {
        if case .ready(let data) = state { return data }
        return nil
    }

    var timeZone: TimeZone {
        Formats.timeZone(dashboard?.site?.timezone)
    }

    var isLoggedIn: Bool { client.token != nil }

    // MARK: - 폴링

    func startPolling() {
        guard pollTask == nil else { return }
        pollTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let model = self else { return }
                await model.refresh()
                try? await Task.sleep(for: .seconds(model.settings.clampedRefreshSeconds))
            }
        }
    }

    func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    func refresh() async {
        let number = dashboardOrder.next()
        do {
            let data = try await client.dashboard()
            guard dashboardOrder.accept(number) else { return }
            show(data)
        } catch is CancellationError {
            // 백그라운드 전환 등으로 폴링이 중단된 경우 화면을 그대로 둔다.
        } catch {
            guard dashboardOrder.accept(number) else { return }
            let message = errorMessage(for: error)
            if dashboard == nil {
                state = .failed(message)
            } else {
                staleMessage = message
            }
        }
    }

    func refreshNow() {
        Task { await refresh() }
    }

    private func show(_ data: Dashboard) {
        state = .ready(data)
        staleMessage = nil
        user = data.user
        if isLoggedIn && data.user == nil {
            discardToken(of: client)
            toast = "로그인이 만료되었습니다. 설정 탭에서 다시 로그인하세요."
        }

        let sensorIDs = data.sensors.all.map(\.sensorId)
        if let selected = chartRequest.sensorID, sensorIDs.contains(selected) {
            if isChartVisible {
                Task { await loadChart() }
            }
        } else {
            selectChart(sensorID: sensorIDs.first, range: chartRequest.range)
        }
    }

    // MARK: - 제어 (`server` 는 누른 화면의 농장)

    /// 화면에 보이던 상태의 반대 동작을 보낸다. 서버에서 뒤집으면 그사이 상태가 바뀌었거나
    /// 응답이 끊겨 다시 눌렀을 때 의도와 반대로 움직인다.
    func toggleDevice(_ device: Device, on server: URL?) {
        controlDevice(device, action: device.active ? device.deactivateAction : device.activateAction, on: server)
    }

    func controlDevice(_ device: Device, action: String, on server: URL?) {
        run(.device(device.id), on: server) { client in
            let result = try await client.controlDevice(id: device.id, action: action)
            return result.changed ? "\(result.deviceName) → \(result.nextStateLabel)" : result.message
        }
    }

    func setAutomationEnabled(_ rule: AutomationRule, enabled: Bool, on server: URL?) {
        run(.automation(rule.id), on: server) { client in
            let result = try await client.setAutomationEnabled(id: rule.id, enabled: enabled)
            return "\(rule.name) \(result.enabled ? "사용" : "미사용")"
        }
    }

    func setScheduleEnabled(_ schedule: ScheduleRule, enabled: Bool, on server: URL?) {
        run(.schedule(schedule.id), on: server) { client in
            let result = try await client.setScheduleEnabled(id: schedule.id, enabled: enabled)
            return "\(schedule.name) \(result.enabled ? "사용" : "미사용")"
        }
    }

    func acknowledgeAllAlarms(on server: URL?) {
        run(.alarms, on: server) { client in
            let result = try await client.acknowledgeAllAlarms()
            return "알람 \(result.acknowledged)건을 확인 처리했습니다."
        }
    }

    func runEngineTick(on server: URL?) {
        run(.engine, on: server) { client in
            let tick = try await client.runEngineTick()
            let automation = tick.automation.filter { $0.error == nil }.count
            let schedule = tick.schedule.filter { $0.error == nil }.count
            return "엔진 실행: 자동 \(automation)건 / 일정 \(schedule)건"
        }
    }

    func isBusy(_ key: BusyKey) -> Bool {
        running.contains(RunningControl(server: client.baseURL, key: key))
    }

    /// 제어 요청 공통 처리. 결과를 알린 뒤 다시 조회하고, 그 조회가 끝날 때까지 처리 중으로 둔다.
    private func run(
        _ key: BusyKey,
        on server: URL?,
        _ operation: @escaping @MainActor (SmartFarmClient) async throws -> String
    ) {
        // 서버가 바뀌는 순간에 누른 탭이 다른 농장의 같은 번호 장비를 움직이면 안 된다.
        guard server == client.baseURL else {
            toast = "서버가 바뀌어 실행하지 않았습니다. 화면을 확인하고 다시 누르세요."
            return
        }
        let target = client
        let control = RunningControl(server: server, key: key)
        guard running.insert(control).inserted else { return }
        Task {
            defer { running.remove(control) }
            var message: String
            do {
                message = try await operation(target)
            } catch {
                message = errorMessage(for: error)
                if (error as? APIError)?.statusCode == 401 {
                    discardToken(of: target)
                    message += " 설정 탭에서 로그인하세요."
                }
            }

            guard target.baseURL == client.baseURL else {
                toast = "이전 서버: \(message)"
                return
            }
            toast = message
            // 실패한 요청도 서버에서는 실행됐을 수 있어(응답 시간 초과 등) 항상 다시 조회한다.
            await refresh()
        }
    }

    // MARK: - 차트

    func selectChart(sensorID: Int?, range: String) {
        let request = ChartRequest(sensorID: sensorID, range: range)
        guard request != chartRequest else { return }
        chartRequest = request
        readings = nil
        chartError = nil
        chartOrder.dropPending()
    }

    /// 고른 센서의 시계열을 조회한다. 새 결과가 올 때까지, 그리고 실패해도 보던 차트는 그대로 둔다.
    func loadChart() async {
        guard let sensorID = chartRequest.sensorID else { return }
        let number = chartOrder.next()
        do {
            let loaded = try await client.readings(sensorId: sensorID, range: chartRequest.range)
            guard chartOrder.accept(number) else { return }
            readings = loaded
            chartError = nil
        } catch is CancellationError {
            // 다른 탭으로 옮겼거나 센서·구간을 바꿔 새 조회가 시작됐다.
        } catch {
            guard chartOrder.accept(number) else { return }
            chartError = errorMessage(for: error)
        }
    }

    // MARK: - 로그인

    /// 입력한 주소의 서버에 로그인하고, 성공하면 그 주소를 저장한다.
    func logIn(baseURLText: String, username: String, password: String) async -> Bool {
        guard !isLoggingIn else { return false }
        guard let server = normalizedBaseURL(baseURLText) else {
            toast = APIError.invalidBaseURL.message
            return false
        }
        isLoggingIn = true
        defer { isLoggingIn = false }
        do {
            let login = try await makeClient(server).login(
                username: username.trimmingCharacters(in: .whitespacesAndNewlines),
                password: password
            )
            tokens.save(login.token, for: server)
            settings.baseURLText = baseURLText
            settings.username = login.username
            store.save(settings)
            use(makeClient(server, token: login.token))
            toast = "\(login.displayName)님, 로그인했습니다."
            refreshNow()
            return true
        } catch {
            toast = errorMessage(for: error)
            return false
        }
    }

    /// 서버에 연결할 수 없어도 이 기기에서는 로그아웃한다.
    func logOut() {
        let target = client
        discardToken(of: target)
        refreshNow()
        Task {
            do {
                try await target.logout()
                toast = "로그아웃했습니다."
            } catch {
                toast = "이 기기에서 로그아웃했습니다. 서버에는 알리지 못했습니다."
            }
        }
    }

    /// 더 쓸 수 없는 토큰을 지운다. 그 사이 새로 로그인했으면 새 토큰은 그대로 둔다.
    private func discardToken(of target: SmartFarmClient) {
        guard let server = target.baseURL, let token = target.token else { return }
        if tokens.token(for: server) == token {
            tokens.removeToken(for: server)
        }
        if client.baseURL == server && client.token == token {
            use(makeClient(server))
        }
    }

    // MARK: - 설정

    func updateSettings(baseURLText: String, refreshSeconds: Int) {
        guard let server = normalizedBaseURL(baseURLText) else {
            toast = APIError.invalidBaseURL.message
            return
        }
        settings.baseURLText = baseURLText
        settings.refreshSeconds = refreshSeconds
        store.save(settings)
        if server != client.baseURL {
            use(makeClient(server, token: tokens.token(for: server)))
        }

        toast = "설정을 저장했습니다."
        stopPolling()
        startPolling()
    }

    /// 저장하기 전에 입력한 주소를 확인한다. 토큰은 보내지 않는다.
    func testConnection(baseURLText: String) {
        Task {
            isTestingConnection = true
            do {
                let health = try await makeClient(normalizedBaseURL(baseURLText)).health()
                toast = "연결 성공 · 상태 \(health.label) · 미확인 알람 \(health.unacknowledgedAlarms)건"
            } catch {
                toast = errorMessage(for: error)
            }
            isTestingConnection = false
        }
    }

    // MARK: - 공통

    private func makeClient(_ server: URL?, token: String? = nil) -> SmartFarmClient {
        SmartFarmClient(baseURL: server, token: token, session: session)
    }

    /// 요청을 보낼 서버와 토큰을 바꾼다. 이전에 보낸 조회의 늦은 응답은 버리고,
    /// 서버가 바뀌면 이전 서버의 화면도 모두 지운다.
    private func use(_ next: SmartFarmClient) {
        let serverChanged = next.baseURL != client.baseURL
        client = next
        user = nil
        dashboardOrder.dropPending()
        guard serverChanged else { return }

        state = .loading
        staleMessage = nil
        selectChart(sensorID: nil, range: chartRequest.range)
    }

    private func errorMessage(for error: Error) -> String {
        (error as? APIError)?.message ?? error.localizedDescription
    }
}

/// 먼저 보낸 요청의 응답이 늦게 도착해 새 화면을 덮는 것을 막는다.
private struct ResponseOrder {
    private var sent = 0
    private var shown = 0

    mutating func next() -> Int {
        sent += 1
        return sent
    }

    /// 더 나중에 보낸 요청의 응답을 이미 보여줬으면 false.
    mutating func accept(_ number: Int) -> Bool {
        guard number > shown else { return false }
        shown = number
        return true
    }

    /// 지금까지 보낸 요청의 응답은 모두 받지 않는다.
    mutating func dropPending() {
        shown = sent
    }
}
