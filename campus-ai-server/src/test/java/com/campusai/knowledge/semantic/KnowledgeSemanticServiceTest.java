package com.campusai.knowledge.semantic;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.KnowledgeEmbeddingMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeSemanticServiceTest {
    private static final String QUERY="公开资料语义排序测试";

    @Test
    void restoresCosineOrderWhenHydrationReturnsReverseOrder() {
        var fixture=fixture(List.of(vector(1,1),vector(2,0.8),vector(3,0.7)));
        when(fixture.mapper.findActiveChunksByIds(eq(7L),anyList())).thenReturn(List.of(hit(3),hit(2),hit(1)));
        var found=fixture.service.search(7L,QUERY);
        assertThat(found).extracting(KnowledgeSearchResult::getChunkId).containsExactly(1L,2L,3L);
        assertThat(found).extracting(KnowledgeSearchResult::getScore).containsExactly(4.0,3.2,2.8);
        verify(fixture.mapper).findActiveChunksByIds(7L,List.of(1L,2L,3L));
    }

    @Test
    void arbitraryHydrationOrderCannotChangeSemanticRank() {
        var fixture=fixture(List.of(vector(1,1),vector(2,0.8),vector(3,0.7)));
        when(fixture.mapper.findActiveChunksByIds(eq(7L),anyList())).thenReturn(List.of(hit(2),hit(1),hit(3)));
        assertThat(fixture.service.search(7L,QUERY)).extracting(KnowledgeSearchResult::getChunkId).containsExactly(1L,2L,3L);
    }

    @Test
    void equalCosinesHaveDeterministicOrderIncludingTheTwelveCandidateBoundary() {
        var stored=new ArrayList<KnowledgeEmbedding>();
        for(long id=20;id>=1;id--)stored.add(vector(id,1));
        var fixture=fixture(stored);
        when(fixture.mapper.findActiveChunksByIds(eq(7L),anyList())).thenAnswer(call -> {
            List<Long> ids=call.getArgument(1);
            return ids.stream().sorted(Comparator.reverseOrder()).map(KnowledgeSemanticServiceTest::hit).toList();
        });
        assertThat(fixture.service.search(7L,QUERY)).extracting(KnowledgeSearchResult::getChunkId)
                .containsExactly(1L,2L,3L,4L,5L,6L,7L,8L,9L,10L,11L,12L);
        verify(fixture.mapper).findActiveBySchool(7L,"embedding-3",2000);
    }

    @Test
    void rowsRemovedByTheSecondAuthorizationOrValidityCheckStayAbsent() {
        var fixture=fixture(List.of(vector(1,1),vector(2,0.8),vector(3,0.7)));
        // A row can disappear from the active set between vector lookup and hydration.
        // Its vector must never be used to fabricate a visible source.
        when(fixture.mapper.findActiveChunksByIds(eq(7L),anyList())).thenReturn(List.of(hit(3),hit(1)));
        assertThat(fixture.service.search(7L,QUERY)).extracting(KnowledgeSearchResult::getChunkId).containsExactly(1L,3L);
    }

    @Test
    void orderingFixDoesNotRelaxCosineThresholdOrDimensionChecks() {
        var mismatch=vector(4,1);mismatch.setDimensions(3);
        var fixture=fixture(List.of(vector(1,0.66),vector(2,0.64),vector(3,0.1),mismatch));
        when(fixture.mapper.findActiveChunksByIds(eq(7L),anyList())).thenReturn(List.of(hit(1)));
        assertThat(fixture.service.search(7L,QUERY)).extracting(KnowledgeSearchResult::getChunkId).containsExactly(1L);
        verify(fixture.mapper).findActiveChunksByIds(7L,List.of(1L));
    }

    private record Fixture(KnowledgeSemanticService service,KnowledgeEmbeddingMapper mapper) {}

    private Fixture fixture(List<KnowledgeEmbedding> stored) {
        var mapper=mock(KnowledgeEmbeddingMapper.class);var client=mock(GlmSemanticClient.class);
        when(client.configured()).thenReturn(true);when(client.model()).thenReturn("embedding-3");
        when(client.embed(List.of(QUERY))).thenReturn(List.of(List.of(1.0,0.0)));
        when(mapper.findActiveBySchool(7L,"embedding-3",2000)).thenReturn(stored);
        for(var entry:stored) {
            double cosine=Double.parseDouble(entry.getVectorJson());
            when(client.deserialize(entry.getVectorJson())).thenReturn(List.of(cosine,Math.sqrt(1-cosine*cosine)));
        }
        return new Fixture(new KnowledgeSemanticService(mapper,client,true,false),mapper);
    }

    private static KnowledgeEmbedding vector(long id,double cosine) {
        var value=new KnowledgeEmbedding();value.setChunkId(id);value.setModel("embedding-3");
        value.setDimensions(2);value.setVectorJson(Double.toString(cosine));return value;
    }

    private static KnowledgeSearchResult hit(long id) {
        var value=new KnowledgeSearchResult();value.setChunkId(id);value.setDocumentId(id+100);
        value.setTitle("公开测试资料"+id);value.setContent("合成公开资料，不含用户信息。");return value;
    }
}
