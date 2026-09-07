import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 카드 한 장(제목 + 내용).
struct SectionCard<Content: View>: View {
    let title: String
    var subtitle: String?
    var accessory: AnyView?
    @ViewBuilder var content: () -> Content

    init(
        title: String,
        subtitle: String? = nil,
        accessory: AnyView? = nil,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.title = title
        self.subtitle = subtitle
        self.accessory = accessory
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(title).font(.system(size: 15, weight: .bold))
                if let subtitle {
                    Text(subtitle).font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
                }
                Spacer()
                accessory
            }
            content()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.farmCard, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color.farmLine, lineWidth: 1))
    }
}

/// 상태 배지(정상/수신지연 등).
struct StatusPill: View {
    let label: String
    let color: Color

    var body: some View {
        HStack(spacing: 5) {
            Circle().fill(color).frame(width: 6, height: 6)
            Text(label).font(.system(size: 11, weight: .semibold)).foregroundStyle(color)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(color.opacity(0.14), in: Capsule())
        .overlay(Capsule().stroke(color.opacity(0.4), lineWidth: 1))
    }
}

/// 작은 태그(공지 분류, 알람 등급, 제어 주체).
struct TagView: View {
    let text: String
    let color: Color

    var body: some View {
        Text(text)
            .font(.system(size: 10, weight: .semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.14), in: RoundedRectangle(cornerRadius: 5))
    }
}

/// 센서 타일.
struct SensorTile: View {
    let sensor: Sensor

    var body: some View {
        VStack(spacing: 4) {
            Image(systemName: Symbols.sensor(sensor.sensorType))
                .font(.system(size: 17))
                .foregroundStyle(Color.sensor(sensor.sensorType))
            Text(sensor.name)
                .font(.system(size: 11))
                .foregroundStyle(Color.farmTextFaint)
            Text(Formats.sensorValue(display: sensor.display, value: sensor.value, unit: sensor.unit))
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(Color.sensor(sensor.sensorType))
        }
        .frame(width: 104)
        .padding(.vertical, 12)
        .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.farmLine, lineWidth: 1))
    }
}

/// 가로 스크롤 센서 목록.
struct SensorStrip: View {
    let sensors: [Sensor]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(sensors) { sensor in
                    SensorTile(sensor: sensor)
                }
            }
        }
    }
}

struct EmptyStateView: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 12))
            .foregroundStyle(Color.farmTextFaint)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 24)
    }
}

/// 조회 실패/지연 안내 줄.
struct WarningBanner: View {
    let message: String
    var isError: Bool = false

    private var color: Color { isError ? .farmRed : .farmAmber }

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 13))
                .foregroundStyle(color)
            Text(message)
                .font(.system(size: 12))
                .foregroundStyle(Color.farmTextDim)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(color.opacity(0.10), in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(0.35), lineWidth: 1))
    }
}

/// 라벨 + 값 타일(금일 요약, 주요 요약).
struct MetricTile: View {
    let label: String
    let value: String
    var valueColor: Color = .farmText

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.system(size: 11)).foregroundStyle(Color.farmTextFaint)
            Text(value).font(.system(size: 15, weight: .bold)).foregroundStyle(valueColor)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 12)
        .padding(.vertical, 11)
        .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.farmLine, lineWidth: 1))
    }
}

/// 화면 아래에 잠깐 뜨는 안내 메시지.
struct ToastView: View {
    let message: String

    var body: some View {
        Text(message)
            .font(.system(size: 13))
            .foregroundStyle(Color.farmText)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(Color.farmElevated, in: RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).stroke(Color.farmLine, lineWidth: 1))
            .shadow(radius: 12)
            .padding(.bottom, 12)
    }
}
