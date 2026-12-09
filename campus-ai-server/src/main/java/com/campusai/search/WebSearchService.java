package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.util.List;

/**
 * 可替换的网页搜索适配层。实现必须在供应商不可用时返回空列表，
 * 不能让一次搜索故障拖垮整个聊天请求。
 */
public interface WebSearchService {

    List<WebSearchResult> search(String query);

    default List<WebSearchResult> search(String query, List<String> allowedDomains) {
        return search(query);
    }

    default boolean isAvailable() {
        return false;
    }

    default boolean permitsOfficialReads() {
        return isAvailable();
    }

    interface WithOutcome extends WebSearchService {
        WebSearchOutcome lookup(String query, List<String> allowedDomains);

        @Override
        default List<WebSearchResult> search(String query) {
            return search(query, List.of());
        }

        @Override
        default List<WebSearchResult> search(String query, List<String> allowedDomains) {
            return lookup(query, allowedDomains).sources();
        }
    }
}
