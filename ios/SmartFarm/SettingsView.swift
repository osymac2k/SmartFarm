import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 설정 - 서버 주소, 사용자, 새로고침 주기.
struct SettingsView: View {
    @Environment(AppModel.self) private var model

    @State private var baseURLText: String = ""
    @State private var username: String = ""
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
                        Text("사용자 아이디").font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
                        TextField("evk0402", text: $username)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Text("제어 이력에 남는 이름입니다.")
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
                            model.updateSettings(
                                baseURLText: baseURLText,
                                username: username,
                                refreshSeconds: Int(refreshSeconds)
                            )
                        }
                        .buttonStyle(.borderedProminent)

                        Button {
                            model.testConnection()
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

                SectionCard(title: "서버 제어 엔진") {
                    Text("센서 수집 → 알람 → 자동 제어 → 일정 제어를 서버에서 즉시 한 번 실행합니다.")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.farmTextDim)
                    Button("엔진 즉시 실행") { model.runEngineTick() }
                        .buttonStyle(.bordered)
                }

                SectionCard(title: "앱 정보") {
                    infoRow("앱", "팜톡 관제 (iOS)")
                    infoRow("연동 서버", "스마트팜 관제 시스템 REST API")
                    infoRow("데모 계정", "evk0402 / smartfarm")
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

    private func infoRow(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label).font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
            Spacer()
            Text(value).font(.system(size: 12)).foregroundStyle(Color.farmTextDim)
        }
    }
}
