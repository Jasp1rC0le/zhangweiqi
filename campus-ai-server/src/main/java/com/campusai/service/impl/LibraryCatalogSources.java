package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.PublicWebQueryPlanner;
import com.campusai.search.model.WebSearchResult;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Routes paper-book questions to the reviewed catalogue guide and its official entry. */
final class LibraryCatalogSources {
    static final String SOURCE = "https://tsg.tsguas.edu.cn/gzzy.htm";
    static final String SEARCH = "图书馆 书目检索 纸质馆藏 索书号 馆藏地点";
    private static final WebSearchResult DIRECTORY = new WebSearchResult("图书馆馆藏资源", SOURCE, "", "",
            WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final WebSearchResult HELP = new WebSearchResult("图书馆参考咨询",
            "https://tsg.tsguas.edu.cn/ckzx.htm", "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final Pattern OTHER_TOPIC = Pattern.compile("市图书馆|区图书馆|外校|其他学校|别的学校|电子书|数据库|"
            + "系统设计|写代码|编程|自习|座位|开馆|闭馆|关门|荐购|推荐采购|推荐几本|续借|借阅证|借阅记录|借了多少|应还|到期|欠费|借几本|借多久");
    private static final Pattern CATALOGUE = Pattern.compile("书目检索|纸质馆藏|纸本馆藏|索书号|馆藏地点|OPAC|馆藏(?:目录|查询)|(?:查|查询)(?:本馆|学校)?馆藏", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOOK = Pattern.compile("(?:《[^》]{1,60}》|这(?:本|册)(?:纸质)?书|纸质书|纸本书)");
    private static final Pattern LOOKUP = Pattern.compile("有没有|有无|是否有|有这本书|查|找|在哪|哪里|哪一层|几楼|能借|可以借|借得到|可借|在馆");
    private static final Pattern FOLLOW_UP = Pattern.compile("^(?:那|那么|请问)?(?:这本书|这册书|它)?(?:现在|还)?"
            + "(?:(?:还)?(?:能|能不能|可以|能否|可不可以)(?:借到|借出|借走)|(?:还)?(?:有货|在馆|有可借的)|"
            + "在哪里找|在哪一层|在哪个馆|几楼能找到|索书号怎么看|(?:校外)?(?:进不去|打不开)(?:怎么办|怎么查)?)(?:呢|吗)?$");

    private LibraryCatalogSources() {}

    static boolean matches(String question, List<AiMessage> history) {
        String text = normalize(question);
        if (direct(text)) return true;
        if (!followUp(text)) return false;
        boolean lookingUp = false;
        for (var message : history) {
            if (!"user".equals(message.getRole())) continue;
            var earlier = normalize(message.getContent());
            lookingUp = direct(earlier) || lookingUp && followUp(earlier);
        }
        return lookingUp;
    }

    private static boolean direct(String text) {
        return text.length() <= 300 && !OTHER_TOPIC.matcher(text).find()
                && !PublicWebQueryPlanner.namesAnotherSchool(text)
                && (CATALOGUE.matcher(text).find()
                    || text.contains("图书馆") && BOOK.matcher(text).find() && LOOKUP.matcher(text).find());
    }

    private static boolean followUp(String text) {
        return text.length() <= 100 && FOLLOW_UP.matcher(text).matches();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(Objects.toString(value, ""), Normalizer.Form.NFKC)
                .replaceAll("[\\s，,。！？?!]+", "");
    }

    static CampusSourcesReply answer(List<KnowledgeSearchResult> candidates) {
        var guide = candidates.stream()
                .filter(candidate -> SOURCE.equals(candidate.getSourceUrl()))
                .filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(candidate -> candidate.getContent().contains("书目检索")
                        && candidate.getContent().contains("索书号") && candidate.getContent().contains("馆藏地点"))
                .max(Comparator.comparing(KnowledgeSearchResult::getReviewedAt)).orElse(null);
        if (guide == null) {
            return CampusSourcesReply.noticeHandoff("请从图书馆官网的馆藏资源页核对书目检索入口。具体这本书的馆藏位置和可借状态，可在目录中查询。",
                    List.of(), List.of(DIRECTORY));
        }
        return CampusSourcesReply.sourcesOnlyReply("""
                打开图书馆官网的「馆藏资源 → 书目检索」，用书名、作者、ISBN 或索书号搜索。[资料1]

                找书看目录中的**馆藏地点和索书号**。这本书现在能不能借，以目录的**实时流通状态**为准，找不到时可请对应楼层服务台核对。[资料1]

                检索入口打不开，可以向图书馆「参考咨询」提供书名和作者，请馆方核对。[网络1]
                """.strip(), List.of(guide), List.of(HELP));
    }
}
