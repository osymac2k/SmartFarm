import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// 사용자에게 그대로 보여줄 수 있는 오류.
public struct APIError: LocalizedError, Sendable {
    public let statusCode: Int
    public let message: String

    public init(statusCode: Int, message: String) {
        self.statusCode = statusCode
        self.message = message
    }

    public var errorDescription: String? { message }

    public static func network(_ underlying: Error) -> APIError {
        APIError(statusCode: 0, message: "서버에 연결할 수 없습니다. 주소와 네트워크를 확인하세요.")
    }

    public static let invalidBaseURL = APIError(statusCode: 0, message: "서버 주소가 올바르지 않습니다.")
}

/// "192.168.0.10:8000" 처럼 입력해도 동작하도록 보정한다. 서버 주소로 쓸 수 없는 값이면 nil 이다.
public func normalizedBaseURL(_ text: String) -> URL? {
    var address = text.trimmingCharacters(in: .whitespacesAndNewlines)
    if !address.contains("://") { address = "http://" + address }
    if !address.hasSuffix("/") { address += "/" }

    // URL(string:) 은 서버 이름이 없거나 포트가 범위를 벗어난 주소도 받아들이므로 형식을 직접 확인한다.
    let format = #/(https?://([\w.\-]+|\[[\w:.%]+\])(?::(\d+))?)(?:/[^\s?#/]+)*//#
    guard let match = address.lowercased().wholeMatch(of: format) else { return nil }
    // "http//192.168.0.10" 처럼 스킴의 콜론을 빠뜨리면 http 가 서버 이름이 된다.
    if match.2 == "http" || match.2 == "https" { return nil }
    if let port = match.3, !(1...65535).contains(Int(port) ?? 0) { return nil }
    // 토큰을 주소별로 저장하므로 대소문자만 다르게 적은 서버를 같은 서버로 맞춘다. 경로는 입력한 그대로 둔다.
    return URL(string: String(match.1) + address.dropFirst(match.1.count))
}

/// 스마트팜 관제 서버 REST 클라이언트.
///
/// 주소와 토큰은 만들 때 함께 정하고 바꾸지 않는다. 서버를 바꾸거나 로그인하면 새로 만들므로
/// 한 서버의 토큰이 다른 서버로 전송되지 않는다.
public struct SmartFarmClient: Sendable {

    public let baseURL: URL?
    public let token: String?
    private let session: URLSession
    /// 요청 하나에 쓸 수 있는 전체 시간(초).
    let timeLimit: Double
    private let decoder: JSONDecoder

    public init(baseURL: URL?, token: String? = nil, session: URLSession = .shared, timeLimit: Double = 15) {
        self.baseURL = baseURL
        self.token = token
        self.session = session
        self.timeLimit = timeLimit

        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        self.decoder = decoder
    }

    // MARK: - 조회

    public func health() async throws -> Health {
        try await get("api/health")
    }

    public func dashboard() async throws -> Dashboard {
        var dashboard: Dashboard = try await get("api/dashboard")
        dashboard.server = baseURL
        return dashboard
    }

    public func readings(sensorId: Int, range: String) async throws -> Readings {
        try await get("api/sensors/\(sensorId)/readings", query: [URLQueryItem(name: "range", value: range)])
    }

    // MARK: - 로그인

    public func login(username: String, password: String) async throws -> LoginResponse {
        try await send("api/auth/login", method: "POST", body: ["username": username, "password": password])
    }

    public func logout() async throws {
        _ = try await data(for: request("api/auth/logout", method: "POST"))
    }

    // MARK: - 제어 (토큰 필요)

    public func controlDevice(id: Int, action: String) async throws -> ControlResult {
        try await send("api/devices/\(id)/control", method: "POST", body: ["action": action])
    }

    public func setAutomationEnabled(id: Int, enabled: Bool) async throws -> EnabledResponse {
        try await send("api/automations/\(id)/enabled", method: "PATCH", body: ["enabled": enabled])
    }

    public func setScheduleEnabled(id: Int, enabled: Bool) async throws -> EnabledResponse {
        try await send("api/schedules/\(id)/enabled", method: "PATCH", body: ["enabled": enabled])
    }

    public func acknowledgeAllAlarms() async throws -> AcknowledgeAllResponse {
        try await send("api/alarms/ack-all", method: "POST")
    }

    public func runEngineTick() async throws -> EngineTick {
        try await send("api/engine/tick", method: "POST")
    }

    // MARK: - 공통 처리

    private func get<T: Decodable>(_ path: String, query: [URLQueryItem] = []) async throws -> T {
        try await decode(data(for: request(path, method: "GET", query: query)))
    }

    private func send<T: Decodable>(_ path: String, method: String, body: [String: Any]? = nil) async throws -> T {
        try await decode(data(for: request(path, method: method, body: body)))
    }

    private func request(
        _ path: String,
        method: String,
        query: [URLQueryItem] = [],
        body: [String: Any]? = nil
    ) throws -> URLRequest {
        guard let baseURL,
              var components = URLComponents(url: baseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)
        else {
            throw APIError.invalidBaseURL
        }
        if !query.isEmpty {
            components.queryItems = query
        }
        guard let url = components.url else { throw APIError.invalidBaseURL }

        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 10
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token {
            request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        return request
    }

    private func data(for request: URLRequest) async throws -> Data {
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await load(request)
        } catch where error is CancellationError || (error as? URLError)?.code == .cancelled {
            // 화면 전환 등으로 취소된 요청은 통신 장애가 아니다.
            throw CancellationError()
        } catch {
            throw APIError.network(error)
        }

        guard let http = response as? HTTPURLResponse else {
            throw APIError(statusCode: 0, message: "서버 응답을 이해할 수 없습니다.")
        }

        guard (200..<300).contains(http.statusCode) else {
            let detail = (try? decoder.decode(ServerError.self, from: data))?.detail
            throw APIError(
                statusCode: http.statusCode,
                message: detail ?? "요청이 실패했습니다 (HTTP \(http.statusCode))."
            )
        }
        return data
    }

    /// `timeoutInterval` 은 응답이 끊긴 시간만 재므로 조금씩 계속 오는 응답은 끝나지 않는다.
    /// 그동안 장비를 누를 수 없고 갱신도 멈추므로 전체 시간을 따로 제한한다.
    private func load(_ request: URLRequest) async throws -> (Data, URLResponse) {
        try await withThrowingTaskGroup(of: (Data, URLResponse).self) { group in
            group.addTask { try await session.data(for: request) }
            group.addTask {
                try await Task.sleep(for: .seconds(timeLimit))
                throw URLError(.timedOut)
            }
            defer { group.cancelAll() }
            return try await group.next()!
        }
    }

    private func decode<T: Decodable>(_ data: Data) throws -> T {
        do {
            return try decoder.decode(T.self, from: data)
        } catch {
            throw APIError(statusCode: 0, message: "응답을 해석하지 못했습니다: \(error.localizedDescription)")
        }
    }
}
