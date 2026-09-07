package kr.smartfarm.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

    public record ControlRequest(@NotNull ControlAction action, String actor, boolean force) {
    }

    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    public record ConditionRequest(
            @Min(1) long sensorId,
            @NotNull Operator operator,
            Double valueNum,
            String valueText,
            Integer seq) {
    }

    public record AutomationRequest(
            @Min(1) long houseId,
            @Min(1) long deviceId,
            @NotBlank @Size(max = 60) String name,
            @NotNull ControlAction action,
            LogicOp logicOp,
            @Min(0) @Max(86_400) Integer cooldownSec,
            Boolean enabled,
            Integer sortOrder,
            @NotEmpty @Valid List<ConditionRequest> conditions) {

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
            @NotBlank @Size(max = 60) String name,
            @NotNull ControlAction action,
            @NotNull @Pattern(regexp = "^([01]\\d|2[0-3]):[0-5]\\d$", message = "run_time 은 HH:MM 형식이어야 합니다.")
                    String runTime,
            ScheduleType scheduleType,
            @Pattern(regexp = "^[0-6](,[0-6])*$", message = "days_of_week 는 0~6 을 쉼표로 구분해 입력합니다.")
                    String daysOfWeek,
            @Pattern(regexp = "^\\d{4}-\\d{2}-\\d{2}$", message = "run_date 는 YYYY-MM-DD 형식이어야 합니다.")
                    String runDate,
            @Min(1) @Max(1440) Integer durationMin,
            Boolean enabled,
            Integer sortOrder) {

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

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record NoticeRequest(
            String category, @NotBlank @Size(max = 120) String title, String body, Boolean isPinned) {

        public String categoryOrDefault() {
            return category == null || category.isBlank() ? "공지" : category;
        }

        public boolean pinnedOrDefault() {
            return isPinned != null && isPinned;
        }
    }
}
