package kr.smartfarm.service;

/** 요청한 자원이 없을 때 발생한다(HTTP 404). */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
