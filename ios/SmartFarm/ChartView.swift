import Charts
import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 센서 데이터 차트. 고른 센서와 조회 결과는 서버가 바뀔 때 함께 지워야 해서 AppModel 에 둔다.
@MainActor
struct ChartView: View {
    @Environment(AppModel.self) private var model

    private static let ranges: [(key: String, label: String)] = [
        ("6h", "6시간"), ("12h", "12시간"), ("24h", "24시간"), ("7d", "7일"),
    ]

    private var range: Binding<String> {
        Binding(
            get: { model.chartRequest.range },
            set: { model.selectChart(sensorID: model.chartRequest.sensorID, range: $0) }
        )
    }

    var body: some View {
        DashboardStateView { data in
            ScrollView {
                VStack(spacing: 12) {
                    SectionCard(title: "센서 선택") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(data.sensors.all) { sensor in
                                    sensorButton(sensor)
                                }
                            }
                        }
                    }

                    SectionCard(title: "조회 구간") {
                        Picker("", selection: range) {
                            ForEach(Self.ranges, id: \.key) { item in
                                Text(item.label).tag(item.key)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    SectionCard(
                        title: model.readings?.sensor.name ?? "센서 데이터",
                        subtitle: model.readings?.sensor.unit
                    ) {
                        chartBody
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 16)
            }
            .onAppear { model.isChartVisible = true }
            .onDisappear { model.isChartVisible = false }
            .task(id: model.chartRequest) {
                await model.loadChart()
            }
        }
    }

    private func sensorButton(_ sensor: Sensor) -> some View {
        let selected = model.chartRequest.sensorID == sensor.sensorId
        return Button {
            model.selectChart(sensorID: sensor.sensorId, range: model.chartRequest.range)
        } label: {
            Text(sensor.qualifiedName)
                .font(.system(size: 12))
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .background(
                    selected ? Color.farmBlue.opacity(0.20) : Color.farmElevated,
                    in: RoundedRectangle(cornerRadius: 8)
                )
                .foregroundStyle(selected ? Color.farmBlue : Color.farmTextDim)
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var chartBody: some View {
        if let error = model.chartError {
            WarningBanner(message: error, isError: true)
        }
        if let readings = model.readings, readings.points.count >= 2 {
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
        } else if model.readings != nil || model.chartRequest.sensorID == nil {
            EmptyStateView(text: "표시할 데이터가 없습니다")
        } else if model.chartError == nil {
            ProgressView().frame(maxWidth: .infinity).padding(.vertical, 32)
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
}
