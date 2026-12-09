package com.campusai.controller;

import com.campusai.dto.ChatReplyReceipt;
import com.campusai.dto.ChatResponse;
import com.campusai.dto.CreateMessageRequest;
import com.campusai.dto.MessageResponse;
import com.campusai.dto.MessageFeedbackRequest;
import com.campusai.service.AiMessageService;
import com.campusai.ai.client.ChatStreamingSupport;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;

@RestController
@RequestMapping(
        "/api/conversations/{conversationId}/messages"
)
public class AiMessageController {

    private final AiMessageService messageService;
    private final ChatStreamingSupport streams;

    public AiMessageController(
            AiMessageService messageService,
            ChatStreamingSupport streams) {

        this.messageService = messageService;
        this.streams = streams;
    }

    @PostMapping
    public ResponseEntity<ChatResponse> chat(
            @RequestAttribute("currentUserId")
            Long currentUserId,

            @PathVariable
            Long conversationId,

            @Valid
            @RequestBody
            CreateMessageRequest request) {

        ChatResponse response =
                messageService.chat(
                        currentUserId,
                        conversationId,
                        request
                );

        if (response == null) {
            return ResponseEntity
                    .notFound()
                    .build();
        }

        return ResponseEntity.ok(response);
    }

    @PostMapping(
            path = "/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public ResponseEntity<StreamingResponseBody> streamChat(
            @RequestAttribute("currentUserId") Long currentUserId,
            @PathVariable Long conversationId,
            @Valid @RequestBody CreateMessageRequest request,
            @RequestAttribute("currentSessionId") String session,
            @RequestAttribute("currentUserRole") String role,
            HttpServletResponse response) {
        return streams.streamResponse(response, currentUserId, session, role,
                delta -> messageService.streamChat(currentUserId,conversationId,request,delta));
    }

    @GetMapping
    public ResponseEntity<List<MessageResponse>>
    findAll(
            @RequestAttribute("currentUserId")
            Long currentUserId,

            @PathVariable
            Long conversationId) {

        List<MessageResponse> messages =
                messageService
                        .findAllByConversationId(
                                currentUserId,
                                conversationId
                        );

        if (messages == null) {
            return ResponseEntity
                    .notFound()
                    .build();
        }

        return ResponseEntity.ok(messages);
    }

    @GetMapping("/receipts/{requestId}")
    public ResponseEntity<ChatReplyReceipt> findReceipt(
            @RequestAttribute("currentUserId") Long currentUserId,
            @PathVariable Long conversationId,
            @PathVariable String requestId) {
        if (!requestId.matches(CreateMessageRequest.REQUEST_ID_PATTERN)) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        ChatReplyReceipt receipt = messageService.findReceipt(currentUserId, conversationId, requestId);
        return receipt == null
                ? ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(receipt);
    }

    @PutMapping("/{messageId}/feedback")
    public ResponseEntity<MessageResponse> updateFeedback(
            @RequestAttribute("currentUserId") Long currentUserId,
            @PathVariable Long conversationId,
            @PathVariable Long messageId,
            @Valid @RequestBody MessageFeedbackRequest request) {

        MessageResponse response = messageService.updateFeedback(
                currentUserId,
                conversationId,
                messageId,
                request
        );

        return response == null
                ? ResponseEntity.notFound().build()
                : ResponseEntity.ok(response);
    }
}
