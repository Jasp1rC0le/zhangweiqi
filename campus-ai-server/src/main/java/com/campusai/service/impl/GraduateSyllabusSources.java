package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** The 2027 school notice identifies the files. Its attachment index cannot establish their contents. */
final class GraduateSyllabusSources {
    private static final String NOTICE = "https://kjc.tsguas.edu.cn/info/1096/1758.htm";
    private static final String ELECTRICAL = "801电工学2027年考试大纲.pdf";
    private static final String MECHANICAL = "803机械原理与机械设计2027年考试大纲.pdf";
    private static final LocalDate FIRST_PUBLISHED = LocalDate.of(2026, 9, 22);
    private static final LocalDate LAST_EXAM = LocalDate.of(2026, 12, 20);
    private static final Pattern SCHOOL = Pattern.compile("中德|本校|我们学校");
    private static final Pattern EXAM = Pattern.compile("考研|研考|硕士研究生招生考试|研究生(?:招生)?考试|初试自命题");
    private static final Pattern OUTLINE = Pattern.compile("大纲|考查范围|考试范围|题型|参考书|参考教材");
    private static final Pattern ELSEWHERE = Pattern.compile("外校|其他学校|别的学校|其他院校|复试|加试|专升本|对比|比较|统考大纲");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(20\\d{2})(?!\\d)\\s*(?:年)?(?<winter>\\s*12月)?");
    private static final Pattern SUBJECT_CODE = Pattern.compile("(?<!\\d)(?!20\\d{2}(?!\\d))\\d{3,4}(?!\\d)");
    private static final Pattern ELECTRICAL_SUBJECT = Pattern.compile("(?<!\\d)801(?!\\d)|电工学");
    private static final Pattern MECHANICAL_SUBJECT = Pattern.compile("(?<!\\d)803(?!\\d)|机械原理与机械设计");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那(?:么)?[，,\\s]*|还有[，,\\s]*|该科的|它的)?"
            + "(?:(?:801(?:\\s*电工学)?|803(?:\\s*机械原理与机械设计)?|电工学|机械原理与机械设计)\\s*的?)?"
            + "(?:考试大纲|大纲|参考书和题型|题型和参考书|考查范围|考试范围|题型|参考书|参考教材)"
            + "(?:呢|是什么|有哪些|怎么查|在哪下载|去哪下载)?[？?。！!]*$");

    private GraduateSyllabusSources() {}

    static Optional<CampusSourcesReply> answer(String question, List<AiMessage> history, LocalDate today,
                                               Supplier<Boolean> schoolApplies,
                                               Function<String, List<KnowledgeSearchResult>> search) {
        String text = normalize(question);
        String subject;
        if (matchesCurrentNotice(text, today)) {
            subject = attachment(text);
        } else {
            if (text.length() > 90 || !FOLLOW_UP.matcher(text).matches() || history.size() < 2) return Optional.empty();
            AiMessage last = history.get(history.size() - 1);
            AiMessage previous = history.get(history.size() - 2);
            String context = normalize(previous.getContent());
            if (!"assistant".equals(last.getRole()) || last.getId() == null || !"user".equals(previous.getRole())
                    || !matchesCurrentNotice(context, today)) return Optional.empty();
            subject = attachment(text);
            if (subject == null) subject = attachment(context);
        }
        if (!schoolApplies.get()) return Optional.empty();
        String files = subject == null ? "《" + ELECTRICAL + "》和《" + MECHANICAL + "》" : "《" + subject + "》";
        return search.apply("天津中德 2027 考研初试自命题大纲 801电工学 803机械原理与机械设计").stream()
                .filter(source -> NOTICE.equals(source.getSourceUrl()))
                .filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(source -> source.getContent().contains(ELECTRICAL) && source.getContent().contains(MECHANICAL)
                        && source.getContent().contains("附件正文暂未核实"))
                .findFirst().map(source -> CampusSourcesReply.noticeHandoff(
                        "天津中德 2027 年考研初试自命题大纲在科技与研究生处 2026 年 9 月 22 日公告的附件区。"
                                + "对应文件为" + files + "。附件正文暂未核实，考查范围、题型和参考书请核对学校原附件。",
                        List.of(source), List.of()));
    }

    private static boolean matchesCurrentNotice(String text, LocalDate today) {
        if (text.length() > 180 || today.isBefore(FIRST_PUBLISHED) || !SCHOOL.matcher(text).find()
                || !EXAM.matcher(text).find() || !OUTLINE.matcher(text).find() || ELSEWHERE.matcher(text).find()) return false;
        var codes = SUBJECT_CODE.matcher(text);
        while (codes.find()) if (!"801".equals(codes.group()) && !"803".equals(codes.group())) return false;
        var years = YEAR.matcher(text);
        boolean explicit = false;
        while (years.find()) {
            int value = Integer.parseInt(years.group(1));
            if (years.group("winter") != null) value++;
            if (value != 2027) return false;
            explicit = true;
        }
        return explicit || !today.isAfter(LAST_EXAM);
    }

    private static String attachment(String text) {
        boolean electrical = ELECTRICAL_SUBJECT.matcher(text).find();
        boolean mechanical = MECHANICAL_SUBJECT.matcher(text).find();
        return electrical == mechanical ? null : electrical ? ELECTRICAL : MECHANICAL;
    }

    private static String normalize(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC).strip();
    }
}
