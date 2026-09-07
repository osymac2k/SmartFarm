package kr.smartfarm.service;

/** 제어 요청이 유효하지 않을 때 발생한다(HTTP 400). */
public class ControlException extends RuntimeException {

    public ControlException(String message) {
        super(message);
    }
}
