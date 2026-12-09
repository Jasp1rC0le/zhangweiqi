package com.campusai.search.model;

import java.util.Map;

public record WebSearchResult(
        String title,
        String url,
        String content,
        String publishedDate,
        Evidence evidence,
        Map<String, String> attachmentLinks
) {
    public WebSearchResult {
        attachmentLinks = attachmentLinks == null ? Map.of() : Map.copyOf(attachmentLinks);
    }

    public WebSearchResult(String title, String url, String content, String publishedDate, Evidence evidence) {
        this(title, url, content, publishedDate, evidence, Map.of());
    }

    public WebSearchResult(String title, String url, String content, String publishedDate) {
        this(title, url, content, publishedDate, Evidence.SEARCH_SUMMARY);
    }

    public boolean hasOfficialBody() {
        return evidence == Evidence.OFFICIAL_ARTICLE && content != null && !content.isBlank();
    }

    public enum Evidence { SEARCH_SUMMARY, OFFICIAL_INDEX_LINK, OFFICIAL_ATTACHMENT_INDEX, OFFICIAL_ARTICLE }
}
