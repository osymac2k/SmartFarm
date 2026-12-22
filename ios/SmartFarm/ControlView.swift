import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 제어 - 장비 수동 제어, 자동/일정 제어 사용여부.
@MainActor
struct ControlView: View {
    @Environment(AppModel.self) private var model
    @State private var tab: Tab = .devices

    private enum Tab: String, CaseIterable, Identifiable {
        case devices = "장비"
        case automations = "자동 제어"
        case schedules = "일정 제어"

        var id: String { rawValue }
    }

    var body: some View {
        DashboardStateView { data in
            VStack(spacing: 10) {
                Picker("", selection: $tab) {
                    ForEach(Tab.allCases) { item in
                        Text(item.rawValue).tag(item)
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 12)

                ScrollView {
                    VStack(spacing: 10) {
                        switch tab {
                        case .devices:
                            deviceList(data)
                        case .automations:
                            automationList(data)
                        case .schedules:
                            scheduleList(data)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 16)
                }
            }
        }
    }

    @ViewBuilder
    private func deviceList(_ data: Dashboard) -> some View {
        if data.devices.isEmpty {
            EmptyStateView(text: "등록된 장비가 없습니다")
        } else {
            ForEach(data.devices) { device in
                SectionCard(title: device.name, subtitle: device.houseName) {
                    HStack(spacing: 10) {
                        Image(systemName: Symbols.device(device.deviceType))
                            .font(.system(size: 18))
                            .foregroundStyle(device.active ? Color.farmRed : Color.farmTextDim)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(device.stateLabel).font(.system(size: 13, weight: .semibold))
                            Text("마지막 변경 " + Formats.hourMinute(device.updatedAt, zone: model.timeZone))
                                .font(.system(size: 10))
                                .foregroundStyle(Color.farmTextFaint)
                        }
                        Spacer(minLength: 0)

                        if model.isBusy(.device(device.id)) {
                            ProgressView()
                        } else {
                            HStack(spacing: 6) {
                                Button(device.isOpenClose ? "열림" : "켜기") {
                                    model.controlDevice(device, action: device.activateAction, on: data.server)
                                }
                                Button(device.isOpenClose ? "닫힘" : "끄기") {
                                    model.controlDevice(device, action: device.deactivateAction, on: data.server)
                                }
                                Button("전환") { model.toggleDevice(device, on: data.server) }
                            }
                            .buttonStyle(.bordered)
                            .font(.system(size: 12))
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func automationList(_ data: Dashboard) -> some View {
        if data.automations.isEmpty {
            EmptyStateView(text: "등록된 자동 제어가 없습니다")
        } else {
            ForEach(data.automations) { rule in
                RuleRow(
                    title: rule.name,
                    subtitle: "\(rule.houseName) · \(rule.deviceName)",
                    detail: rule.conditionText,
                    actionLabel: rule.actionLabel,
                    action: rule.action,
                    enabled: rule.enabled,
                    busy: model.isBusy(.automation(rule.id))
                ) { enabled in
                    model.setAutomationEnabled(rule, enabled: enabled, on: data.server)
                }
            }
        }
    }

    @ViewBuilder
    private func scheduleList(_ data: Dashboard) -> some View {
        if data.schedules.isEmpty {
            EmptyStateView(text: "등록된 일정 제어가 없습니다")
        } else {
            ForEach(data.schedules) { schedule in
                let next = Formats.shortStamp(schedule.nextRunAt, zone: model.timeZone)
                RuleRow(
                    title: schedule.name,
                    subtitle: "\(schedule.houseName) · \(schedule.deviceName)",
                    detail: next == "-" ? schedule.scheduleLabel : "\(schedule.scheduleLabel)   다음 \(next)",
                    actionLabel: schedule.actionLabel,
                    action: schedule.action,
                    enabled: schedule.enabled,
                    busy: model.isBusy(.schedule(schedule.id))
                ) { enabled in
                    model.setScheduleEnabled(schedule, enabled: enabled, on: data.server)
                }
            }
        }
    }
}

/// 자동/일정 제어 한 줄(설명 + 사용 스위치).
struct RuleRow: View {
    let title: String
    let subtitle: String
    let detail: String
    let actionLabel: String
    let action: String
    let enabled: Bool
    let busy: Bool
    let onChange: (Bool) -> Void

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(title).font(.system(size: 13, weight: .semibold))
                    Text(actionLabel).font(.system(size: 11, weight: .semibold)).foregroundStyle(Color.action(action))
                }
                Text(subtitle).font(.system(size: 10)).foregroundStyle(Color.farmTextFaint)
                Text(detail).font(.system(size: 12)).foregroundStyle(Color.farmTextDim)
            }
            Spacer(minLength: 0)

            if busy {
                ProgressView()
            } else {
                Toggle("", isOn: Binding(get: { enabled }, set: onChange))
                    .labelsHidden()
                    .tint(Color.farmGreen)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.farmLine, lineWidth: 1))
    }
}
