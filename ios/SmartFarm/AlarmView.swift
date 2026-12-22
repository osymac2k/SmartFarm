import SwiftUI

#if canImport(SmartFarmKit)
import SmartFarmKit
#endif

/// 알람 요약과 공지사항.
@MainActor
struct AlarmView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        DashboardStateView { data in
            ScrollView {
                VStack(spacing: 12) {
                    SectionCard(
                        title: "알람 요약",
                        subtitle: "미확인 \(data.status.unacknowledgedAlarms)건",
                        accessory: AnyView(
                            Button("일괄 확인") { model.acknowledgeAllAlarms(on: data.server) }
                                .font(.system(size: 12))
                                .disabled(data.status.unacknowledgedAlarms == 0 || model.isBusy(.alarms))
                        )
                    ) {
                        if data.alarms.isEmpty {
                            EmptyStateView(text: "발생한 알람이 없습니다")
                        } else {
                            ForEach(data.alarms) { alarm in
                                alarmRow(alarm)
                            }
                        }
                    }

                    SectionCard(title: "공지사항") {
                        if data.notices.isEmpty {
                            EmptyStateView(text: "등록된 공지가 없습니다")
                        } else {
                            ForEach(data.notices) { notice in
                                noticeRow(notice)
                            }
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 16)
            }
        }
    }

    private func alarmRow(_ alarm: Alarm) -> some View {
        HStack(spacing: 10) {
            TagView(text: alarm.levelLabel, color: .alarmLevel(alarm.level))
            VStack(alignment: .leading, spacing: 2) {
                Text(alarmTitle(alarm)).font(.system(size: 13))
                Text(alarm.message).font(.system(size: 10)).foregroundStyle(Color.farmTextFaint)
            }
            Spacer(minLength: 0)
            VStack(alignment: .trailing, spacing: 2) {
                Text(Formats.shortStamp(alarm.occurredAt, zone: model.timeZone))
                    .font(.system(size: 11))
                    .foregroundStyle(Color.farmTextDim)
                if alarm.acknowledged {
                    Text("확인됨").font(.system(size: 10)).foregroundStyle(Color.farmAccent)
                }
            }
        }
        .padding(.vertical, 6)
    }

    private func alarmTitle(_ alarm: Alarm) -> String {
        guard let value = alarm.value else { return alarm.sensorName }
        return alarm.sensorName + String(format: " %.1f%@", value, alarm.unit)
    }

    private func noticeRow(_ notice: Notice) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 8) {
                TagView(text: notice.category, color: notice.category == "안내" ? .farmAccent : .farmBlue)
                Text(notice.title).font(.system(size: 13))
                Spacer(minLength: 0)
                Text(Formats.day(notice.publishedAt, zone: model.timeZone))
                    .font(.system(size: 10))
                    .foregroundStyle(Color.farmTextFaint)
            }
            if let body = notice.body, !body.isEmpty {
                Text(body).font(.system(size: 11)).foregroundStyle(Color.farmTextDim)
            }
        }
        .padding(.vertical, 4)
    }
}
