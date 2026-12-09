package com.campusai.mapper;

import com.campusai.knowledge.model.CitationSourceResult;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AiMessageCitationMapper {

    int insert(
            @Param("messageId") Long messageId,
            @Param("chunkId") Long chunkId,
            @Param("citationIndex") Integer citationIndex
    );

    List<CitationSourceResult> findAllByConversationId(
            @Param("conversationId") Long conversationId
    );

    List<CitationSourceResult> findAllByMessageId(@Param("messageId") Long messageId);

    List<KnowledgeSearchResult> findPublishedByMessageAndSchool(
            @Param("messageId") Long messageId,
            @Param("schoolId") Long schoolId,
            @Param("citationIndexes") List<Integer> citationIndexes
    );
}
