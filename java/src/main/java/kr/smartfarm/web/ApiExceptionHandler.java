package kr.smartfarm.web;

import com.fasterxml.jackson.databind.JsonMappingException;
import java.util.Map;
import java.util.stream.Collectors;
import kr.smartfarm.service.ControlException;
import kr.smartfarm.service.NotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 오류 응답을 {@code {"detail": "..."}} 형태로 통일한다. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ControlException.class)
    public ResponseEntity<Map<String, String>> handleControl(ControlException exception) {
        return detail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(NotFoundException exception) {
        return detail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException exception) {
        return detail(exception.getStatusCode(), exception.getReason());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> "%s: %s".formatted(snakeCase(error.getField()), error.getDefaultMessage()))
                .findFirst()
                .orElse("요청 값이 올바르지 않습니다.");
        return detail(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, String>> handleParameterValidation(HandlerMethodValidationException exception) {
        ParameterValidationResult result = exception.getParameterValidationResults().get(0);
        return detail(
                HttpStatus.BAD_REQUEST,
                "%s: %s".formatted(
                        result.getMethodParameter().getParameterName(),
                        result.getResolvableErrors().get(0).getDefaultMessage()));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return detail(HttpStatus.BAD_REQUEST, snakeCase(exception.getName()) + ": 값의 형식이 올바르지 않습니다.");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleUnreadable(HttpMessageNotReadableException exception) {
        // 열거형 변환 실패(지원하지 않는 동작 등)는 원인에 설명이 있다
        if (exception.getMostSpecificCause() instanceof IllegalArgumentException cause) {
            return detail(HttpStatus.BAD_REQUEST, cause.getMessage());
        }
        if (exception.getCause() instanceof JsonMappingException cause && !cause.getPath().isEmpty()) {
            String field = cause.getPath().stream()
                    .map(part -> part.getFieldName() != null ? part.getFieldName() : String.valueOf(part.getIndex()))
                    .collect(Collectors.joining("."));
            return detail(HttpStatus.BAD_REQUEST, field + ": 값의 형식이 올바르지 않습니다.");
        }
        return detail(HttpStatus.BAD_REQUEST, "요청 본문이 올바른 JSON 이 아닙니다.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, String>> handleMediaType(HttpMediaTypeNotSupportedException exception) {
        return detail(HttpStatus.BAD_REQUEST, "요청 본문은 JSON(application/json)이어야 합니다.");
    }

    /** 없는 경로와 허용하지 않는 메서드. */
    @ExceptionHandler({NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<Map<String, String>> handleUnmapped(Exception exception) {
        ErrorResponse error = (ErrorResponse) exception;
        HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
        return ResponseEntity.status(status)
                .headers(error.getHeaders())
                .body(Map.of("detail", status.getReasonPhrase()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException exception) {
        return detail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    private static ResponseEntity<Map<String, String>> detail(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).body(Map.of("detail", message == null ? status.toString() : message));
    }

    /** 요청 JSON 에 쓰는 이름으로 바꾼다. 예) conditions[0].sensorId → conditions[0].sensor_id */
    private static String snakeCase(String name) {
        return name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase();
    }
}
