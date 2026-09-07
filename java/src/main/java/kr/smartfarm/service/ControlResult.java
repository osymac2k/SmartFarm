package kr.smartfarm.service;

import kr.smartfarm.domain.ControlAction;
import kr.smartfarm.domain.DeviceState;

/** 제어 실행 결과. */
public record ControlResult(
        long deviceId,
        String deviceName,
        ControlAction action,
        String actionLabel,
        DeviceState prevState,
        String prevStateLabel,
        DeviceState nextState,
        String nextStateLabel,
        boolean changed,
        String result,
        String message,
        Long logId) {

    public static ControlResult of(
            long deviceId,
            String deviceName,
            ControlAction action,
            DeviceState prevState,
            DeviceState nextState,
            boolean changed,
            String result,
            String message,
            Long logId) {
        return new ControlResult(
                deviceId,
                deviceName,
                action,
                action.label(),
                prevState,
                prevState.label(),
                nextState,
                nextState.label(),
                changed,
                result,
                message,
                logId);
    }
}
