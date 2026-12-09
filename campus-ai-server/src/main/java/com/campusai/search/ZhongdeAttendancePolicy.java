package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

/** References from the Student Affairs Office's public September 2025 compilation. */
public final class ZhongdeAttendancePolicy {
    private static final String HANDBOOK = "https://xsgz.tsguas.edu.cn/__local/5/5B/29/FFA266AA8175242C2F0B0E5FE8A_253DA1B3_431056.pdf";
    public static final WebSearchResult UNDERGRADUATE_ASSESSMENT = handbook("本科 · 课程考核与成绩管理办法 第五至七条", 77);
    public static final WebSearchResult VOCATIONAL_ASSESSMENT = handbook("高职 · 学籍管理规定 第十五条", 54);

    private ZhongdeAttendancePolicy() {}

    public static WebSearchResult handbook(String title, int page) {
        return new WebSearchResult(title + "（学校 2025 年制度汇编）", HANDBOOK + "#page=" + page,
                "", "2025-09-15", WebSearchResult.Evidence.OFFICIAL_ARTICLE);
    }
}
