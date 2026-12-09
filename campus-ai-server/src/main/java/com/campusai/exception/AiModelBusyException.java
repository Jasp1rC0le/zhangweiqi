package com.campusai.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A model call could not acquire a local execution slot. */
public final class AiModelBusyException extends ResponseStatusException {
    public AiModelBusyException() {
        super(HttpStatus.TOO_MANY_REQUESTS, "当前请求较多，请稍后重试");
    }
}
