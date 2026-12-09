package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.knowledge.semantic.KnowledgeSemanticService;
import com.campusai.mapper.KnowledgeChunkMapper;
import com.campusai.service.KnowledgeSearchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class KnowledgeSearchServiceImpl
        implements KnowledgeSearchService {

    private static final int SEARCH_LIMIT = 5;
    private static final int CANDIDATE_LIMIT = 24;
    private static final int MAX_CHUNKS_PER_DOCUMENT = 2;
    private static final int MAX_QUERY_TERMS = 16;
    private static final double RRF_K = 60.0;
    private static final List<List<String>> CAMPUS_SYNONYMS = List.of(
            List.of("食堂", "餐厅", "饭店"),
            List.of("宿舍", "公寓", "寝室"),
            List.of("图书馆", "借阅", "借书", "图书"),
            List.of("校园卡", "一卡通"),
            List.of("招聘", "校招", "岗位", "实习", "就业"),
            List.of("快递", "驿站"),
            List.of("报修", "维修", "修缮"),
            List.of("保卫处", "安全工作部", "保卫部", "保卫科"),
            List.of("读者荐购", "荐购", "推荐采购", "推荐购书"),
            List.of("四六级", "英语四级", "英语六级", "cet4", "cet6"),
            List.of("医保", "医疗保险"),
            List.of("医务室", "校医院", "卫生所")
    );
    private static final Pattern QUERY_SEPARATOR =
            Pattern.compile("[^\\p{IsHan}\\p{L}\\p{N}]+");
    private static final Pattern HAN_PAIR = Pattern.compile("[\\p{IsHan}]{2}");
    private static final Pattern QUESTION_CLAUSE = Pattern.compile("\\s+|以及|还有|另外|同时|和|与|及");
    private static final Set<String> CONTEXT_TERMS = Set.of(
            "学校", "校园", "校内", "学生", "师生", "同学", "老师", "中德", "中心", "部门", "课程", "教学",
            "信息", "内容", "情况", "问题", "要求", "通知", "公告", "安排", "时间", "地点", "位置", "方式", "流程", "规定");
    // These are useful recall fragments, but not evidence that an answer is about the requested subject.
    private static final Pattern QUESTION_FILLER = Pattern.compile(
            "天津中德应用技术大学|可不可以|能不能|有没有|什么时候|联系电话|联系方式|办事入口|想了解一下|"
            + "能否|可以|请问|麻烦|帮忙|需要|要带|提供|怎么|怎样|如何|什么|哪些|多少|几个|"
            + "在哪里|在哪儿|哪里|哪儿|去哪|找谁|咨询谁|联系|电话|邮箱|入口|办理|申请|借用|查询|查看|"
            + "开通|登录|加入|使用|操作|登记|注册|最近|目前|现在|今年|今天|本学期|这个学期|"
            + "分别|一下|是不是|是否|坏了|"
            + "\\d+(?:年|月|日|级|届)?|[的了呢吗呀啊吧]|"
            + "(?i:\\b(?:what|how|where|when|can|could|would|please|the|is|are|do|does|i|my|to|of|and|or|a|an|in|on|at|for|with|it|we|you|me)\\b)");
    private static final List<String> CAMPUS_TOPICS = List.of(
            "图书馆", "体育馆", "校园卡", "一卡通", "学生证", "在读证明",
            "四六级", "准考证", "学籍", "休学", "复学", "退学", "转专业",
            "毕业证明书", "成绩复核", "实验室", "实训", "准入", "考核",
            "实验报告", "指导书", "安全", "设备保养", "仪器", "文献",
            "查收查引", "查新", "查重", "定题", "学科馆员", "馆际互借",
            "奖学金", "助学金", "勤工助学", "宿舍", "公寓", "食堂", "饭店",
            "快递", "驿站", "选课", "课表", "补选", "报销", "票据", "发票",
            "档案", "盖章", "印章", "户籍", "户口", "医保", "招聘", "实习",
            "招生", "录取", "学位", "论文", "答辩",
            "校历", "教学周", "寒假", "暑假", "复习考试周", "报到"
    );

    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeSemanticService semanticService;

    @Autowired
    public KnowledgeSearchServiceImpl(
            KnowledgeChunkMapper chunkMapper,
            KnowledgeSemanticService semanticService) {

        this.chunkMapper = chunkMapper;
        this.semanticService = semanticService;
    }

    // Keep a small constructor for deterministic retrieval unit tests.
    public KnowledgeSearchServiceImpl(KnowledgeChunkMapper chunkMapper) {
        this(chunkMapper, null);
    }

    @Override
    public List<KnowledgeSearchResult> search(
            Long schoolId,
            String keyword) {

        if (schoolId == null || keyword == null || keyword.isBlank()) {
            return List.of();
        }

        String normalizedKeyword = normalize(keyword);
        if (normalizedKeyword.isBlank()) {
            return List.of();
        }

        List<String> terms = buildTerms(normalizedKeyword);
        Map<Long, KnowledgeSearchResult> candidates = new LinkedHashMap<>();
        Map<Long, Double> fusionScores = new LinkedHashMap<>();

        mergeRankedCandidates(
                candidates,
                fusionScores,
                chunkMapper.searchPublished(
                        schoolId,
                        normalizedKeyword,
                        CANDIDATE_LIMIT
                ),
                1.25
        );
        mergeRankedCandidates(
                candidates,
                fusionScores,
                chunkMapper.searchPublishedByTerms(
                        schoolId,
                        normalizedKeyword,
                        terms,
                        CANDIDATE_LIMIT
                ),
                1.0
        );
        List<KnowledgeSearchResult> semanticCandidates = semanticService == null
                ? List.of() : semanticService.search(schoolId, normalizedKeyword);
        Set<Long> semanticIds = semanticCandidates == null ? Set.of() : semanticCandidates.stream()
                .filter(java.util.Objects::nonNull).map(KnowledgeSearchResult::getChunkId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        mergeRankedCandidates(candidates, fusionScores, semanticCandidates, 1.15);

        List<RelevanceClause> relevance = relevanceClauses(normalizedKeyword);
        List<KnowledgeSearchResult> ranked = candidates.values().stream()
                // Semantic candidates already passed that retriever's own gate. Do not turn
                // a lexical fix into an exact-word requirement for semantic paraphrases.
                .filter(result -> semanticIds.contains(result.getChunkId()) || relevant(result, relevance))
                .collect(Collectors.toCollection(ArrayList::new));
        ranked.forEach(result -> result.setScore(rerank(result, normalizedKeyword, terms)
                + fusionScores.getOrDefault(result.getChunkId(), 0.0) * 100));
        if (semanticService != null) semanticService.rerank(normalizedKeyword, ranked);
        ranked.sort(
                Comparator.comparing(
                                KnowledgeSearchResult::getScore,
                                Comparator.nullsLast(Comparator.reverseOrder())
                        )
                        .thenComparing(
                                KnowledgeSearchResult::getPublishedAt,
                                Comparator.nullsLast(Comparator.reverseOrder())
                        )
                        .thenComparing(
                                KnowledgeSearchResult::getChunkId,
                                Comparator.nullsLast(Comparator.naturalOrder())
                        )
        );

        return diversify(ranked, relevance);
    }

    private void mergeRankedCandidates(
            Map<Long, KnowledgeSearchResult> candidates,
            Map<Long, Double> fusionScores,
            List<KnowledgeSearchResult> incoming,
            double weight) {

        if (incoming == null) {
            return;
        }

        for (int rank = 0; rank < incoming.size(); rank++) {
            KnowledgeSearchResult result = incoming.get(rank);
            if (result == null || result.getChunkId() == null) {
                continue;
            }

            fusionScores.merge(result.getChunkId(), weight / (RRF_K + rank + 1), Double::sum);

            candidates.merge(
                    result.getChunkId(),
                    result,
                    (current, candidate) -> {
                        double currentScore = safeScore(current.getScore());
                        double candidateScore = safeScore(candidate.getScore());
                        current.setScore(Math.max(currentScore, candidateScore));
                        return current;
                    }
            );
        }
    }

    private List<KnowledgeSearchResult> diversify(
            List<KnowledgeSearchResult> ranked,
            List<RelevanceClause> relevance) {

        Map<Long, Integer> documentCounts = new LinkedHashMap<>();
        List<KnowledgeSearchResult> selected = new ArrayList<>(SEARCH_LIMIT);

        // A long/high-scoring topic must not consume all five places before another
        // explicitly requested topic gets its first source.
        List<Predicate<KnowledgeSearchResult>> coverage = new ArrayList<>();
        relevance.stream().flatMap(clause -> clause.topics().stream()).distinct()
                .forEach(topic -> coverage.add(result -> topic.stream().anyMatch(searchableText(result)::contains)));
        // Preserve a second subject outside the small campus vocabulary as one clause,
        // rather than reserving a separate slot for each fallback fragment.
        relevance.stream().filter(clause -> clause.topics().isEmpty())
                .forEach(clause -> coverage.add(result -> relevant(result, List.of(clause))));
        for (Predicate<KnowledgeSearchResult> requestedSubject : coverage) {
            if (selected.stream().anyMatch(requestedSubject)) continue;
            for (KnowledgeSearchResult result : ranked) {
                if (documentCounts.getOrDefault(result.getDocumentId(), 0) >= MAX_CHUNKS_PER_DOCUMENT) continue;
                if (!requestedSubject.test(result)) continue;
                selected.add(result);
                documentCounts.merge(result.getDocumentId(), 1, Integer::sum);
                break;
            }
            if (selected.size() == SEARCH_LIMIT) break;
        }

        for (KnowledgeSearchResult result : ranked) {
            if (selected.size() == SEARCH_LIMIT) break;
            if (selected.contains(result)) continue;
            int currentCount = documentCounts.getOrDefault(result.getDocumentId(), 0);
            if (currentCount >= MAX_CHUNKS_PER_DOCUMENT) {
                continue;
            }

            selected.add(result);
            documentCounts.put(result.getDocumentId(), currentCount + 1);
        }

        // Topic coverage determines which results are retained; relevance determines their order.
        selected.sort(Comparator.comparingInt(ranked::indexOf));
        return selected;
    }

    private double rerank(
            KnowledgeSearchResult result,
            String normalizedKeyword,
            List<String> terms) {

        String title = normalize(result.getTitle());
        String category = normalize(result.getCategory());
        String department = normalize(result.getSourceDepartment());
        String content = normalize(result.getContent());
        String allText = String.join(" ", title, category, department, content);

        long matchedTerms = terms.stream()
                .filter(allText::contains)
                .count();
        double coverage = terms.isEmpty() ? 0 : (double) matchedTerms / terms.size();
        double score = Math.log1p(Math.max(0, safeScore(result.getScore())));

        if (title.contains(normalizedKeyword)) {
            score += 4.5;
        }
        if (content.contains(normalizedKeyword)) {
            score += 3.0;
        }

        score += coverage * 3.5;
        score += terms.stream().filter(title::contains).count() * 0.7;
        score += terms.stream().filter(category::contains).count() * 0.35;
        score += terms.stream().filter(department::contains).count() * 0.2;
        score += recencyBoost(result.getPublishedAt());

        if (result.getSourceUrl() != null && !result.getSourceUrl().isBlank()) {
            score += 0.15;
            String source = result.getSourceUrl().toLowerCase(Locale.ROOT);
            if (source.contains("tsguas.edu.cn")) score += 0.55;
            else if (source.contains(".gov.cn")) score += 0.4;
        }

        return score;
    }

    private double recencyBoost(LocalDateTime publishedAt) {
        if (publishedAt == null) {
            return 0;
        }

        long ageDays = Math.max(0, ChronoUnit.DAYS.between(publishedAt, LocalDateTime.now()));
        return Math.max(0, 0.75 - Math.min(ageDays, 730) / 730.0 * 0.75);
    }

    private record RelevanceClause(List<List<String>> topics, List<String> fragments) {}

    private List<RelevanceClause> relevanceClauses(String query) {
        List<RelevanceClause> clauses = new ArrayList<>();
        for (String clause : QUESTION_CLAUSE.split(query)) {
            if (clause.isBlank()) continue;
            List<List<String>> topics = new ArrayList<>();
            List<String> matchedAliases = CAMPUS_SYNONYMS.stream().flatMap(List::stream)
                    .filter(clause::contains).toList();
            CAMPUS_SYNONYMS.stream().filter(group -> group.stream().anyMatch(clause::contains)).forEach(topics::add);
            CAMPUS_TOPICS.stream().filter(clause::contains)
                    // "安全工作部" is a named department, not a query for every safety notice.
                    .filter(topic -> matchedAliases.stream().noneMatch(alias -> alias.contains(topic)))
                    .map(List::of).forEach(topics::add);
            List<String> fragments = topics.isEmpty()
                    ? queryFragments(clause)
                    : List.of();
            if (!topics.isEmpty() || !fragments.isEmpty()) clauses.add(new RelevanceClause(topics, fragments));
        }
        return clauses;
    }

    private List<String> queryFragments(String clause) {
        return java.util.Arrays.stream(normalize(QUESTION_FILLER.matcher(clause).replaceAll(" ")).split(" "))
                .filter(value -> value.length() >= 2 && !CONTEXT_TERMS.contains(value) && !value.matches("\\d+"))
                .toList();
    }

    private boolean relevant(KnowledgeSearchResult result, List<RelevanceClause> clauses) {
        String text = searchableText(result);
        for (RelevanceClause clause : clauses) {
            // Each requested topic can contribute its own source; no need for every source to answer every topic.
            if (clause.topics().stream().flatMap(List::stream).anyMatch(text::contains)) return true;
            for (String fragment : clause.fragments()) {
                if (text.contains(fragment)) return true;
                List<String> pairs = new ArrayList<>();
                for (int i = 0; i + 1 < fragment.length(); i++) {
                    String pair = fragment.substring(i, i + 2);
                    if (HAN_PAIR.matcher(pair).matches() && !CONTEXT_TERMS.contains(pair) && !pairs.contains(pair)) pairs.add(pair);
                }
                if (pairs.isEmpty()) continue;
                long matches = pairs.stream().filter(text::contains).count();
                if (matches >= (fragment.length() <= 3 ? 1 : 2)) return true;
            }
        }
        return false;
    }

    private String searchableText(KnowledgeSearchResult result) {
        return String.join(" ", normalize(result.getTitle()), normalize(result.getContent()),
                normalize(result.getCategory()), normalize(result.getSourceDepartment()));
    }

    private List<String> buildTerms(String keyword) {
        LinkedHashMap<String, Boolean> terms = new LinkedHashMap<>();
        // Identify topics across the whole question before an introductory clause consumes the budget.
        CAMPUS_TOPICS.stream().filter(keyword::contains)
                .sorted(Comparator.comparingInt(keyword::indexOf))
                .limit(MAX_QUERY_TERMS)
                .forEach(topic -> terms.put(topic, Boolean.TRUE));
        CAMPUS_SYNONYMS.stream()
                .filter(group -> group.stream().anyMatch(keyword::contains))
                .flatMap(List::stream)
                .forEach(synonym -> {
                    if (terms.size() < MAX_QUERY_TERMS) terms.put(synonym, Boolean.TRUE);
                });

        // Preserve specific actions anywhere in the question before the leading words consume the term budget.
        List<String> fragments = java.util.Arrays.stream(QUESTION_CLAUSE.split(keyword))
                .flatMap(clause -> queryFragments(clause).stream()).distinct().toList();
        fragments.stream()
                .filter(fragment -> fragment.length() <= 32 && !terms.containsKey(fragment))
                .limit(MAX_QUERY_TERMS - terms.size())
                .toList().forEach(fragment -> terms.put(fragment, Boolean.TRUE));

        List<String> tokens = List.of(keyword.split(" ")).stream()
                .filter(token -> token.length() >= 2).toList();
        for (String token : tokens) {
            if (token.length() <= 32 && terms.size() < MAX_QUERY_TERMS) {
                terms.put(token, Boolean.TRUE);
            }
        }
        // Use the same meaningful fragments as the relevance filter. An introductory school name
        // or date otherwise consumes the bigram budget before terms later in the question.
        int maxLength = fragments.stream().mapToInt(String::length).max().orElse(0);
        for (int index = 0; index < maxLength - 1 && terms.size() < MAX_QUERY_TERMS; index++) {
            for (String fragment : fragments) {
                if (index + 2 > fragment.length()) continue;
                String pair = fragment.substring(index, index + 2);
                if (HAN_PAIR.matcher(pair).matches() && !CONTEXT_TERMS.contains(pair)) terms.put(pair, Boolean.TRUE);
                if (terms.size() >= MAX_QUERY_TERMS) break;
            }
        }

        if (terms.isEmpty()) {
            terms.put(keyword, Boolean.TRUE);
        }

        return terms.keySet().stream()
                .limit(MAX_QUERY_TERMS)
                .toList();
    }

    private String normalize(String value) {
        if (value == null) {
            return "";
        }

        return QUERY_SEPARATOR
                .matcher(value.toLowerCase(Locale.ROOT).trim())
                .replaceAll(" ")
                .trim()
                .replaceAll("\\s+", " ");
    }

    private double safeScore(Double score) {
        return score == null || !Double.isFinite(score) ? 0 : score;
    }
}
