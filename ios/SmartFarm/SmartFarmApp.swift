import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

// Xcode 15 의 SDK 는 body 만 메인 액터로 본다. body 밖에서도 AppModel 을 읽는 타입에는
// @MainActor 를 직접 붙인다(다른 화면 파일도 같다).
@main
@MainActor
struct SmartFarmApp: App {
    @State private var model = AppModel(tokens: KeychainTokenStore())
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .preferredColorScheme(.dark)
                .tint(Color.farmAccent)
        }
        .onChange(of: scenePhase) { _, phase in
            // 화면이 보일 때만 폴링한다(배터리 절약).
            switch phase {
            case .active: model.startPolling()
            default: model.stopPolling()
            }
        }
    }
}

/// 탭 구성과 공통 상단 바.
@MainActor
struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        TabView {
            tab(title: "대시보드", systemImage: "house.fill") { DashboardView() }
            tab(title: "제어", systemImage: "slider.horizontal.3") { ControlView() }
            tab(title: "차트", systemImage: "chart.xyaxis.line") { ChartView() }
            tab(title: "알람", systemImage: "bell.fill") { AlarmView() }
            tab(title: "설정", systemImage: "gearshape.fill") { SettingsView() }
        }
        .overlay(alignment: .bottom) {
            if let toast = model.toast {
                ToastView(message: toast)
                    .transition(.opacity)
                    .task(id: toast) {
                        // 새 메시지로 바뀌어 취소되면 새 메시지를 지우지 않는다.
                        guard (try? await Task.sleep(for: .seconds(2.5))) != nil else { return }
                        model.toast = nil
                    }
            }
        }
        .animation(.easeInOut(duration: 0.2), value: model.toast)
    }

    private func tab<Content: View>(
        title: String,
        systemImage: String,
        @ViewBuilder content: @escaping () -> Content
    ) -> some View {
        NavigationStack {
            ZStack {
                Color.farmBackground.ignoresSafeArea()
                content()
            }
            .toolbar { toolbarContent }
            .toolbarBackground(Color.farmBackground, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .navigationBarTitleDisplayMode(.inline)
        }
        .tabItem { Label(title, systemImage: systemImage) }
        .badge(title == "알람" ? (model.dashboard?.status.unacknowledgedAlarms ?? 0) : 0)
    }

    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            VStack(alignment: .leading, spacing: 1) {
                Text(model.dashboard?.site?.name ?? "팜톡 관제")
                    .font(.system(size: 14, weight: .bold))
                Text(Formats.clock(model.dashboard?.serverTime, zone: model.timeZone))
                    .font(.system(size: 10))
                    .foregroundStyle(Color.farmTextDim)
            }
        }
        ToolbarItem(placement: .topBarTrailing) {
            HStack(spacing: 10) {
                if model.staleMessage != nil {
                    // 마지막으로 받은 상태가 지금도 맞는지 알 수 없다.
                    StatusPill(label: "갱신 실패", color: .farmRed)
                } else if let status = model.dashboard?.status {
                    StatusPill(label: status.label, color: .systemState(status.state))
                }
                Button {
                    model.refreshNow()
                } label: {
                    Image(systemName: "arrow.clockwise").foregroundStyle(Color.farmTextDim)
                }
            }
        }
    }
}

/// 로딩/실패/정상 상태를 공통 처리한다.
@MainActor
struct DashboardStateView<Content: View>: View {
    @Environment(AppModel.self) private var model
    @ViewBuilder let content: (Dashboard) -> Content

    var body: some View {
        switch model.state {
        case .loading:
            ProgressView("불러오는 중")
                .frame(maxWidth: .infinity, maxHeight: .infinity)

        case .failed(let message):
            VStack(spacing: 12) {
                WarningBanner(message: message, isError: true)
                Button("다시 시도") { model.refreshNow() }
                    .buttonStyle(.borderedProminent)
                Text("설정 탭에서 서버 주소를 확인하세요.")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.farmTextDim)
            }
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, maxHeight: .infinity)

        case .ready(let data):
            VStack(spacing: 8) {
                if let stale = model.staleMessage {
                    WarningBanner(message: stale).padding(.horizontal, 12)
                }
                content(data)
            }
        }
    }
}
