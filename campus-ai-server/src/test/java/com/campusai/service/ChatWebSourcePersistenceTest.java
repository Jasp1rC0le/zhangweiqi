package com.campusai.service;

import com.campusai.ai.client.AiModelClient;
import com.campusai.ai.model.AiModelResult;
import com.campusai.conversation.entity.AiConversation;
import com.campusai.dto.CreateMessageRequest;
import com.campusai.dto.WebSourceResponse;
import com.campusai.mapper.*;
import com.campusai.search.WebSearchService;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import com.campusai.service.impl.AiMessageServiceImpl;
import com.campusai.user.entity.User;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatWebSourcePersistenceTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preservesExactCitationPositionsInNewAndReopenedAnswers(boolean streaming) throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:chat_sources_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE ai_conversations (id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT NOT NULL,
                    title VARCHAR(100), model VARCHAR(50), created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)
                """);
        jdbc.execute("""
                CREATE TABLE ai_messages (id BIGINT PRIMARY KEY AUTO_INCREMENT, conversation_id BIGINT NOT NULL,
                    role VARCHAR(20), content LONGTEXT, token_count INT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
                    web_sources_json MEDIUMTEXT, FOREIGN KEY(conversation_id) REFERENCES ai_conversations(id) ON DELETE CASCADE)
                """);
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        for (var name : List.of("AiMessageMapper", "AiConversationMapper")) {
            var path = "mapper/" + name + ".xml";
            try (var in = new ClassPathResource(path).getInputStream()) {
                new XMLMapperBuilder(in, config, path, config.getSqlFragments()).parse();
            }
        }
        var factory = new SqlSessionFactoryBuilder().build(config);
        var user = new User();
        user.setId(101L);
        user.setSchoolId(1L);
        user.setRole("STUDENT");
        var users = mock(UserMapper.class);
        when(users.findById(101L)).thenReturn(user);
        var web = mock(WebSearchService.class);
        String question = "请联网查询学校通知。";
        var first = new WebSearchResult("背景网页", "https://example.org/background", "背景网页的正文", "");
        var second = new WebSearchResult("本学期通知", "https://school.example/notice", "正文只供本轮生成",
                "2026-11-13", Evidence.OFFICIAL_ARTICLE);
        var third = new WebSearchResult("搜索误写为奖学金通知", "https://xsgz.tsguas.edu.cn/xsgl1/xsjl.htm", "", "",
                Evidence.OFFICIAL_INDEX_LINK);
        when(web.search(question)).thenReturn(List.of(first, second, third));
        var urls = List.of(first.url(), second.url(), third.url());
        var evidence = List.of(Evidence.SEARCH_SUMMARY, Evidence.OFFICIAL_ARTICLE, Evidence.OFFICIAL_INDEX_LINK);
        var model = mock(AiModelClient.class);
        var answer = new AiModelResult("test", "test", "具体时间见本学期通知。[网络2]", 30, 10, 40);
        when(model.chat(any(), any())).thenReturn(answer);
        when(model.streamChat(any(), any(), any())).thenReturn(answer);
        var conversation = new AiConversation();
        conversation.setUserId(101L);
        conversation.setTitle("新对话");
        conversation.setModel("standard");
        long answerId;
        try (var session = factory.openSession(true)) {
            session.getMapper(AiConversationMapper.class).insert(conversation);
            jdbc.update("INSERT INTO ai_messages(conversation_id,role,content,web_sources_json) VALUES(?, 'assistant', '旧回答[网络1]', ?)",
                    conversation.getId(), """
                            [{"title":"旧网页","url":"https://school.example/old","publishedDate":"2025-01-10"},
                             {"title":"未来网站状态","url":"https://school.example/future","evidence":"FUTURE_STATUS","extra":true},
                             {"title":"旧索引标题","url":"http://xsgz.tsguas.edu.cn/xsgl1/xszk.htm","evidence":"OFFICIAL_INDEX_LINK",
                              "destinationTitle":"不得信任的序列化名称"}]
                            """);
            var request = new CreateMessageRequest();
            request.setContent(question);
            request.setModel("standard");
            var service = service(session, users, model, web);
            var response = streaming ? service.streamChat(101L, conversation.getId(), request, delta -> {})
                    : service.chat(101L, conversation.getId(), request);
            answerId = response.getAssistantMessage().getId();
            assertThat(response.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactlyElementsOf(urls);
            assertThat(response.getWebSources()).extracting(WebSourceResponse::getEvidence).containsExactlyElementsOf(evidence);
            assertThat(response.getWebSources()).extracting(WebSourceResponse::getDestinationTitle)
                    .containsExactly(null, null, "学生奖励");
            assertThat(response.getUserMessage().getWebSources()).isEmpty();
        }
        try (var session = factory.openSession(true)) {
            var service = service(session, users, model, web);
            var history = service.findAllByConversationId(101L, conversation.getId());
            assertThat(history.get(0).getWebSources()).extracting(WebSourceResponse::getUrl)
                    .containsExactly("https://school.example/old", "https://school.example/future", "http://xsgz.tsguas.edu.cn/xsgl1/xszk.htm");
            assertThat(history.get(0).getWebSources()).extracting(WebSourceResponse::getEvidence)
                    .containsExactly(null, null, Evidence.OFFICIAL_INDEX_LINK);
            assertThat(history.get(0).getWebSources()).extracting(WebSourceResponse::getDestinationTitle)
                    .containsExactly(null, null, "学生助困");
            assertThat(history.get(1).getWebSources()).isEmpty();
            assertThat(history.get(2).getWebSources()).extracting(WebSourceResponse::getUrl).containsExactlyElementsOf(urls);
            assertThat(history.get(2).getWebSources()).extracting(WebSourceResponse::getEvidence).containsExactlyElementsOf(evidence);
            assertThat(history.get(2).getWebSources().get(2).getDestinationTitle()).isEqualTo("学生奖励");
            assertThat(history.get(2).getWebSources().get(1).getPublishedDate()).isEqualTo(second.publishedDate());
            assertThat(history.get(2).getContent()).contains("[网络2]");
            assertThat(service.findAllByConversationId(102L, conversation.getId())).isNull();
            var recent = session.getMapper(AiMessageMapper.class).findRecentByConversationId(conversation.getId(), 2);
            assertThat(recent).hasSize(2);
            assertThat(recent.get(0).getWebSourcesJson()).isNull();
            assertThat(WebSourceResponse.readSnapshot(recent.get(1).getWebSourcesJson()))
                    .extracting(WebSourceResponse::getUrl).containsExactlyElementsOf(urls);
            assertThat(jdbc.queryForObject("SELECT web_sources_json FROM ai_messages WHERE id=?", String.class, answerId))
                    .contains("\"evidence\":\"OFFICIAL_ARTICLE\"", "\"evidence\":\"OFFICIAL_INDEX_LINK\"")
                    .doesNotContain(first.content(), second.content());
            session.getMapper(AiConversationMapper.class).deleteByIdAndUserId(conversation.getId(), 101L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_messages", Integer.class)).isZero();
        } finally {
            jdbc.execute("SHUTDOWN");
        }
    }

    private static AiMessageServiceImpl service(org.apache.ibatis.session.SqlSession session,
            UserMapper users, AiModelClient model, WebSearchService web) {
        return new AiMessageServiceImpl(session.getMapper(AiConversationMapper.class),
                session.getMapper(AiMessageMapper.class), mock(AiMessageCitationMapper.class),
                mock(AiMessageFeedbackMapper.class), users, model, (school, query) -> List.of(),
                web, (user, message, result) -> {});
    }
}
