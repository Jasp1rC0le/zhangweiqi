package com.campusai.ai.client;

import com.campusai.exception.AiModelException;
import tools.jackson.databind.JsonNode;

/** Completion and error frames shared by the streaming chat providers. */
public final class ChatCompletionStream {
    private ChatCompletionStream() {}

    public static boolean finishesAnswer(JsonNode chunk) {
        if (chunk.hasNonNull("error")) throw interrupted();
        String reason = chunk.path("choices").path(0).path("finish_reason").asText("");
        return switch (reason) {
            case "stop", "length", "tool_calls", "function_call" -> true;
            case "" -> false;
            default -> throw interrupted();
        };
    }

    public static AiModelException interrupted() {
        return new AiModelException("模型流式回答提前中断");
    }
}
