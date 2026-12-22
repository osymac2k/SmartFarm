import Charts
import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 센서 데이터 차트.
struct ChartView: View {
    @Environment(AppModel.self) private var model

    @State private var selectedSensorID: Int?
    @State private var range: String = "24h"
    @State private var readings: Readings?
    @State private var errorText: String?
    @State private var isLoading = false

    private static let ranges: [(key: String, label: String)] = [
        ("6h", "6시간"), ("12h", "12시간"), ("24h", "24시간"), ("7d", "7일"),
    ]

    private var sensors: [Sensor] { model.dashboard?.sensors.all ?? [] }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                SectionCard(title: "센서 선택") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(sensors) { sensor in
                                Button {
                                    selectedSensorID = sensor.sensorId
                                } label: {
                                    Text(sensor.qualifiedName)
                                        .font(.system(size: 12))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 7)
                                        .background(
                                            selectedSensorID == sensor.sensorId
                                                ? Color.farmBlue.opacity(0.20) : Color.farmElevated,
                                            in: RoundedRectangle(cornerRadius: 8)
                                        )
                                        .foregroundStyle(
                                            selectedSensorID == sensor.sensorId ? Color.farmBlue : Color.farmTextDim
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }

                SectionCard(title: "조회 구간") {
                    Picker("", selection: $range) {
                        ForEach(Self.ranges, id: \.key) { item in
                            Text(item.label).tag(item.key)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                SectionCard(
                    title: readings?.sensor.name ?? "센서 데이터",
                    subtitle: readings?.sensor.unit
                ) {
                    chartBody
                }
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 16)
        }
        .task(id: ChartRequest(sensorID: selectedSensorID, range: range)) {
            await load()
        }
        .onChange(of: sensors.map(\.sensorId)) { _, ids in
            if selectedSensorID == nil { selectedSensorID = ids.first }
        }
        .onAppear {
            if selectedSensorID == nil { selectedSensorID = sensors.first?.sensorId }
        }
    }

    @ViewBuilder
    private var chartBody: some View {
        if let errorText {
            WarningBanner(message: errorText, isError: true)
        } else if isLoading && readings == nil {
            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 32)
        } else if let readings, readings.points.count >= 2 {
            let points = readings.points.compactMap { point -> (date: Date, value: Double)? in
                guard let value = point.value, let date = Formats.date(from: point.measuredAt) else { return nil }
                return (date, value)
            }
            let color = Color.sensor(readings.sensor.sensorType)

            Chart {
                ForEach(points, id: \.date) { point in
                    AreaMark(x: .value("시각", point.date), y: .value("값", point.value))
                        .foregroundStyle(
                            .linearGradient(
                                colors: [color.opacity(0.35), color.opacity(0.02)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                    LineMark(x: .value("시각", point.date), y: .value("값", point.value))
                        .foregroundStyle(color)
                        .interpolationMethod(.monotone)
                }
            }
            .chartYScale(domain: .automatic(includesZero: false))
            .frame(height: 220)

            HStack {
                statText("평균", readings.stats.avgValue, readings.sensor.unit)
                Spacer()
                statText("최저", readings.stats.minValue, readings.sensor.unit)
                Spacer()
                statText("최고", readings.stats.maxValue, readings.sensor.unit)
                Spacer()
                statText("표본", readings.stats.samples, "건")
            }
        } else {
            EmptyStateView(text: "표시할 데이터가 없습니다")
        }
    }

    private func statText(_ label: String, _ value: (some CustomStringConvertible)?, _ unit: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.system(size: 10)).foregroundStyle(Color.farmTextFaint)
            Text(value.map { "\($0)\(unit)" } ?? "-")
                .font(.system(size: 13))
                .foregroundStyle(Color.farmTextDim)
        }
    }

    private func load() async {
        guard let sensorID = selectedSensorID else { return }
        isLoading = true
        errorText = nil
        do {
            readings = try await model.readings(sensorID: sensorID, range: range)
        } catch is CancellationError {
            return  // 센서·구간을 바꿔 새 조회가 시작됐다.
        } catch {
            errorText = (error as? APIError)?.message ?? error.localizedDescription
        }
        isLoading = false
    }
}

/// `.task(id:)` 용 요청 키.
private struct ChartRequest: Equatable {
    let sensorID: Int?
    let range: String
}
