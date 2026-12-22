import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 대시보드 - 기상, 빠른 제어, 센서 현황, 금일/주요 요약, 제어 로그.
@MainActor
struct DashboardView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        DashboardStateView { data in
            ScrollView {
                VStack(spacing: 12) {
                    if !data.status.staleSensors.isEmpty {
                        WarningBanner(
                            message: "값이 들어오지 않는 센서: " + data.status.staleSensors.joined(separator: ", ")
                        )
                    }
                    weatherCard(data)
                    quickControlCard(data)
                    externalSensorCard(data)
                    ForEach(data.sensors.houseGroups) { house in
                        SectionCard(
                            title: "내부 센서",
                            subtitle: house.crop.map { "\(house.houseName) · \($0)" } ?? house.houseName
                        ) {
                            SensorStrip(sensors: house.sensors)
                        }
                    }
                    todayCard(data)
                    summaryCard(data)
                    logCard(data)
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 16)
            }
        }
    }

    // MARK: - 섹션

    private func weatherCard(_ data: Dashboard) -> some View {
        let current = data.weather.current
        return SectionCard(
            title: "현재 기상 정보",
            subtitle: Formats.hourMinute(current?.observedAt, zone: model.timeZone) + " 기준"
        ) {
            HStack(spacing: 14) {
                Image(systemName: Symbols.weather(current?.condition))
                    .font(.system(size: 38))
                    .foregroundStyle(Color.farmAmber)
                VStack(alignment: .leading, spacing: 2) {
                    Text(current?.temperature.map { "\(Int($0))°C" } ?? "--°C")
                        .font(.system(size: 32, weight: .bold))
                    Text(current?.condition ?? "-")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.farmTextDim)
                }
                Spacer()
            }

            HStack(spacing: 8) {
                weatherMetric("drop.fill", "습도", current?.humidity.map { "\(Int($0))%" } ?? "-")
                weatherMetric("cloud.rain.fill", "강수", current?.precipitation ?? "-")
            }
            HStack(spacing: 8) {
                weatherMetric("wind", "풍속", current?.windSpeed.map { "\($0)m/s" } ?? "-")
                weatherMetric("location.north.fill", "풍향", current?.windDir ?? "-")
            }

            if !data.weather.forecast.isEmpty {
                HStack(spacing: 8) {
                    ForEach(data.weather.forecast) { day in
                        VStack(spacing: 4) {
                            Text(day.dayLabel ?? day.forecastDate)
                                .font(.system(size: 10))
                                .foregroundStyle(Color.farmTextFaint)
                            Image(systemName: Symbols.weather(day.condition))
                                .font(.system(size: 14))
                                .foregroundStyle(Color.farmTextDim)
                            Text("\(day.tempMin.map { "\($0)°" } ?? "-") / \(day.tempMax.map { "\($0)°" } ?? "-")")
                                .font(.system(size: 11, weight: .semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 8))
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.farmLine, lineWidth: 1))
                    }
                }
            }
        }
    }

    private func weatherMetric(_ symbol: String, _ label: String, _ value: String) -> some View {
        HStack(spacing: 9) {
            Image(systemName: symbol)
                .font(.system(size: 15))
                .foregroundStyle(Color.farmBlue)
            VStack(alignment: .leading, spacing: 1) {
                Text(label).font(.system(size: 10)).foregroundStyle(Color.farmTextFaint)
                Text(value).font(.system(size: 13, weight: .semibold))
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 9)
        .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 8))
        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.farmLine, lineWidth: 1))
    }

    private func quickControlCard(_ data: Dashboard) -> some View {
        SectionCard(title: "빠른 제어", subtitle: "탭하면 상태가 전환됩니다") {
            if data.quickControls.isEmpty {
                EmptyStateView(text: "빠른 제어 장비가 없습니다")
            } else {
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
                    ForEach(data.quickControls) { device in
                        QuickControlTile(device: device, busy: model.isBusy(.device(device.id))) {
                            model.toggleDevice(device, on: data.server)
                        }
                    }
                }
            }
        }
    }

    private func externalSensorCard(_ data: Dashboard) -> some View {
        SectionCard(title: "외부 센서") {
            if data.sensors.external.isEmpty {
                EmptyStateView(text: "외부 센서가 없습니다")
            } else {
                SensorStrip(sensors: data.sensors.external)
            }
        }
    }

    private func todayCard(_ data: Dashboard) -> some View {
        let today = data.today
        return SectionCard(title: "금일 요약") {
            HStack(spacing: 10) {
                MetricTile(
                    label: "평균 기온",
                    value: "\(today.avgTemperature.map { "\($0)°C" } ?? "-") \(Formats.trendSymbol(today.temperatureTrend))",
                    valueColor: .farmRed
                )
                MetricTile(
                    label: "평균 습도",
                    value: "\(today.avgHumidity.map { "\($0)%" } ?? "-") \(Formats.trendSymbol(today.humidityTrend))",
                    valueColor: .farmAccent
                )
            }
            HStack(spacing: 10) {
                MetricTile(label: "총 강수량", value: today.precipitationLabel, valueColor: .farmBlue)
                MetricTile(label: "일사량", value: today.solarLabel, valueColor: .farmBlue)
            }
        }
    }

    private func summaryCard(_ data: Dashboard) -> some View {
        SectionCard(title: "주요 요약") {
            HStack(spacing: 10) {
                MetricTile(label: "온실", value: "\(data.summary.houses)", valueColor: .farmAccent)
                MetricTile(label: "센서", value: "\(data.summary.sensors)", valueColor: .farmBlue)
            }
            HStack(spacing: 10) {
                MetricTile(label: "자동제어", value: "\(data.summary.automations)", valueColor: .farmAmber)
                MetricTile(label: "일정제어", value: "\(data.summary.schedules)", valueColor: .farmPurple)
            }
        }
    }

    private func logCard(_ data: Dashboard) -> some View {
        let logs = data.logs.filter { $0.result != "skipped" }.prefix(5)
        return SectionCard(title: "제어 로그", subtitle: "오늘 최근 5건") {
            if logs.isEmpty {
                EmptyStateView(text: "오늘 제어 이력 없음")
            } else {
                ForEach(Array(logs)) { log in
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 8) {
                            Text(Formats.hourMinute(log.createdAt, zone: model.timeZone))
                                .font(.system(size: 11))
                                .foregroundStyle(Color.farmTextFaint)
                            TagView(text: log.sourceLabel, color: .source(log.source))
                            Text("\(log.deviceName) · \(log.actionLabel)")
                                .font(.system(size: 12))
                                .foregroundStyle(log.isFailed ? Color.farmTextDim : Color.action(log.action))
                            if log.isFailed {
                                TagView(text: "실행 안 됨", color: .farmAmber)
                            }
                            Spacer(minLength: 0)
                        }
                        if log.isFailed, let message = log.message {
                            Text(message).font(.system(size: 10)).foregroundStyle(Color.farmTextFaint)
                        }
                    }
                }
            }
        }
    }
}

/// 빠른 제어 타일.
struct QuickControlTile: View {
    let device: Device
    let busy: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            VStack(spacing: 6) {
                if busy {
                    ProgressView().frame(height: 22)
                } else {
                    Image(systemName: Symbols.device(device.deviceType))
                        .font(.system(size: 20))
                        .foregroundStyle(device.active ? Color.farmRed : Color.farmTextDim)
                        .frame(height: 22)
                }
                Text(device.name).font(.system(size: 13, weight: .semibold)).foregroundStyle(Color.farmText)
                Text(device.stateLabel)
                    .font(.system(size: 11))
                    .foregroundStyle(device.active ? Color.farmRed : Color.farmTextFaint)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(
                (device.active ? Color.farmRed.opacity(0.07) : Color.farmElevated),
                in: RoundedRectangle(cornerRadius: 10)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 10)
                    .stroke(device.active ? Color.farmRed.opacity(0.55) : Color.farmLine, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
        .disabled(busy)
    }
}
