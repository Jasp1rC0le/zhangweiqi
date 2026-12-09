package com.campusai.search;

import com.campusai.search.model.WebSearchResult;
import com.campusai.search.WebSearchOutcome.State;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class BochaWebSearchServiceTest {

    @Test
    void enabledOfficialReadsAreIndependentOfTheSearchKey() {
        var keyless = new BochaWebSearchService(RestClient.create(), "", true, 5);
        assertThat(keyless.isAvailable()).isFalse();
        assertThat(keyless.permitsOfficialReads()).isTrue();
        assertThat(keyless.lookup("合成查询", List.of()).state()).isEqualTo(State.UNAVAILABLE);
        var disabled = new BochaWebSearchService(RestClient.create(), "synthetic", false, 5);
        assertThat(disabled.isAvailable()).isFalse();
        assertThat(disabled.permitsOfficialReads()).isFalse();
    }

    @Test
    void shouldReadTopLevelWebPagesFromOfficialResponse() {
        assertResult("""
                {"webPages":{"value":[{"name":"学校通知",
                    "url":"https://example.edu/notice",
                    "snippet":"通知摘要",
                    "datePublished":"2026-09-20"}]}}
                """);
    }

    @Test
    void shouldReadWrappedWebPagesResponse() {
        assertResult("""
                {"data":{"webPages":{"value":[{"name":"学校通知",
                    "url":"https://example.edu/notice",
                    "snippet":"通知摘要",
                    "datePublished":"2026-09-20"}]}}}
                """);
    }

    @Test
    void unsafeOrInternalSourceLinksAreRejected() {
        for(String link:List.of("javascript:alert(1)","http://127.0.0.1/admin","http://localhost/","https://user:secret@example.edu/","https://[::1]/"))
            assertThat(BochaWebSearchService.safeLink(link)).isFalse();
        assertThat(BochaWebSearchService.safeLink("https://xsgz.tsguas.edu.cn/info/1029/2497.htm")).isTrue();
    }

    @Test
    void requestsOfficialCandidatesFromNamedDomainsWithoutChangingGeneralSearch() {
        var builder = RestClient.builder().baseUrl("https://api.example.test");
        var server = MockRestServiceServer.bindTo(builder).build();
        var service = new BochaWebSearchService(builder.build(), "test-key", true, 3);
        var response = withSuccess("{\"data\":{\"webPages\":{\"value\":[]}}}", MediaType.APPLICATION_JSON);
        server.expect(requestTo("https://api.example.test/v1/web-search"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.query").value("四六级考试 口试"))
                .andExpect(jsonPath("$.include").value("tsguas.edu.cn|neea.edu.cn"))
                .andExpect(jsonPath("$.count").value(8))
                .andRespond(response);
        server.expect(requestTo("https://api.example.test/v1/web-search"))
                .andExpect(jsonPath("$.include").doesNotExist())
                .andExpect(jsonPath("$.count").value(3))
                .andRespond(response);
        service.search("四六级考试 口试", List.of("tsguas.edu.cn", "neea.edu.cn"));
        service.search("生活常识");
        server.verify();
    }

    @Test
    void separatesACompletedEmptySearchFromHttpFailureAndMissingResultEnvelope() {
        var builder = RestClient.builder().baseUrl("https://api.example.test");
        var server = MockRestServiceServer.bindTo(builder).build();
        var service = new BochaWebSearchService(builder.build(), "test-key", true, 3);
        var endpoint = "https://api.example.test/v1/web-search";
        server.expect(requestTo(endpoint))
                .andRespond(withSuccess("{\"data\":{\"webPages\":{\"value\":[]}}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(endpoint)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(endpoint))
                .andRespond(withSuccess("{\"code\":429,\"data\":null}", MediaType.APPLICATION_JSON));

        assertThat(service.lookup("查学校通知", List.of())).isEqualTo(new WebSearchOutcome(State.COMPLETED, List.of()));
        assertThat(service.lookup("查学校通知", List.of())).isEqualTo(new WebSearchOutcome(State.UNAVAILABLE, List.of()));
        assertThat(service.lookup("查学校通知", List.of())).isEqualTo(new WebSearchOutcome(State.UNAVAILABLE, List.of()));
        assertThat(service.lookup(" ", List.of()).state()).isEqualTo(State.NOT_RUN);
        server.verify();
    }

    private void assertResult(String payload) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://api.example.test");
        MockRestServiceServer server = MockRestServiceServer
                .bindTo(builder)
                .build();
        server.expect(requestTo("https://api.example.test/v1/web-search"))
                .andRespond(withSuccess(payload, MediaType.APPLICATION_JSON));

        BochaWebSearchService service = new BochaWebSearchService(
                builder.build(),
                "test-key",
                true,
                3
        );

        List<WebSearchResult> results = service.search("学校最新通知");

        assertThat(results).hasSize(1);
        assertThat(results.get(0).title()).isEqualTo("学校通知");
        assertThat(results.get(0).content()).isEqualTo("通知摘要");
        server.verify();
    }
}
