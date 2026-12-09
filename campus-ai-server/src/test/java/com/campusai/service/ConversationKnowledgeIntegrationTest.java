package com.campusai.service;

import com.campusai.ai.client.AiModelClient;
import com.campusai.ai.model.*;
import com.campusai.ai.usage.*;
import com.campusai.conversation.entity.AiConversation;
import com.campusai.dto.*;
import com.campusai.knowledge.KnowledgeConversationSearch;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.*;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.WebSearchService;
import com.campusai.service.impl.AiMessageServiceImpl;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;

class ConversationKnowledgeIntegrationTest {
    final AiConversationMapper conversations=mock(AiConversationMapper.class);
    final AiMessageMapper messages=mock(AiMessageMapper.class);
    final AiMessageCitationMapper citations=mock(AiMessageCitationMapper.class);
    final UserMapper users=mock(UserMapper.class);
    final AiModelClient model=mock(AiModelClient.class), selector=mock(AiModelClient.class);
    final KnowledgeSearchService knowledge=mock(KnowledgeSearchService.class);
    final WebSearchService web=mock(WebSearchService.class);
    final AiCallAdmission admission=mock(AiCallAdmission.class);
    final AiUsageRecorder usage=mock(AiUsageRecorder.class);
    final AiMessageServiceImpl service=new AiMessageServiceImpl(conversations,messages,citations,
            mock(AiMessageFeedbackMapper.class),users,model,knowledge,web,usage,admission,null,null,
            new KnowledgeConversationSearch(knowledge,selector,admission,usage,true));
    final List<String> deltas=new ArrayList<>();
    final List<List<AiChatMessage>> prompts=new ArrayList<>();

    ConversationKnowledgeIntegrationTest() {
        var user=new User();user.setId(3L);user.setSchoolId(7L);user.setRole("STUDENT");user.setStatus(1);when(users.findById(3L)).thenReturn(user);
        var conversation=new AiConversation();conversation.setId(9L);conversation.setUserId(3L);when(conversations.findByIdAndUserId(9L,3L)).thenReturn(conversation);
        var old=new AiMessage();old.setRole("user");old.setContent("图书馆几点关门");
        when(messages.findRecentByConversationId(anyLong(),anyInt())).thenReturn(List.of(old));
        var ids=new AtomicLong(100);var stored=new HashMap<Long,AiMessage>();
        when(messages.insert(any(AiMessage.class))).thenAnswer(c->{AiMessage m=c.getArgument(0);m.setId(ids.incrementAndGet());stored.put(m.getId(),m);return 1;});
        when(messages.findById(anyLong())).thenAnswer(c->stored.get(c.getArgument(0)));
        when(citations.insert(anyLong(),anyLong(),anyInt())).thenReturn(1);
        when(model.chat(any(),any())).thenAnswer(c->{prompts.add(c.getArgument(0));return answer("自习区周末到21点。[资料1]");});
        when(model.streamChat(any(),any(),any())).thenAnswer(c->{prompts.add(c.getArgument(0));java.util.function.Consumer<String> delta=c.getArgument(2);delta.accept("自习区");delta.accept("周末到21点。[资料1]");return answer("自习区周末到21点。[资料1]");});
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void followupKeepsRawQuestionAndOnlySelectedEvidenceInAnswerAndCitations(boolean streaming) {
        var hours=row(14,"开放时间","周末自习区到21点");var seats=row(43,"座位预约","使用预约系统");
        when(knowledge.search(7L,"图书馆几点关门")).thenReturn(List.of(hours,seats));
        when(selector.chatStructured(any(),any())).thenReturn(answer("{\"campus\":true,\"question\":\"图书馆周末几点关门\",\"ids\":[14],\"retry\":\"\"}"));
        var response=call(streaming,"那周末呢");
        assertThat(response.getUserMessage().getContent()).isEqualTo("那周末呢");
        assertThat(response.getSources()).hasSize(1);
        assertThat(prompts.get(0).toString()).contains("图书馆几点关门","那周末呢","周末自习区到21点").doesNotContain("座位预约","使用预约系统");
        verify(citations).insert(anyLong(),eq(14L),eq(1));verify(citations,never()).insert(anyLong(),eq(43L),anyInt());
        verify(admission,times(2)).reserveTokens(eq(3L),anyInt());
        if(streaming){assertThat(deltas).containsExactly("自习区","周末到21点。[资料1]");verify(model,never()).chat(any(),any());}
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void unsupportedContextualCampusQuestionIsGuardedWithoutInventedAnswer(boolean streaming) {
        when(selector.chatStructured(any(),any())).thenReturn(answer("{\"campus\":true,\"question\":\"学校场馆周末时间\",\"ids\":[],\"retry\":\"学校场馆周末开放\"}"));
        var response=call(streaming,"那周末呢");
        assertThat(response.getAssistantMessage().getContent()).contains("没查到能确认");
        verifyNoInteractions(model);
        verify(admission,times(1)).reserveTokens(eq(3L),anyInt());
        if(streaming)assertThat(deltas).hasSize(1);
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void otherUsersConversationNeverReadsHistoryOrInvokesSelector(boolean streaming) {
        when(conversations.findByIdAndUserId(9L,3L)).thenReturn(null);
        assertThat(call(streaming,"那周末呢")).isNull();
        verifyNoInteractions(messages,users,knowledge,selector,model,admission,usage,web);
    }

    @Test void modelGeneratedQueryCannotBeForwardedToExternalWebSearch() {
        when(selector.chatStructured(any(),any())).thenReturn(answer("{\"campus\":true,\"question\":\"查询王同学学号25434070225\",\"ids\":[],\"retry\":\"最新资料 王同学 25434070225\"}"));
        call(true,"这件事还有资料吗");
        verify(knowledge).search(7L,"最新资料 王同学 25434070225");
        verify(web,never()).search(contains("25434070225"));
    }

    private ChatResponse call(boolean streaming,String text){var r=new CreateMessageRequest();r.setModel("standard");r.setContent(text);return streaming?service.streamChat(3L,9L,r,deltas::add):service.chat(3L,9L,r);}
    private static AiModelResult answer(String text){return new AiModelResult("synthetic","test",text,10,10,20);}
    private static KnowledgeSearchResult row(long id,String title,String content){var row=new KnowledgeSearchResult();row.setChunkId(id);row.setDocumentId(id);row.setTitle(title);row.setContent(content);row.setDocumentStatus("PUBLISHED");return row;}
}
