package com.campusai.service.impl;

import com.campusai.search.WebSearchOutcome;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;

import java.util.function.Consumer;
import java.util.regex.Pattern;

final class WebLookupAnswer {
    private static final int PREFIX_LIMIT = 240;
    private static final String PAUSE = "，,。；;！？!?\r\n";
    // Only a direct opening claim about the assistant's own web access is corrected.
    private static final Pattern ACCESS_DENIAL = Pattern.compile(
            "^\\s{0,24}(?<emphasis>\\*{0,2})(?:作为[^，,。！？\\r\\n]{1,18}[，,]\\s{0,4})?"
            + "(?:我(?:这边|这里)?|本助手|这个助手)\\s{0,4}(?:(?:当前|目前|现在|暂时|本身|确实|并)\\s{0,2}){0,3}"
            + "(?:不具备|不支持|无法|不能|不可以|没法|没有办法|没有)\\s{0,4}"
            + "(?:(?:替你|帮你|为你|直接|实时|主动|自行|进行|使用)\\s{0,2}){0,4}"
            + "(?:访问互联网|浏览(?:外部)?网页|联网|上网|网页搜索|网络搜索)"
            + "(?:搜索|查找|查询|检索|核对|核验|查证|验证|查看|查)?"
            + "(?:的?(?:能力|权限|工具|功能))?\\k<emphasis>[ \\t]{0,4}(?:[" + PAUSE + "]|$)");

    private WebLookupAnswer() {}

    static String status(WebSearchOutcome lookup) {
        boolean original = lookup.sources().stream().anyMatch(WebSearchResult::hasOfficialBody);
        if (!original && lookup.sources().stream().anyMatch(source -> source.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX))
            return "这次已核对官网附件目录。";
        return switch (lookup.state()) {
            case UNAVAILABLE -> original ? "这次已直接核对官网原文。" : "本轮网页搜索暂不可用。";
            case PARTIAL -> original ? "已核对部分官网原文，另有网页未读到。" : "本轮部分网页检索未完成。";
            case COMPLETED -> original ? "这次已核对公开网页原文。"
                    : lookup.sources().isEmpty() ? "这次搜索没找到可用的网页资料。"
                    : "目前有可参考的网页入口，原文还需核对。";
            case NOT_RUN, UNREPORTED -> original ? "这次已核对公开网页原文。" : "";
        };
    }

    static String correctOpening(String answer, String status) {
        if (answer == null || status.isEmpty()) return answer;
        return replaceOpening(answer, status, true);
    }

    private static String replaceOpening(String answer, String status, boolean finished) {
        var match = ACCESS_DENIAL.matcher(answer).region(0, Math.min(answer.length(), PREFIX_LIMIT));
        if (!match.lookingAt()) return answer;
        boolean delimiter = atPause(answer, match.end());
        if (!delimiter && (!finished || match.end() < answer.length())) return answer;
        return status + (delimiter ? "\n\n" : "") + answer.substring(match.end());
    }

    private static boolean atPause(CharSequence input, int end) {
        return end > 0 && PAUSE.indexOf(input.charAt(end - 1)) >= 0;
    }

    static final class OpeningStream implements Consumer<String> {
        private final Consumer<String> downstream;
        private final String status;
        private StringBuilder opening = new StringBuilder();

        OpeningStream(Consumer<String> downstream, String status) {
            this.downstream = downstream;
            this.status = status;
        }

        @Override
        public void accept(String delta) {
            if (delta == null || delta.isEmpty()) return;
            if (opening == null) {
                downstream.accept(delta);
                return;
            }
            opening.append(delta);
            var match = ACCESS_DENIAL.matcher(opening);
            boolean ready = match.lookingAt() ? atPause(opening, match.end()) : !match.hitEnd();
            if (ready || opening.length() >= PREFIX_LIMIT) flush(false);
        }

        void finish() {
            if (opening != null) flush(true);
        }

        private void flush(boolean finished) {
            String text = replaceOpening(opening.toString(), status, finished);
            opening = null;
            if (!text.isEmpty()) downstream.accept(text);
        }
    }
}
