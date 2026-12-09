package com.campusai.search;

import com.campusai.search.model.WebSearchResult;
import com.campusai.search.WebSearchOutcome.State;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.net.URI;
import java.util.Locale;
import java.util.HashSet;

@Service
public class BochaWebSearchService implements WebSearchService.WithOutcome {

    private static final int OFFICIAL_CANDIDATES = 8;
    private static final Logger log = LoggerFactory.getLogger(
            BochaWebSearchService.class
    );

    private final RestClient restClient;
    private final String apiKey;
    private final boolean enabled;
    private final int maxResults;

    @Autowired
    public BochaWebSearchService(
            @Value("${app.web-search.base-url:https://api.bochaai.com}")
            String baseUrl,
            @Value("${app.web-search.api-key:}")
            String apiKey,
            @Value("${app.web-search.enabled:true}")
            boolean enabled,
            @Value("${app.web-search.max-results:5}")
            int maxResults) {

        this(buildRestClient(baseUrl), apiKey, enabled, maxResults);
    }

    BochaWebSearchService(
            RestClient restClient,
            String apiKey,
            boolean enabled,
            int maxResults) {

        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.enabled = enabled;
        this.maxResults = Math.max(1, Math.min(maxResults, 10));
    }

    private static RestClient buildRestClient(String baseUrl) {
        SimpleClientHttpRequestFactory requestFactory =
                new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(3));
        requestFactory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public WebSearchOutcome lookup(String query, List<String> allowedDomains) {
        if (query == null || query.isBlank()) return WebSearchOutcome.notRun();
        if (!isAvailable()) {
            return new WebSearchOutcome(State.UNAVAILABLE, List.of());
        }

        int count = allowedDomains.isEmpty() ? maxResults : Math.max(maxResults, OFFICIAL_CANDIDATES);
        try {
            BochaResponse response = restClient.post()
                    .uri("/v1/web-search")
                    .header("Authorization", "Bearer " + apiKey)
                    .body(new BochaRequest(
                            query.trim(),
                            "noLimit",
                            true,
                            count,
                            String.join("|", allowedDomains)
                    ))
                    .retrieve()
                    .body(BochaResponse.class);

            BochaWebPages pages = response == null
                    ? null
                    : response.webPages() != null
                    ? response.webPages()
                    : response.data() == null
                    ? null
                    : response.data().webPages();
            if (pages == null || pages.value() == null) {
                return new WebSearchOutcome(State.UNAVAILABLE, List.of());
            }

            var seen = new HashSet<String>();
            var sources = pages.value().stream().limit(50)
                    .filter(result -> result != null
                            && result.name() != null
                            && result.url() != null)
                    .map(result -> new WebSearchResult(
                            clip(result.name(),200),
                            clip(result.url(),1000),
                            clip(selectSummary(result),3000),
                            clip(result.datePublished(),100)
                    ))
                    .filter(result -> !result.title().isBlank()
                            && !result.url().isBlank()
                            && !result.content().isBlank() && safeLink(result.url()) && seen.add(result.url()))
                    .limit(count)
                    .toList();
            return new WebSearchOutcome(State.COMPLETED, sources);
        } catch (RuntimeException exception) {
            log.warn("网页搜索失败，保留本地资料；错误类型：{}", exception.getClass().getSimpleName());
            return new WebSearchOutcome(State.UNAVAILABLE, List.of());
        }
    }

    @Override
    public boolean isAvailable() {
        return enabled && !apiKey.isBlank();
    }

    @Override
    public boolean permitsOfficialReads() {
        return enabled;
    }

    private String selectSummary(BochaItem result) {
        if (result.summary() != null && !result.summary().isBlank()) {
            return result.summary().trim();
        }
        return result.snippet() == null ? "" : result.snippet().trim();
    }

    private static String clip(String value,int length) {
        if(value==null)return "";String s=value.strip();return s.length()>length?s.substring(0,length):s;
    }
    static boolean safeLink(String value) {
        try {
            URI u=URI.create(value);String host=u.getHost();
            if(!("http".equals(u.getScheme())||"https".equals(u.getScheme()))||host==null||u.getRawUserInfo()!=null)return false;
            host=host.toLowerCase(Locale.ROOT);
            if(host.contains(":")||host.startsWith("[")||host.equals("localhost")||host.endsWith(".localhost")||host.endsWith(".local"))return false;
            return !host.matches("[0-9.]+")&&host.contains(".");
        } catch(IllegalArgumentException e){return false;}
    }

    private record BochaRequest(
            String query,
            String freshness,
            boolean summary,
            int count,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) String include
    ) {
    }

    private record BochaResponse(
            BochaData data,
            @JsonProperty("webPages")
            BochaWebPages webPages
    ) {
    }

    private record BochaData(
            @JsonProperty("webPages")
            BochaWebPages webPages
    ) {
    }

    private record BochaWebPages(
            List<BochaItem> value
    ) {
    }

    private record BochaItem(
            String name,
            String url,
            String snippet,
            String summary,
            @JsonProperty("datePublished")
            String datePublished
    ) {
    }
}
