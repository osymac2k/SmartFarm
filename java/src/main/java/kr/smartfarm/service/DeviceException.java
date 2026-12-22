package kr.smartfarm.service;

/** 장비에 명령을 전달하지 못했을 때 발생한다. 상태는 그대로이고, 엔진은 다음 주기에 다시 시도한다. */
public class DeviceException extends ControlException {

    public DeviceException(String message, Throwable cause) {
        super(message);
        initCause(cause);
    }
}
