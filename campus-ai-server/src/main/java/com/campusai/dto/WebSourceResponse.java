package com.campusai.dto;

import com.campusai.search.OfficialWebDestination;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;

import java.util.List;

@Getter
@JsonIgnoreProperties(ignoreUnknown = true)
public class WebSourceResponse {
    private static final int MAX_SNAPSHOT_LENGTH = 100_000;
    private static final int MAX_SOURCES = 10;
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final TypeReference<List<WebSourceResponse>> SOURCES = new TypeReference<>() {};
    private static final Snapshot EMPTY = new Snapshot(List.of(), false);

    public record Snapshot(List<WebSourceResponse> sources, boolean sourcesOnly) {}

    private final String title;
    private final String url;
    private final String publishedDate;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final Evidence evidence;

    public WebSourceResponse(String title, String url, String publishedDate) {
        this(title, url, publishedDate, null);
    }

    @JsonCreator
    public WebSourceResponse(@JsonProperty("title") String title,
                             @JsonProperty("url") String url,
                             @JsonProperty("publishedDate") String publishedDate,
                             @JsonProperty("evidence") String evidence) {
        this.title = title;
        this.url = url;
        this.publishedDate = publishedDate;
        this.evidence = parseEvidence(evidence);
    }

    private static Evidence parseEvidence(String evidence) {
        if (evidence == null) return null;
        try {
            return Evidence.valueOf(evidence);
        } catch (IllegalArgumentException unsupported) {
            return null;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public String getDestinationTitle() {
        if (evidence != Evidence.OFFICIAL_INDEX_LINK) return null;
        return OfficialWebDestination.find(url).map(OfficialWebDestination::title).orElse(null);
    }

    public static WebSourceResponse from(WebSearchResult result) {
        return new WebSourceResponse(
                result.title(),
                result.url(),
                result.publishedDate(),
                result.evidence() == null ? null : result.evidence().name()
        );
    }

    public static String snapshot(List<WebSearchResult> results) {
        return snapshot(results, false);
    }

    public static String snapshot(List<WebSearchResult> results, boolean sourcesOnly) {
        if (results.isEmpty() && !sourcesOnly) return null;
        try {
            var sources = results.stream().map(WebSourceResponse::from).toList();
            return JSON.writeValueAsString(sourcesOnly ? new Snapshot(sources, true) : sources);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("网页来源保存失败", error);
        }
    }

    public static List<WebSourceResponse> readSnapshot(String snapshot) {
        return readReplySnapshot(snapshot).sources();
    }

    public static Snapshot readReplySnapshot(String snapshot) {
        if (snapshot == null || snapshot.length() > MAX_SNAPSHOT_LENGTH) return EMPTY;
        try {
            // Existing assistant replies store a source array. Quota replies also record their origin.
            Snapshot reply = snapshot.stripLeading().startsWith("{") ? JSON.readValue(snapshot, Snapshot.class)
                    : new Snapshot(JSON.readValue(snapshot, SOURCES), false);
            var sources = reply.sources();
            if (sources == null || sources.size() > MAX_SOURCES || sources.stream().anyMatch(source ->
                    source == null || source.title == null || source.url == null)) return EMPTY;
            return new Snapshot(List.copyOf(sources), reply.sourcesOnly());
        } catch (JsonProcessingException error) {
            // Older or malformed snapshots must not prevent opening a conversation.
            return EMPTY;
        }
    }
}
