package com.campusai.ai.usage;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class AiQuotaExceededException extends ResponseStatusException {
    public enum Scope { ACCOUNT_DAY, SITE_DAY, SITE_MONTH }

    private final Scope scope;

    public AiQuotaExceededException(Scope scope) {
        super(HttpStatus.TOO_MANY_REQUESTS, switch (scope) {
            case ACCOUNT_DAY -> "今天的AI Token额度不足，明天00:00（北京时间）恢复";
            case SITE_DAY -> "今日免费 AI 预算已用完，北京时间明日恢复，项目与资料工具仍可使用";
            case SITE_MONTH -> "本月免费 AI 预算已用完，项目与资料工具仍可使用";
        });
        this.scope = scope;
    }

    public Scope scope() {
        return scope;
    }
}
