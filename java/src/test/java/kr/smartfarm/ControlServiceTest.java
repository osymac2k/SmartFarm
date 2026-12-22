package kr.smartfarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.ControlKind;
import kr.smartfarm.domain.ControlSource;
import kr.smartfarm.domain.DeviceState;
import kr.smartfarm.repository.ControlLogRepository;
import kr.smartfarm.repository.DeviceRepository;
import kr.smartfarm.service.ControlException;
import kr.smartfarm.service.ControlResult;
import kr.smartfarm.service.ControlService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@DisplayName("장비 제어 서비스")
class ControlServiceTest extends AbstractIntegrationTest {

    @Autowired
    ControlService control;

    @Autowired
    DeviceRepository devices;

    @Autowired
    ControlLogRepository logs;

    @Test
    @DisplayName("제어하면 상태가 바뀌고 이력이 남는다")
    void executeUpdatesStateAndLogs() {
        ControlResult result = control.execute(1, ControlAction.OPEN, ControlSource.MANUAL, "tester");

        assertThat(result.changed()).isTrue();
        assertThat(result.nextState()).isEqualTo(DeviceState.OPEN);
        assertThat(devices.findById(1).orElseThrow().state()).isEqualTo(DeviceState.OPEN);

        var log = logs.findRecent(1, 1, null, null).get(0);
        assertThat(log.action()).isEqualTo(ControlAction.OPEN);
        assertThat(log.source()).isEqualTo(ControlSource.MANUAL);
        assertThat(log.result()).isEqualTo("success");
    }

    @Test
    @DisplayName("같은 상태로 다시 제어하면 건너뛴다")
    void repeatedActionIsSkipped() {
        control.execute(1, ControlAction.OPEN, ControlSource.MANUAL, null);
        ControlResult result = control.execute(1, ControlAction.OPEN, ControlSource.MANUAL, null);

        assertThat(result.changed()).isFalse();
        assertThat(result.result()).isEqualTo("skipped");
    }

    @Test
    @DisplayName("force 면 같은 상태여도 다시 실행한다")
    void forceReissuesAction() {
        control.execute(1, ControlAction.OPEN, ControlSource.MANUAL, null);
        ControlResult result = control.execute(1, ControlAction.OPEN, ControlSource.MANUAL, null, null, true, null, null);

        assertThat(result.changed()).isTrue();
        assertThat(result.result()).isEqualTo("success");
    }

    @Test
    @DisplayName("장비 제어 방식과 맞지 않는 동작은 거부한다")
    void controlKindIsEnforced() {
        assertThatThrownBy(() -> control.execute(1, ControlAction.ON, ControlSource.MANUAL, null))
                .isInstanceOf(ControlException.class)
                .hasMessageContaining("열림/닫힘");

        assertThatThrownBy(() -> control.execute(5, ControlAction.OPEN, ControlSource.MANUAL, null))
                .isInstanceOf(ControlException.class)
                .hasMessageContaining("켜짐/꺼짐");
    }

    @Test
    @DisplayName("없는 장비는 오류")
    void unknownDeviceFails() {
        assertThatThrownBy(() -> control.execute(9999, ControlAction.OPEN, ControlSource.MANUAL, null))
                .isInstanceOf(ControlException.class);
    }

    @Test
    @DisplayName("토글은 현재 상태의 반대로 전환한다")
    void toggleSwitchesState() {
        ControlResult first = control.toggle(4, null);
        ControlResult second = control.toggle(4, null);

        assertThat(first.nextState()).isEqualTo(DeviceState.OPEN);
        assertThat(second.nextState()).isEqualTo(DeviceState.CLOSED);
    }

    @ParameterizedTest(name = "{0} + {1} -> {2}")
    @CsvSource({
        "OPEN,OPENCLOSE,OPEN",
        "CLOSE,OPENCLOSE,CLOSED",
        "STOP,OPENCLOSE,CLOSED",
        "ON,ONOFF,ON",
        "OFF,ONOFF,OFF",
        "STOP,ONOFF,OFF"
    })
    @DisplayName("제어 동작이 장비 상태로 변환된다")
    void resolveState(ControlAction action, ControlKind kind, DeviceState expected) {
        assertThat(action.resolveState(kind)).isEqualTo(expected);
    }
}
