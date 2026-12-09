package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.entity.KnowledgeChunk;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.65;
    private static final double MMR_DUPLICATE_THRESHOLD = 0.72;
    private static final int NEIGHBOR_ENRICH_TOP_K = 2;
    private static final int NEIGHBOR_ENRICH_TRIGGER_LEN = 950;
    private static final int NEIGHBOR_ENRICH_MAX_LEN = 1350;

    private static final List<List<String>> CAMPUS_SYNONYMS = List.of(
            List.of("食堂", "餐厅", "饭店", "就餐"),
            List.of("宿舍", "公寓", "寝室", "住宿"),
            List.of("图书馆", "借阅", "借书", "图书"),
            List.of("校园卡", "一卡通", "饭卡", "学生卡"),
            List.of("招聘", "校招", "岗位", "实习", "就业", "双选会"),
            List.of("快递", "驿站", "菜鸟", "取件"),
            List.of("报修", "维修", "修缮", "故障"),
            List.of("保卫处", "安全工作部", "保卫部", "保卫科"),
            List.of("读者荐购", "荐购", "推荐采购", "推荐购书"),
            List.of("四六级", "英语四级", "英语六级", "cet4", "cet6", "cet"),
            List.of("医保", "医疗保险", "居民医保", "门诊报销"),
            List.of("医务室", "校医院", "卫生所", "校医"),
            List.of("补办", "挂失", "补卡", "遗失"),
            List.of("缓考", "补考", "重修", "免修"),
            List.of("成绩单", "成绩证明", "绩点证明", "gpa"),
            List.of("在读证明", "学籍证明", "在校证明"),
            List.of("转专业", "换专业", "专业调整"),
            List.of("休学", "复学", "退学", "保留学籍"),
            List.of("奖学金", "助学金", "励志奖学金", "评奖评优"),
            List.of("助学贷款", "生源地贷款", "绿色通道", "缓交学费"),
            List.of("勤工助学", "勤工俭学", "校内兼职"),
            List.of("请假", "病假", "事假", "销假"),
            List.of("旷课", "缺勤", "考勤", "点名"),
            List.of("晚点名", "查寝", "归寝"),
            List.of("体测", "体质测试", "体能测试", "体育免测"),
            List.of("心理咨询", "心理中心", "心理辅导"),
            List.of("校园网", "宽带", "wifi", "网络报修"),
            List.of("vpn", "校外访问", "远程访问", "知网"),
            List.of("毕业证", "学位证", "毕业证明书", "学位证明书"),
            List.of("作息", "上下课时间", "上课时间", "铃声", "节次"),
            List.of("空教室", "自习室", "空闲教室"),
            List.of("选课", "退课", "补选", "退补选"),
            List.of("校历", "放假", "寒假", "暑假", "开学"),
            List.of("档案", "户籍", "户口", "团组织关系"),
            List.of("报销", "发票", "财务处", "票据"),
            List.of("实验室", "实训", "实训室", "实验安全", "准入"),
            List.of("论文", "毕业设计", "答辩", "查重"),
            List.of("教务系统", "教务处", "zdjw")
    );
    private static final Pattern QUERY_SEPARATOR =
            Pattern.compile("[^\\p{IsHan}\\p{L}\\p{N}]+");
    private static final Pattern HAN_PAIR = Pattern.compile("[\\p{IsHan}]{2}");
    private static final Pattern QUESTION_CLAUSE = Pattern.compile("\\s+|以及|还有|另外|同时|和|与|及");
    private static final Pattern EVERGREEN_PATTERN = Pattern.compile(
            "指南|规定|办法|章程|制度|流程|手册|联系|服务|作息|地图|简介|说明|规范|须知|办理");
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
            "校历", "教学周", "寒假", "暑假", "复习考试周", "报到",
            "作息", "空教室", "体测", "心理咨询", "缓考", "补考", "重修", "晚点名"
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
                .filter(Objects::nonNull).map(KnowledgeSearchResult::getChunkId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        mergeRankedCandidates(candidates, fusionScores, semanticCandidates, 1.15);

        List<RelevanceClause> relevance = relevanceClauses(normalizedKeyword);
        List<KnowledgeSearchResult> ranked = candidates.values().stream()
                // Semantic candidates already passed that retriever's own gate. Do not turn
                // a lexical fix into an exact-word requirement for semantic paraphrases.
                .filter(result -> semanticIds.contains(result.getChunkId()) || relevant(result, relevance))
                .collect(Collectors.toCollection(ArrayList::new));

        CorpusStats stats = computeCorpusStats(ranked, terms);
        ranked.forEach(result -> result.setScore(
                rerank(result, normalizedKeyword, terms, stats)
                        + fusionScores.getOrDefault(result.getChunkId(), 0.0) * 100
        ));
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

        List<KnowledgeSearchResult> selected = diversify(ranked, relevance);
        enrichWithNeighbors(selected);
        return selected;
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
                        if (current.getChunkIndex() == null && candidate.getChunkIndex() != null) {
                            current.setChunkIndex(candidate.getChunkIndex());
                        }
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

        // Fill remaining budget with MMR-style near-duplicate suppression (3-gram Jaccard >= 0.72 skipped)
        List<KnowledgeSearchResult> deferredNearDuplicates = new ArrayList<>();
        for (KnowledgeSearchResult result : ranked) {
            if (selected.size() == SEARCH_LIMIT) break;
            if (selected.contains(result)) continue;
            int currentCount = documentCounts.getOrDefault(result.getDocumentId(), 0);
            if (currentCount >= MAX_CHUNKS_PER_DOCUMENT) {
                continue;
            }
            if (isNearDuplicate(result, selected)) {
                deferredNearDuplicates.add(result);
                continue;
            }
            selected.add(result);
            documentCounts.put(result.getDocumentId(), currentCount + 1);
        }

        // If distinct documents were scarce, allow deferred results from distinct documents to avoid underfilling
        for (KnowledgeSearchResult result : deferredNearDuplicates) {
            if (selected.size() == SEARCH_LIMIT) break;
            int currentCount = documentCounts.getOrDefault(result.getDocumentId(), 0);
            if (currentCount >= MAX_CHUNKS_PER_DOCUMENT) continue;
            // Never duplicate two near-identical chunks from the same document
            if (currentCount > 0) continue;
            selected.add(result);
            documentCounts.put(result.getDocumentId(), currentCount + 1);
        }

        // Topic coverage determines which results are retained; relevance determines their order.
        selected.sort(Comparator.comparingInt(ranked::indexOf));
        return selected;
    }

    private void enrichWithNeighbors(List<KnowledgeSearchResult> selected) {
        if (selected == null || selected.isEmpty()) return;
        int limit = Math.min(NEIGHBOR_ENRICH_TOP_K, selected.size());
        for (int i = 0; i < limit; i++) {
            KnowledgeSearchResult item = selected.get(i);
            if (item == null || item.getDocumentId() == null || item.getChunkIndex() == null) continue;
            String currentContent = item.getContent();
            if (currentContent == null || currentContent.length() >= NEIGHBOR_ENRICH_TRIGGER_LEN) continue;
            int idx = item.getChunkIndex();
            List<KnowledgeChunk> neighbors;
            try {
                neighbors = chunkMapper.findNeighborChunks(item.getDocumentId(), Math.max(0, idx - 1), idx + 1);
            } catch (RuntimeException ignored) {
                continue;
            }
            if (neighbors == null || neighbors.size() <= 1) continue;
            String merged = mergeNeighborContent(neighbors, idx, currentContent);
            if (merged.length() > currentContent.length()) {
                item.setContent(merged);
            }
        }
    }

    private String mergeNeighborContent(List<KnowledgeChunk> neighbors, int targetIndex, String currentContent) {
        String prevText = null;
        String nextText = null;
        for (KnowledgeChunk chunk : neighbors) {
            if (chunk == null || chunk.getChunkIndex() == null || chunk.getContent() == null) continue;
            if (chunk.getChunkIndex() == targetIndex - 1) prevText = chunk.getContent().trim();
            else if (chunk.getChunkIndex() == targetIndex + 1) nextText = chunk.getContent().trim();
        }
        StringBuilder sb = new StringBuilder();
        int remaining = Math.max(0, NEIGHBOR_ENRICH_MAX_LEN - currentContent.length());
        if (prevText != null && !prevText.isEmpty() && remaining > 80) {
            String trimmedPrev = stripOverlapSuffix(prevText, currentContent);
            int take = Math.min(trimmedPrev.length(), Math.min(240, remaining / 2));
            if (take > 30) {
                String tail = trimmedPrev.substring(trimmedPrev.length() - take).trim();
                sb.append("…").append(tail).append("\n");
                remaining -= tail.length() + 2;
            }
        }
        sb.append(currentContent);
        if (nextText != null && !nextText.isEmpty() && remaining > 80) {
            String trimmedNext = stripOverlapPrefix(currentContent, nextText);
            int take = Math.min(trimmedNext.length(), Math.min(320, remaining));
            if (take > 30) {
                sb.append("\n").append(trimmedNext, 0, take).append(take < trimmedNext.length() ? "…" : "");
            }
        }
        return sb.toString();
    }

    private static String stripOverlapSuffix(String prev, String current) {
        int maxCheck = Math.min(120, Math.min(prev.length(), current.length()));
        for (int len = maxCheck; len >= 16; len--) {
            String probe = current.substring(0, len);
            if (prev.endsWith(probe)) {
                return prev.substring(0, prev.length() - len).trim();
            }
        }
        return prev;
    }

    private static String stripOverlapPrefix(String current, String next) {
        // Strip leading 【Title】 anchor on continuation chunk before overlap comparison
        String body = next.startsWith("【") && next.indexOf("】\n") > 0
                ? next.substring(next.indexOf("】\n") + 2)
                : next;
        int maxCheck = Math.min(120, Math.min(current.length(), body.length()));
        for (int len = maxCheck; len >= 16; len--) {
            String probe = body.substring(0, len);
            if (current.endsWith(probe)) {
                return body.substring(len).trim();
            }
        }
        return body;
    }

    private boolean isNearDuplicate(KnowledgeSearchResult candidate, List<KnowledgeSearchResult> selected) {
        if (selected.isEmpty()) return false;
        Set<String> candGrams = char3Grams(normalize(candidate.getContent()));
        if (candGrams.size() < 6) return false;
        for (KnowledgeSearchResult existing : selected) {
            Set<String> exGrams = char3Grams(normalize(existing.getContent()));
            if (exGrams.size() < 6) continue;
            if (jaccard(candGrams, exGrams) >= MMR_DUPLICATE_THRESHOLD) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> char3Grams(String text) {
        if (text == null || text.length() < 3) return Set.of();
        String compact = text.replace(" ", "");
        if (compact.length() < 3) return Set.of();
        Set<String> grams = new HashSet<>(compact.length());
        for (int i = 0; i <= compact.length() - 3; i++) {
            grams.add(compact.substring(i, i + 3));
        }
        return grams;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        int intersection = 0;
        Set<String> small = a.size() <= b.size() ? a : b;
        Set<String> large = a.size() <= b.size() ? b : a;
        for (String item : small) {
            if (large.contains(item)) intersection++;
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }

    private record CorpusStats(int docCount, double avgTitleLen, double avgContentLen, Map<String, Integer> docFreq) {}

    private CorpusStats computeCorpusStats(List<KnowledgeSearchResult> docs, List<String> terms) {
        int n = Math.max(1, docs.size());
        long totalTitle = 0;
        long totalContent = 0;
        Map<String, Integer> df = new HashMap<>();
        for (KnowledgeSearchResult doc : docs) {
            String title = normalize(doc.getTitle());
            String content = normalize(doc.getContent());
            String all = String.join(" ", title, normalize(doc.getCategory()), normalize(doc.getSourceDepartment()), content);
            totalTitle += title.length();
            totalContent += content.length();
            for (String term : terms) {
                if (all.contains(term)) {
                    df.merge(term, 1, Integer::sum);
                }
            }
        }
        double avgTitle = Math.max(12.0, (double) totalTitle / n);
        double avgContent = Math.max(120.0, (double) totalContent / n);
        return new CorpusStats(n, avgTitle, avgContent, df);
    }

    private double rerank(
            KnowledgeSearchResult result,
            String normalizedKeyword,
            List<String> terms,
            CorpusStats stats) {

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

        // Field-weighted BM25F scoring with smooth IDF & length normalization
        double bm25f = 0.0;
        double titleNorm = 1.0 - BM25_B + BM25_B * (Math.max(1, title.length()) / stats.avgTitleLen());
        double contentNorm = 1.0 - BM25_B + BM25_B * (Math.max(1, content.length()) / stats.avgContentLen());

        for (String term : terms) {
            if (term.isEmpty()) continue;
            int df = stats.docFreq().getOrDefault(term, 0);
            double idf = Math.log(1.0 + (stats.docCount() - df + 0.5) / (df + 0.5));
            double termWeight = normalizedKeyword.contains(term) ? 1.0 : 0.72;

            int tfTitle = countOccurrences(title, term, 4);
            int tfCat = countOccurrences(category, term, 2);
            int tfDept = countOccurrences(department, term, 2);
            int tfBody = countOccurrences(content, term, 8);

            double weightedTf = (tfTitle / titleNorm) * 3.0
                    + tfCat * 1.5
                    + tfDept * 1.25
                    + (tfBody / contentNorm) * 1.0;

            if (weightedTf > 0.0) {
                double saturated = (weightedTf * (BM25_K1 + 1.0)) / (weightedTf + BM25_K1);
                bm25f += termWeight * idf * saturated;
            }
        }

        score += bm25f * 0.85;
        score += coverage * 3.5;
        score += proximityBonus(content, terms, normalizedKeyword);
        score += recencyBoost(result);
        score += reviewStatusBoost(result);

        if (result.getSourceUrl() != null && !result.getSourceUrl().isBlank()) {
            score += 0.15;
            String source = result.getSourceUrl().toLowerCase(Locale.ROOT);
            if (source.contains("tsguas.edu.cn")) score += 0.55;
            else if (source.contains(".gov.cn")) score += 0.4;
        }

        return score;
    }

    private static int countOccurrences(String text, String term, int cap) {
        if (text.isEmpty() || term.isEmpty()) return 0;
        int count = 0;
        int idx = 0;
        while (count < cap && (idx = text.indexOf(term, idx)) >= 0) {
            count++;
            idx += term.length();
        }
        return count;
    }

    private static double proximityBonus(String content, List<String> terms, String normalizedKeyword) {
        if (content.isEmpty() || terms.size() < 2) return 0.0;
        List<Integer> positions = new ArrayList<>();
        for (String term : terms) {
            if (!normalizedKeyword.contains(term) || term.length() < 2) continue;
            int pos = content.indexOf(term);
            if (pos >= 0) positions.add(pos);
        }
        if (positions.size() < 2) return 0.0;
        positions.sort(Integer::compareTo);
        int closePairs = 0;
        for (int i = 1; i < positions.size(); i++) {
            if (positions.get(i) - positions.get(i - 1) <= 28) {
                closePairs++;
            }
        }
        return Math.min(1.2, closePairs * 0.35);
    }

    private double recencyBoost(KnowledgeSearchResult result) {
        LocalDateTime publishedAt = result.getPublishedAt();
        if (publishedAt == null) {
            return 0;
        }
        long ageDays = Math.max(0, ChronoUnit.DAYS.between(publishedAt, LocalDateTime.now()));
        String meta = Objects.toString(result.getTitle(), "") + " " + Objects.toString(result.getCategory(), "");
        if (EVERGREEN_PATTERN.matcher(meta).find()) {
            // Evergreen policies/guides decay slowly over 4 years so timeless rules aren't buried by news
            return Math.max(0.25, 0.65 - Math.min(ageDays, 1460) / 1460.0 * 0.40);
        }
        return Math.max(0, 0.75 - Math.min(ageDays, 730) / 730.0 * 0.75);
    }

    private double reviewStatusBoost(KnowledgeSearchResult result) {
        if (result.getReviewedAt() == null) return 0.0;
        KnowledgeFreshness.ReviewStatus status = result.getReviewStatus();
        if (status == KnowledgeFreshness.ReviewStatus.CURRENT) return 0.40;
        if (status == KnowledgeFreshness.ReviewStatus.DUE) return -0.15;
        return 0.0;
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
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        // 1. Identify topics across the whole question before an introductory clause consumes the budget.
        CAMPUS_TOPICS.stream().filter(keyword::contains)
                .sorted(Comparator.comparingInt(keyword::indexOf))
                .limit(MAX_QUERY_TERMS)
                .forEach(terms::add);

        // 2. Preserve specific actions/nouns anywhere in the question before synonym expansion consumes budget.
        List<String> fragments = java.util.Arrays.stream(QUESTION_CLAUSE.split(keyword))
                .flatMap(clause -> queryFragments(clause).stream()).distinct().toList();
        for (String fragment : fragments) {
            if (terms.size() >= MAX_QUERY_TERMS) break;
            if (fragment.length() <= 32) terms.add(fragment);
        }

        // 3. Controlled synonym expansion (up to 2 highest-priority aliases per matched group)
        for (List<String> group : CAMPUS_SYNONYMS) {
            if (terms.size() >= MAX_QUERY_TERMS) break;
            if (group.stream().anyMatch(keyword::contains)) {
                int added = 0;
                for (String synonym : group) {
                    if (terms.size() >= MAX_QUERY_TERMS || added >= 2) break;
                    if (terms.add(synonym)) {
                        added++;
                    }
                }
            }
        }

        // 4. Space-delimited tokens
        List<String> tokens = List.of(keyword.split(" ")).stream()
                .filter(token -> token.length() >= 2).toList();
        for (String token : tokens) {
            if (token.length() <= 32 && terms.size() < MAX_QUERY_TERMS) {
                terms.add(token);
            }
        }

        // 5. Meaningful Han bigrams from extracted fragments
        int maxLength = fragments.stream().mapToInt(String::length).max().orElse(0);
        for (int index = 0; index < maxLength - 1 && terms.size() < MAX_QUERY_TERMS; index++) {
            for (String fragment : fragments) {
                if (index + 2 > fragment.length()) continue;
                String pair = fragment.substring(index, index + 2);
                if (HAN_PAIR.matcher(pair).matches() && !CONTEXT_TERMS.contains(pair)) terms.add(pair);
                if (terms.size() >= MAX_QUERY_TERMS) break;
            }
        }

        if (terms.isEmpty()) {
            terms.add(keyword);
        }

        return terms.stream()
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
