package com.campusai.search;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** A question that includes exact public notice links supported by the official reader. */
public record ProvidedOfficialNotice(String focus, List<String> urls, int linkCount) {
    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s\\p{Z}<>\\[\\](){}\"“”《》【】。，、！？；]+");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[.,;]+$");
    private static final Pattern EMPTY_WRAPPER = Pattern.compile("<\\h*>|\\(\\h*\\)");

    public ProvidedOfficialNotice {
        urls = List.copyOf(urls);
    }

    public static Optional<ProvidedOfficialNotice> parse(String question) {
        if (!question.contains("://")) return Optional.empty();
        var links = new LinkedHashSet<String>();
        String focus = LINK.matcher(question).replaceAll(match -> {
            String url = TRAILING_PUNCTUATION.matcher(match.group()).replaceFirst("");
            links.add(OfficialWebArticleReader.cetPublicationUrl(url));
            return " ";
        });
        focus = EMPTY_WRAPPER.matcher(focus).replaceAll("").strip();
        var supported = links.stream().filter(OfficialWebResearchService::supportsProvidedNotice).toList();
        if (supported.isEmpty()) return Optional.empty();
        if (focus.isBlank()) focus = "请简要说明这些公告的主要内容。";
        return Optional.of(new ProvidedOfficialNotice(focus, supported, links.size()));
    }
}
