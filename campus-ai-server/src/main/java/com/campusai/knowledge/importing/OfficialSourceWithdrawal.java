package com.campusai.knowledge.importing;

import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class OfficialSourceWithdrawal {
    private static final Pattern NOTICE = Pattern.compile(
            "(?:已(?:撤销|撤回)的内容|(?:该|此)(?:内容|文章|通知|公告|页面|信息)已(?:经)?(?:被)?(?:撤销|撤回|下线|删除))[。.!！]?");

    private OfficialSourceWithdrawal() {}

    public static boolean isNotice(String text) {
        return text != null && NOTICE.matcher(text.strip()).matches();
    }

    static void requireAvailable(Document page) {
        String body = page.body().text().strip();
        if (isNotice(body) || (body.isEmpty() && isNotice(page.title()))) {
            throw new Confirmed(body.isEmpty() ? page.title().strip() : body);
        }
    }

    static final class Confirmed extends ResponseStatusException {
        private final String notice;

        Confirmed(String notice) {
            super(HttpStatus.GONE, "官网明确声明撤销该页面");
            this.notice = notice;
        }

        String notice() { return notice; }
    }
}
