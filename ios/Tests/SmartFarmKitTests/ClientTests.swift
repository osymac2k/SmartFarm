import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import SmartFarmKit

/// URLProtocol 스텁으로 실제 요청 경로·본문·오류 처리를 확인한다(네트워크 없음).
final class ClientTests: XCTestCase {

    private var session: URLSession!
    private var client: SmartFarmClient!

    override func setUp() {
        super.setUp()
        StubURLProtocol.reset()

        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubURLProtocol.self]
        session = URLSession(configuration: configuration)
        client = SmartFarmClient(baseURL: URL(string: "http://127.0.0.1:8000/"), token: "토큰A", session: session)
    }

    override func tearDown() {
        StubURLProtocol.reset()
        client = nil
        session = nil
        super.tearDown()
    }

    func testDashboardRequest() async throws {
        StubURLProtocol.respond(json: #"{"site":{"name":"다온정보기술 사무실"},"summary":{"sensors":8}}"#)

        let dashboard = try await client.dashboard()

        XCTAssertEqual(dashboard.site?.name, "다온정보기술 사무실")
        XCTAssertEqual(dashboard.server, client.baseURL)
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/dashboard")
        XCTAssertNil(request.url?.query)
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer 토큰A")
    }

    func testReadingsRequestSendsRange() async throws {
        StubURLProtocol.respond(
            json: #"{"sensor":{"id":3,"code":"S3","name":"온도1","sensor_type":"temperature","scope":"internal","unit":"°C"},"range":"7d","stats":{"samples":0},"points":[]}"#
        )

        let readings = try await client.readings(sensorId: 3, range: "7d")

        XCTAssertEqual(readings.range, "7d")
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/sensors/3/readings")
        XCTAssertEqual(request.url?.query, "range=7d")
    }

    func testRequestWithoutTokenHasNoAuthorizationHeader() async throws {
        StubURLProtocol.respond(json: "{}")

        _ = try await SmartFarmClient(baseURL: client.baseURL, session: session).dashboard()

        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
    }

    func testLoginRequest() async throws {
        StubURLProtocol.respond(
            json: #"{"token":"새토큰","expires_at":"2026-12-29T11:51:50Z","username":"evk0402","display_name":"관리자","role":"admin"}"#
        )

        let login = try await client.login(username: "evk0402", password: "비밀 번호")

        XCTAssertEqual(login.token, "새토큰")
        XCTAssertEqual(login.role, "admin")
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/auth/login")

        let body = try XCTUnwrap(StubURLProtocol.lastBody)
        let decoded = try JSONSerialization.jsonObject(with: body) as? [String: String]
        XCTAssertEqual(decoded, ["username": "evk0402", "password": "비밀 번호"])
    }

    func testLogoutAcceptsEmptyResponse() async throws {
        StubURLProtocol.respond(json: "", status: 204)

        try await client.logout()

        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/auth/logout")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer 토큰A")
    }

    func testControlDeviceRequest() async throws {
        StubURLProtocol.respond(
            json: #"{"device_id":4,"device_name":"선풍기","next_state":"open","next_state_label":"열림","changed":true,"action":"open","action_label":"열림","prev_state_label":"닫힘","result":"success","message":"선풍기 열림"}"#
        )

        let result = try await client.controlDevice(id: 4, action: "open")

        XCTAssertEqual(result.nextStateLabel, "열림")
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/devices/4/control")
        XCTAssertNil(request.url?.query)

        let body = try XCTUnwrap(StubURLProtocol.lastBody)
        let decoded = try JSONSerialization.jsonObject(with: body) as? [String: String]
        XCTAssertEqual(decoded, ["action": "open"])
    }

    func testSetAutomationEnabledSendsBody() async throws {
        StubURLProtocol.respond(json: #"{"id":1,"enabled":false}"#)

        let response = try await client.setAutomationEnabled(id: 1, enabled: false)

        XCTAssertFalse(response.enabled)
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "PATCH")
        XCTAssertEqual(request.url?.path, "/api/automations/1/enabled")

        let body = try XCTUnwrap(StubURLProtocol.lastBody)
        let decoded = try JSONSerialization.jsonObject(with: body) as? [String: Any]
        XCTAssertEqual(decoded?["enabled"] as? Bool, false)
    }

    func testSetScheduleEnabledSendsBody() async throws {
        StubURLProtocol.respond(json: #"{"id":3,"enabled":true}"#)

        let response = try await client.setScheduleEnabled(id: 3, enabled: true)

        XCTAssertTrue(response.enabled)
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "PATCH")
        XCTAssertEqual(request.url?.path, "/api/schedules/3/enabled")

        let body = try XCTUnwrap(StubURLProtocol.lastBody)
        let decoded = try JSONSerialization.jsonObject(with: body) as? [String: Any]
        XCTAssertEqual(decoded?["enabled"] as? Bool, true)
    }

    func testAcknowledgeAllAlarmsRequest() async throws {
        StubURLProtocol.respond(json: #"{"acknowledged":2}"#)

        let response = try await client.acknowledgeAllAlarms()

        XCTAssertEqual(response.acknowledged, 2)
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/alarms/ack-all")
    }

    func testServerErrorDetailIsSurfaced() async {
        StubURLProtocol.respond(json: #"{"detail":"조명 은(는) 열림/닫힘 제어만 지원합니다."}"#, status: 400)

        do {
            _ = try await client.controlDevice(id: 1, action: "on")
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertEqual(error.statusCode, 400)
            XCTAssertEqual(error.message, "조명 은(는) 열림/닫힘 제어만 지원합니다.")
        } catch {
            XCTFail("APIError 가 아니다: \(error)")
        }
    }

    func testControlWithoutLoginReturns401() async {
        StubURLProtocol.respond(json: #"{"detail":"로그인이 필요합니다."}"#, status: 401)

        do {
            _ = try await client.controlDevice(id: 4, action: "open")
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertEqual(error.statusCode, 401)
            XCTAssertEqual(error.message, "로그인이 필요합니다.")
        } catch {
            XCTFail("APIError 가 아니다: \(error)")
        }
    }

    func testNetworkFailureMessage() async {
        StubURLProtocol.fail(with: .cannotConnectToHost)

        do {
            _ = try await client.health()
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertTrue(error.message.contains("연결할 수 없습니다"))
        } catch {
            XCTFail("APIError 가 아니다: \(error)")
        }
    }

    func testUnfinishedResponseIsCutAtTimeLimit() async throws {
        StubURLProtocol.respond(json: "{}", delay: 1)

        do {
            _ = try await SmartFarmClient(baseURL: client.baseURL, session: session, timeLimit: 0.2).dashboard()
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertTrue(error.message.contains("연결할 수 없습니다"))
        }
        // 앱은 제한을 따로 정하지 않으므로 기본값을 쓴다.
        XCTAssertEqual(client.timeLimit, 15)
        XCTAssertEqual(StubURLProtocol.lastRequest?.timeoutInterval, 10)
    }

    func testCancelledRequestIsNotReportedAsNetworkFailure() async {
        StubURLProtocol.fail(with: .cancelled)

        do {
            _ = try await client.health()
            XCTFail("오류가 발생해야 한다")
        } catch {
            XCTAssertTrue(error is CancellationError, "취소가 아니다: \(error)")
        }
    }

    func testInvalidBaseURL() async {
        let broken = SmartFarmClient(baseURL: nil)

        do {
            _ = try await broken.health()
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertEqual(error.message, APIError.invalidBaseURL.message)
        } catch {
            XCTFail("APIError 가 아니다: \(error)")
        }
    }
}

/// 테스트용 응답 스텁.
final class StubURLProtocol: URLProtocol {

    nonisolated(unsafe) static var lastRequest: URLRequest?
    nonisolated(unsafe) static var lastBody: Data?
    nonisolated(unsafe) private static var responseBody = Data()
    nonisolated(unsafe) private static var statusCode = 200
    nonisolated(unsafe) private static var delay = 0.0
    nonisolated(unsafe) private static var failure: URLError.Code?

    private let stopLock = NSLock()
    private var isStopped = false

    static func reset() {
        lastRequest = nil
        lastBody = nil
        responseBody = Data()
        statusCode = 200
        delay = 0
        failure = nil
    }

    /// `delay` 는 응답 헤더를 보낸 뒤 본문을 보낼 때까지의 시간(초).
    static func respond(json: String, status: Int = 200, delay: Double = 0) {
        responseBody = Data(json.utf8)
        statusCode = status
        self.delay = delay
        failure = nil
    }

    static func fail(with code: URLError.Code) {
        failure = code
    }

    override class func canInit(with request: URLRequest) -> Bool { true }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        StubURLProtocol.lastRequest = request
        StubURLProtocol.lastBody = request.httpBody ?? request.httpBodyStream.map { stream in
            stream.open()
            defer { stream.close() }
            var data = Data()
            let size = 4096
            let buffer = UnsafeMutablePointer<UInt8>.allocate(capacity: size)
            defer { buffer.deallocate() }
            while stream.hasBytesAvailable {
                let read = stream.read(buffer, maxLength: size)
                if read <= 0 { break }
                data.append(buffer, count: read)
            }
            return data
        }

        if let code = StubURLProtocol.failure {
            client?.urlProtocol(self, didFailWithError: URLError(code))
            return
        }

        let response = HTTPURLResponse(
            url: request.url!,
            statusCode: StubURLProtocol.statusCode,
            httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]
        )!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        let body = StubURLProtocol.responseBody
        DispatchQueue.global().asyncAfter(deadline: .now() + StubURLProtocol.delay) { [self] in
            stopLock.withLock {
                guard !isStopped else { return }
                client?.urlProtocol(self, didLoad: body)
                client?.urlProtocolDidFinishLoading(self)
            }
        }
    }

    /// 취소된 요청에 응답하면 리눅스용 Foundation 이 비정상 종료한다.
    override func stopLoading() { stopLock.withLock { isStopped = true } }
}
