package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.util.Arrays;
import java.util.Optional;

/** Names of public pages checked on the issuing department's website. */
public enum OfficialWebDestination {
    STUDENT_AWARDS("https://xsgz.tsguas.edu.cn/xsgl1/xsjl.htm", "学生奖励"),
    STUDENT_AID("https://xsgz.tsguas.edu.cn/xsgl1/xszk.htm", "学生助困"),
    ACADEMIC_OFFICE("https://jwc.tsguas.edu.cn/", "教务处 · 教务管理平台入口"),
    ACADEMIC_NOTICES("https://jwc.tsguas.edu.cn/index/tzgg.htm", "教务处通知公告"),
    FITNESS_NOTICES("https://tyjxb.tsguas.edu.cn/index/tzcs1.htm", "体育教学部体质测试通知"),
    SCHOOL_ADMISSIONS("https://zs.tsguas.edu.cn/", "学校招生信息网"),
    AID_EDUCATION("https://www.tsguas.edu.cn/xsgz/zzyr.htm", "资助育人");

    private final String url;
    private final String title;

    OfficialWebDestination(String url, String title) {
        this.url = url;
        this.title = title;
    }

    public String url() {
        return url;
    }

    public String title() {
        return title;
    }

    public static Optional<OfficialWebDestination> find(String url) {
        if (url == null) return Optional.empty();
        String secureUrl = url.startsWith("http://") ? "https://" + url.substring("http://".length()) : url;
        return Arrays.stream(values()).filter(destination -> destination.url.equals(secureUrl)).findFirst();
    }

    public WebSearchResult link() {
        return new WebSearchResult(title, url, "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    }
}
