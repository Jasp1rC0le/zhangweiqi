package com.campusai.knowledge;

import java.net.URI;
import java.util.Set;

public enum EmploymentDirectory {
    RECRUITING("在线招聘", "/module/onlines?menu_id=28875"),
    CAMPUS_TALKS("校内宣讲会", "/module/careers?menu_id=28875"),
    OFF_CAMPUS_TALKS("校外宣讲会", "/module/careers?type=outer&menu_id=28875"),
    JOB_FAIRS("双选会", "/module/jobfairs?type=2&menu_id=28875"),
    ANNOUNCEMENTS("就业公告", "/module/news?type_id=13345&menu_id=28872");

    private static final String HOST = "tsguas.bysjy.com.cn";
    private static final Set<String> HOME_PATHS = Set.of("", "/", "/index");
    public static final String TITLE = "天津中德应用技术大学就业信息网";
    private final String label;
    private final String path;

    EmploymentDirectory(String label, String path) {
        this.label = label;
        this.path = path;
    }

    public String label() { return label; }
    public String url() { return "https://" + HOST + path; }
    public String sourceLine() { return label + "：" + url(); }

    public static boolean isHome(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && HOST.equalsIgnoreCase(uri.getHost())
                && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                && uri.getRawQuery() == null && HOME_PATHS.contains(uri.getRawPath());
    }
}
