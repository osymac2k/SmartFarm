import Foundation
#if canImport(Security)
import Security
#endif

/// 로그인 토큰 저장소.
///
/// 토큰은 발급한 서버 주소와 함께 저장하고 그 주소로만 꺼낸다. 비밀번호는 저장하지 않는다.
public protocol TokenStore {
    func token(for server: URL) -> String?
    func save(_ token: String, for server: URL)
    func removeToken(for server: URL)
}

#if canImport(Security)
/// 키체인 저장소. 서버 주소가 항목의 계정 이름이 된다.
///
/// 저장에 실패해도 실행 중에는 로그인이 유지되고 앱을 다시 켤 때 로그인하면 되므로 오류를 따로 알리지 않는다.
public struct KeychainTokenStore: TokenStore {

    public init() {}

    public func token(for server: URL) -> String? {
        var search = item(for: server)
        search[kSecReturnData as String] = true
        var found: CFTypeRef?
        guard SecItemCopyMatching(search as CFDictionary, &found) == errSecSuccess,
              let data = found as? Data
        else { return nil }
        return String(data: data, encoding: .utf8)
    }

    public func save(_ token: String, for server: URL) {
        removeToken(for: server)
        var added = item(for: server)
        added[kSecValueData as String] = Data(token.utf8)
        // 백업으로 다른 기기에 옮겨지지 않게 한다.
        added[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        SecItemAdd(added as CFDictionary, nil)
    }

    public func removeToken(for server: URL) {
        SecItemDelete(item(for: server) as CFDictionary)
    }

    private func item(for server: URL) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "kr.smartfarm.ios.token",
            kSecAttrAccount as String: server.absoluteString,
        ]
    }
}
#endif
