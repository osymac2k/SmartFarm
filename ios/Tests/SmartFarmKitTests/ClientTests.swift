import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import SmartFarmKit

/// URLProtocol 스텁으로 실제 요청 경로·본문·오류 처리를 확인한다(네트워크 없음).
final class ClientTests: XCTestCase {

    private var client: SmartFarmClient!

    override func setUp() {
        super.setUp()
        StubURLProtocol.reset()

        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubURLProtocol.self]
        let session = URLSession(configuration: configuration)
        let base = URL(string: "http://127.0.0.1:8000/")

        client = SmartFarmClient(baseURL: { base }, session: session)
    }

    override func tearDown() {
        StubURLProtocol.reset()
        client = nil
        super.tearDown()
    }

    func testDashboardRequest() async throws {
        StubURLProtocol.respond(json: #"{"site":{"name":"다온정보기술 사무실"},"summary":{"sensors":8}}"#)

        let dashboard = try await client.dashboard(username: "evk0402")

        XCTAssertEqual(dashboard.site?.name, "다온정보기술 사무실")
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "GET")
        XCTAssertEqual(request.url?.path, "/api/dashboard")
        XCTAssertEqual(request.url?.query, "username=evk0402")
    }

    func testToggleDeviceRequest() async throws {
        StubURLProtocol.respond(
            json: #"{"device_id":4,"device_name":"선풍기","next_state":"open","next_state_label":"열림","changed":true,"action":"open","action_label":"열림","prev_state_label":"닫힘","result":"success","message":"선풍기 열림"}"#
        )

        let result = try await client.toggleDevice(id: 4, actor: "evk0402")

        XCTAssertEqual(result.nextStateLabel, "열림")
        let request = try XCTUnwrap(StubURLProtocol.lastRequest)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/api/devices/4/toggle")
        XCTAssertEqual(request.url?.query, "actor=evk0402")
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

    func testServerErrorDetailIsSurfaced() async {
        StubURLProtocol.respond(json: #"{"detail":"조명 은(는) 열림/닫힘 제어만 지원합니다."}"#, status: 400)

        do {
            _ = try await client.controlDevice(id: 1, action: "on", actor: "evk0402")
            XCTFail("오류가 발생해야 한다")
        } catch let error as APIError {
            XCTAssertEqual(error.statusCode, 400)
            XCTAssertEqual(error.message, "조명 은(는) 열림/닫힘 제어만 지원합니다.")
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
        let broken = SmartFarmClient(baseURL: { nil })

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
    nonisolated(unsafe) private static var failure: URLError.Code?

    static func reset() {
        lastRequest = nil
        lastBody = nil
        responseBody = Data()
        statusCode = 200
        failure = nil
    }

    static func respond(json: String, status: Int = 200) {
        responseBody = Data(json.utf8)
        statusCode = status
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
        client?.urlProtocol(self, didLoad: StubURLProtocol.responseBody)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
