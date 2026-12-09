package com.campusai.service.impl;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** An explicit request to read numbered sources from the preceding assistant reply. */
record PreviousSourceQuestion(List<Reference> references, boolean only, String focus) {
    record Reference(boolean web, int number) {
        String name() { return (web ? "网络" : "资料") + number; }
        String label() { return "[" + name() + "]"; }
    }

    private static final String SOURCE = "[\\[【]?(资料|网络)\\h*([0-9]{1,3}|[一二三四五六七八九])(?![0-9])[\\]】]?";
    private static final Pattern START = Pattern.compile(
            "^\\h*(?:(?:不要联网|别联网|不联网|无需联网|不用联网|别上网|不要搜索|只用知识库|仅用知识库|只用本地资料|仅用本地资料)[\\h,，、:：]+)?"
                    + "(?:请\\h*)?(只|仅|就)?\\h*(?:(?:按照|按|根据|看看|看|用|参考|依据|对照)\\h*)?"
                    + "(?:你\\h*)?(?:刚才|上一条|上条|上一次)(?:(?:回复|回答|答复|引用|给出|提到|的|里|中)\\h*){0,10}"
                    + SOURCE);
    private static final Pattern NEXT = Pattern.compile("\\h*(?:和|与|以及|及|、|，|,)\\h*" + SOURCE);

    static Optional<PreviousSourceQuestion> parse(String question) {
        if (question.length() > 500) return Optional.empty();
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        var head = START.matcher(normalized);
        if (!head.find()) return Optional.empty();
        var references = new LinkedHashSet<Reference>();
        references.add(new Reference("网络".equals(head.group(2)), position(head.group(3))));
        int end = head.end();
        var next = NEXT.matcher(normalized);
        while (next.region(end, normalized.length()).lookingAt()) {
            references.add(new Reference("网络".equals(next.group(1)), position(next.group(2))));
            end = next.end();
        }
        String focus = normalized.substring(end).replaceFirst("^[\\h,，、:：。]*(?:里的?|中的?)?[\\h,，、:：]*", "").strip();
        return Optional.of(new PreviousSourceQuestion(List.copyOf(references), head.group(1) != null, focus));
    }

    List<Integer> positions() {
        return references.stream().filter(reference -> !reference.web()).map(Reference::number).toList();
    }

    List<Integer> webPositions() {
        return references.stream().filter(Reference::web).map(Reference::number).toList();
    }

    List<Reference> replyOrder() {
        var order = new ArrayList<Reference>(references.size());
        int local = 0;
        int web = 0;
        for (var reference : references) {
            order.add(reference.web() ? new Reference(true, ++web) : new Reference(false, ++local));
        }
        return order;
    }

    private static int position(String text) {
        int chinese = "一二三四五六七八九".indexOf(text);
        return chinese >= 0 ? chinese + 1 : Integer.parseInt(text);
    }

    String scopeInstruction() {
        var order = replyOrder();
        var mappings = new ArrayList<String>(order.size());
        for (int index = 0; index < order.size(); index++) {
            mappings.add("上一条的" + references.get(index).name() + "对应本轮" + order.get(index).label());
        }
        return "\n本轮只使用上一条回答中由用户指定且已核对的公开资料。"
                + String.join("，", mappings) + "。只用本轮编号标注出处。多份资料按用户指定的顺序逐项回答。"
                + "严格保留原文的「日前」「前」等时间限定，不把最后期限写成当天实施。"
                + "通知只规定某些人的任务时，只说明这些人要做什么。其他人的时间和个人结果没有依据时不推断。";
    }

    String modelQuestion() {
        String labels = replyOrder().stream().map(Reference::label)
                .collect(Collectors.joining("、"));
        return focus.isBlank() ? "请说明" + labels + "的主要内容。" : "请按" + labels + "回答：" + focus;
    }

    String unavailableMessage() {
        var names = references.stream().map(Reference::name).toList();
        if (names.size() == 1) return "上一条回答里的" + names.get(0) + "现在无法核对。";
        return "上一条回答里的" + String.join("、", names) + "没能全部核对。";
    }
}
