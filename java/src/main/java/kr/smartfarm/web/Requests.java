package kr.smartfarm.web;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.LogicOp;
import kr.smartfarm.domain.Operator;
import kr.smartfarm.domain.ScheduleType;

/** API 요청 스키마. */
public final class Requests {

    private Requests() {
    }

    public record ControlRequest(
            @NotNull ControlAction action, @JsonDeserialize(using = ExplicitNullRejector.class) Boolean force) {

        public boolean forceOrDefault() {
            return force != null && force;
        }
    }

    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    public record ConditionRequest(
            @Min(1) long sensorId,
            @NotNull Operator operator,
            Double valueNum,
            String valueText,
            @JsonDeserialize(using = ExplicitNullRejector.class) Integer seq) {

        public ConditionRequest {
            valueText = valueText == null || valueText.isBlank() ? null : valueText.strip(); // 빈 값은 '지정 안 함'
        }
    }

    public record AutomationRequest(
            @Min(1) long houseId,
            @Min(1) long deviceId,
            @NotNull @Size(min = 1, max = 60) String name,
            @NotNull ControlAction action,
            @JsonDeserialize(using = ExplicitNullRejector.class) LogicOp logicOp,
            @JsonDeserialize(using = ExplicitNullRejector.class) @Min(0) @Max(86_400) Integer cooldownSec,
            @JsonDeserialize(using = ExplicitNullRejector.class) Boolean enabled,
            @JsonDeserialize(using = ExplicitNullRejector.class) Integer sortOrder,
            @NotEmpty List<@NotNull @Valid ConditionRequest> conditions) {

        public LogicOp logicOpOrDefault() {
            return logicOp == null ? LogicOp.AND : logicOp;
        }

        public int cooldownOrDefault() {
            return cooldownSec == null ? 60 : cooldownSec;
        }

        public boolean enabledOrDefault() {
            return enabled == null || enabled;
        }

        public int sortOrderOrDefault() {
            return sortOrder == null ? 0 : sortOrder;
        }
    }

    public record ScheduleRequest(
            @Min(1) long houseId,
            @Min(1) long deviceId,
            @NotNull @Size(min = 1, max = 60) String name,
            @NotNull ControlAction action,
            @NotNull @Pattern(regexp = "^([01]\\d|2[0-3]):[0-5]\\d$", message = "HH:MM 형식이어야 합니다.")
                    String runTime,
            @JsonDeserialize(using = ExplicitNullRejector.class) ScheduleType scheduleType,
            @Pattern(regexp = "^[0-6](,[0-6])*$", message = "0~6 을 쉼표로 구분해 입력합니다.")
                    String daysOfWeek,
            @Pattern(regexp = "^20\\d{2}-\\d{2}-\\d{2}$", message = "2000~2099년의 YYYY-MM-DD 형식이어야 합니다.")
                    String runDate,
            @Min(1) @Max(1440) Integer durationMin,
            @JsonDeserialize(using = ExplicitNullRejector.class) Boolean enabled,
            @JsonDeserialize(using = ExplicitNullRejector.class) Integer sortOrder) {

        public ScheduleType typeOrDefault() {
            return scheduleType == null ? ScheduleType.DAILY : scheduleType;
        }

        public boolean enabledOrDefault() {
            return enabled == null || enabled;
        }

        public int sortOrderOrDefault() {
            return sortOrder == null ? 0 : sortOrder;
        }
    }

    public record LoginRequest(@NotNull String username, @NotNull String password) {
    }

    public record NoticeRequest(
            @JsonDeserialize(using = ExplicitNullRejector.class)
                    @Pattern(regexp = "공지|안내|점검", message = "공지, 안내, 점검 중 하나여야 합니다.")
                    String category,
            @NotNull @Size(min = 1, max = 120) String title,
            String body,
            @JsonDeserialize(using = ExplicitNullRejector.class) Boolean isPinned) {

        public String categoryOrDefault() {
            return category == null ? "공지" : category;
        }

        public boolean pinnedOrDefault() {
            return isPinned != null && isPinned;
        }
    }
}
