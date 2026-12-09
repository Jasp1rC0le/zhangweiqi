package com.campusai.dto;

import com.campusai.message.entity.AiMessage;
import com.campusai.message.entity.AiMessageFeedback;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@AllArgsConstructor
public class MessageResponse {

    private Long id;
    private Long conversationId;
    private String role;
    private String content;
    private Integer tokenCount;
    private LocalDateTime createdAt;

    private List<KnowledgeSourceResponse> sources;
    private List<WebSourceResponse> webSources;
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    private boolean sourcesOnly;
    private Boolean helpful;
    private String feedbackReason;

    public static MessageResponse from(
            AiMessage message) {

        return from(message, List.of(), null);
    }

    public static MessageResponse from(
            AiMessage message,
            List<KnowledgeSourceResponse> sources) {

        return from(message, sources, null);
    }

    public static MessageResponse from(
            AiMessage message,
            List<KnowledgeSourceResponse> sources,
            AiMessageFeedback feedback) {

        var snapshot = WebSourceResponse.readReplySnapshot(
                "assistant".equals(message.getRole()) ? message.getWebSourcesJson() : null);
        return new MessageResponse(
                message.getId(),
                message.getConversationId(),
                message.getRole(),
                message.getContent(),
                message.getTokenCount(),
                message.getCreatedAt(),
                sources,
                snapshot.sources(),
                snapshot.sourcesOnly(),
                feedback == null ? null : feedback.getHelpful(),
                feedback == null ? null : feedback.getReason()
        );
    }
}
