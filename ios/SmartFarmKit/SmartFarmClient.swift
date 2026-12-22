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

/// "192.168.0.10:8000" 처럼 입력해도 동작하도록 보정한다.
public func normalizedBaseURL(_ text: String) -> URL? {
    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return nil }

    let withScheme: String
    if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
        withScheme = trimmed
    } else {
        withScheme = "http://" + trimmed
    }
    let normalized = withScheme.hasSuffix("/") ? withScheme : withScheme + "/"
    return URL(string: normalized)
}

/// 스마트팜 관제 서버 REST 클라이언트.
///
/// 서버 주소는 설정에서 바뀔 수 있으므로 요청할 때마다 `baseURL` 클로저로 읽는다.
public struct SmartFarmClient: Sendable {

    private let session: URLSession
    private let baseURL: @Sendable () -> URL?
    private let decoder: JSONDecoder

    public init(baseURL: @escaping @Sendable () -> URL?, session: URLSession = .shared) {
        self.baseURL = baseURL
        self.session = session

        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        self.decoder = decoder
    }

    // MARK: - 조회

    public func health() async throws -> Health {
        try await get("api/health")
    }

    public func dashboard(username: String?) async throws -> Dashboard {
        let query = (username?.isEmpty == false) ? [URLQueryItem(name: "username", value: username)] : []
        return try await get("api/dashboard", query: query)
    }

    public func readings(sensorId: Int, range: String) async throws -> Readings {
        try await get("api/sensors/\(sensorId)/readings", query: [URLQueryItem(name: "range", value: range)])
    }

    // MARK: - 제어

    public func toggleDevice(id: Int, actor: String?) async throws -> ControlResult {
        let query = (actor?.isEmpty == false) ? [URLQueryItem(name: "actor", value: actor)] : []
        return try await send("api/devices/\(id)/toggle", method: "POST", query: query)
    }

    public func controlDevice(id: Int, action: String, actor: String?) async throws -> ControlResult {
        let body: [String: Any] = ["action": action, "actor": actor as Any]
        return try await send("api/devices/\(id)/control", method: "POST", body: body)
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
        try await perform(request(path, method: "GET", query: query, body: nil))
    }

    private func send<T: Decodable>(
        _ path: String,
        method: String,
        query: [URLQueryItem] = [],
        body: [String: Any]? = nil
    ) async throws -> T {
        try await perform(request(path, method: method, query: query, body: body))
    }

    private func request(
        _ path: String,
        method: String,
        query: [URLQueryItem],
        body: [String: Any]?
    ) throws -> URLRequest {
        guard let base = baseURL(),
              var components = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false)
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

        if let body {
            // nil 값(예: actor 미지정)은 보내지 않는다.
            let cleaned = body.compactMapValues { value -> Any? in
                if value is NSNull { return nil }
                if let optional = value as? String?, optional == nil { return nil }
                return value
            }
            request.httpBody = try JSONSerialization.data(withJSONObject: cleaned)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        return request
    }

    private func perform<T: Decodable>(_ request: URLRequest) async throws -> T {
        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch let error as URLError where error.code == .cancelled {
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

        do {
            return try decoder.decode(T.self, from: data)
        } catch {
            throw APIError(statusCode: http.statusCode, message: "응답을 해석하지 못했습니다: \(error.localizedDescription)")
        }
    }
}
