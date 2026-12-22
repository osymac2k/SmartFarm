import Foundation
import Observation

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 앱 전역 상태.
///
/// 대시보드는 한 곳에서만 폴링해 모든 탭이 같은 데이터를 본다.
/// 제어에 성공하면 즉시 다시 조회해 서버 상태와 화면을 맞춘다.
@Observable
@MainActor
final class AppModel {

    enum LoadState {
        case loading
        case ready(Dashboard)
        case failed(String)
    }

    private(set) var state: LoadState = .loading
    /// 통신이 끊겼지만 이전 화면을 유지 중일 때 띄우는 안내.
    private(set) var staleMessage: String?
    private(set) var busyIDs: Set<Int> = []
    private(set) var isTestingConnection = false

    /// 화면 하단에 잠깐 띄우는 안내 메시지.
    var toast: String?

    private(set) var settings: AppSettings

    private let store = SettingsStore()
    private var client: SmartFarmClient
    private var pollTask: Task<Void, Never>?
    private var lastDashboard: Dashboard?

    init() {
        let loaded = SettingsStore().load()
        settings = loaded
        client = AppModel.makeClient(for: loaded)
    }

    private static func makeClient(for settings: AppSettings) -> SmartFarmClient {
        let url = settings.baseURL
        return SmartFarmClient(baseURL: { url })
    }

    var dashboard: Dashboard? {
        if case .ready(let data) = state { return data }
        return nil
    }

    var timeZone: TimeZone {
        Formats.timeZone(dashboard?.site?.timezone)
    }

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
        do {
            let data = try await client.dashboard(username: settings.username)
            lastDashboard = data
            state = .ready(data)
            staleMessage = nil
        } catch is CancellationError {
            // 백그라운드 전환 등으로 폴링이 중단된 경우 화면을 그대로 둔다.
        } catch {
            let message = errorMessage(for: error)
            if let last = lastDashboard {
                state = .ready(last)
                staleMessage = message
            } else {
                state = .failed(message)
            }
        }
    }

    func refreshNow() {
        Task { await refresh() }
    }

    // MARK: - 제어

    func toggleDevice(_ device: Device) {
        run(busyID: device.id) { [self] in
            let result = try await client.toggleDevice(id: device.id, actor: settings.username)
            return "\(result.deviceName) → \(result.nextStateLabel)"
        }
    }

    func controlDevice(_ device: Device, action: String) {
        run(busyID: device.id) { [self] in
            let result = try await client.controlDevice(id: device.id, action: action, actor: settings.username)
            return result.changed ? "\(result.deviceName) → \(result.nextStateLabel)" : result.message
        }
    }

    func setAutomationEnabled(_ rule: AutomationRule, enabled: Bool) {
        run(busyID: rule.id) { [self] in
            let result = try await client.setAutomationEnabled(id: rule.id, enabled: enabled)
            return "\(rule.name) \(result.enabled ? "사용" : "미사용")"
        }
    }

    func setScheduleEnabled(_ schedule: ScheduleRule, enabled: Bool) {
        run(busyID: schedule.id) { [self] in
            let result = try await client.setScheduleEnabled(id: schedule.id, enabled: enabled)
            return "\(schedule.name) \(result.enabled ? "사용" : "미사용")"
        }
    }

    func acknowledgeAllAlarms() {
        run(busyID: nil) { [self] in
            let result = try await client.acknowledgeAllAlarms()
            return "알람 \(result.acknowledged)건을 확인 처리했습니다."
        }
    }

    func runEngineTick() {
        run(busyID: nil) { [self] in
            let tick = try await client.runEngineTick()
            return "엔진 실행: 자동 \(tick.automation.count)건 / 일정 \(tick.schedule.count)건"
        }
    }

    func isBusy(_ id: Int) -> Bool { busyIDs.contains(id) }

    // MARK: - 차트

    func readings(sensorID: Int, range: String) async throws -> Readings {
        try await client.readings(sensorId: sensorID, range: range)
    }

    // MARK: - 설정

    func updateSettings(baseURLText: String, username: String, refreshSeconds: Int) {
        var updated = settings
        updated.baseURLText = baseURLText
        updated.username = username
        updated.refreshSeconds = refreshSeconds

        settings = updated
        store.save(updated)
        client = AppModel.makeClient(for: updated)

        toast = "설정을 저장했습니다."
        stopPolling()
        startPolling()
    }

    func testConnection() {
        Task {
            isTestingConnection = true
            do {
                let health = try await client.health()
                toast = "연결 성공 · 상태 \(health.label) · 미확인 알람 \(health.unacknowledgedAlarms)건"
            } catch {
                toast = errorMessage(for: error)
            }
            isTestingConnection = false
        }
    }

    // MARK: - 공통

    private func run(busyID: Int?, _ operation: @escaping @MainActor () async throws -> String) {
        Task {
            if let busyID { busyIDs.insert(busyID) }
            do {
                toast = try await operation()
                await refresh()
            } catch {
                toast = errorMessage(for: error)
            }
            if let busyID { busyIDs.remove(busyID) }
        }
    }

    private func errorMessage(for error: Error) -> String {
        (error as? APIError)?.message ?? error.localizedDescription
    }
}
