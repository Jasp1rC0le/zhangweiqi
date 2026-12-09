package com.campusai.dto;

public record ChatReplyReceipt(State state, ChatResponse response) {
    public enum State {
        PROCESSING, COMPLETED, FAILED
    }
}
