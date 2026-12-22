import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 설정 - 서버 주소, 새로고침 주기, 로그인.
@MainActor
struct SettingsView: View {
    @Environment(AppModel.self) private var model

    @State private var baseURLText: String = ""
    @State private var username: String = ""
    @State private var password: String = ""
    @State private var refreshSeconds: Double = 10

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                SectionCard(title: "서버 연결") {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("서버 주소").font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
                        TextField("http://192.168.0.10:8000", text: $baseURLText)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                        Text("시뮬레이터는 http://127.0.0.1:8000, 실제 기기는 PC 의 내부망 IP 를 입력하세요.")
                            .font(.system(size: 10))
                            .foregroundStyle(Color.farmTextFaint)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("자동 새로고침 주기: \(Int(refreshSeconds))초").font(.system(size: 13))
                        Slider(value: $refreshSeconds, in: 5...60, step: 5)
                        Text("짧을수록 최신 상태를 빨리 보지만 배터리와 서버 부하가 늘어납니다.")
                            .font(.system(size: 10))
                            .foregroundStyle(Color.farmTextFaint)
                    }

                    HStack(spacing: 8) {
                        Button("저장") {
                            model.updateSettings(baseURLText: baseURLText, refreshSeconds: Int(refreshSeconds))
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(model.isLoggingIn)

                        Button {
                            model.testConnection(baseURLText: baseURLText)
                        } label: {
                            if model.isTestingConnection {
                                ProgressView()
                            } else {
                                Text("연결 테스트")
                            }
                        }
                        .buttonStyle(.bordered)
                        .disabled(model.isTestingConnection)

                        Spacer(minLength: 0)
                    }
                }

                SectionCard(title: "로그인") {
                    if isLoggedInToTypedServer {
                        accountRow
                    } else {
                        loginForm
                    }
                }

                SectionCard(title: "서버 제어 엔진") {
                    Text("센서 수집 → 알람 → 자동 제어 → 일정 제어를 서버에서 즉시 한 번 실행합니다.")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.farmTextDim)
                    Button("엔진 즉시 실행") { model.runEngineTick(on: typedServer) }
                        .buttonStyle(.bordered)
                        .disabled(!isTypedServerSaved || model.isBusy(.engine))
                    if !isTypedServerSaved {
                        Text("입력한 주소가 저장된 주소와 다릅니다. 저장한 뒤 실행하세요.")
                            .font(.system(size: 10))
                            .foregroundStyle(Color.farmTextFaint)
                    }
                }

                SectionCard(title: "앱 정보") {
                    infoRow("앱", "팜톡 관제 (iOS)")
                    infoRow("연동 서버", "스마트팜 관제 시스템 REST API")
                }
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 16)
        }
        .onAppear {
            baseURLText = model.settings.baseURLText
            username = model.settings.username
            refreshSeconds = Double(model.settings.clampedRefreshSeconds)
        }
    }

    private var typedServer: URL? { normalizedBaseURL(baseURLText) }

    private var isTypedServerSaved: Bool { typedServer == model.settings.baseURL }

    /// 주소 칸에 다른 서버를 입력하면 그 서버의 로그인 칸을 보여준다.
    private var isLoggedInToTypedServer: Bool { model.isLoggedIn && isTypedServerSaved }

    private var accountRow: some View {
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text(model.user.map { "\($0.displayName) (\($0.username))" } ?? "로그인됨")
                    .font(.system(size: 13, weight: .semibold))
                if model.user?.isViewer == true {
                    Text("조회 전용 계정이라 제어할 수 없습니다.")
                        .font(.system(size: 10))
                        .foregroundStyle(Color.farmTextFaint)
                }
            }
            Spacer()
            Button("로그아웃") { model.logOut() }
                .buttonStyle(.bordered)
        }
    }

    private var loginForm: some View {
        VStack(alignment: .leading, spacing: 10) {
            TextField("아이디", text: $username)
                .textFieldStyle(.roundedBorder)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            SecureField("비밀번호", text: $password)
                .textFieldStyle(.roundedBorder)
            Text("장비를 제어하려면 로그인하세요. 위에 입력한 주소로 로그인하고, 성공하면 그 주소를 저장합니다.")
                .font(.system(size: 10))
                .foregroundStyle(Color.farmTextFaint)
            Button {
                Task {
                    if await model.logIn(baseURLText: baseURLText, username: username, password: password) {
                        password = ""
                    }
                }
            } label: {
                if model.isLoggingIn {
                    ProgressView()
                } else {
                    Text("로그인")
                }
            }
            .buttonStyle(.borderedProminent)
            .disabled(model.isLoggingIn || username.isEmpty || password.isEmpty)
        }
    }

    private func infoRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
            Spacer()
            Text(value).font(.system(size: 12)).foregroundStyle(Color.farmTextDim)
        }
    }
}
