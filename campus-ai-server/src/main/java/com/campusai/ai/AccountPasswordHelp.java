package com.campusai.ai;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Routes standalone questions about Campthink credentials before campus reference lookup. */
public final class AccountPasswordHelp {
    private static final Pattern SITE = Pattern.compile(
            "(?:campthink(?:\\.cn)?(?:网站|账号|账户)?|本站|本网站|本平台|这个网站|这个平台|站内)(?:的)?");
    private static final String PASSWORD = "(?:我的?|自己的)?(?:(?:登录|账号|账户)(?:的)?)?(?:初始)?密码";
    private static final Pattern VALUE = Pattern.compile(
            "(?:告诉我|帮我查(?:一下)?|查(?:一下)?|查看|查询)?" + PASSWORD + "(?:是?(?:多少|什么|啥))?");
    private static final Pattern FORGOT = Pattern.compile(
            "我?(?:忘了|忘记了?|不记得)" + PASSWORD + "了?(?:[,。]?(?:怎么办|怎么找回))?"
            + "|" + PASSWORD + "(?:忘了|忘记了?|怎么找回|如何找回|怎么重置)(?:[,。]?(?:怎么办|怎么找回))?");
    private static final Pattern RESET = Pattern.compile(
            "(?:我想|我要|帮我|怎么|如何|在哪|在哪里)?(?:找回|重置)" + PASSWORD + "(?:在哪|在哪里|入口在哪)?");
    private static final Pattern CHANGE = Pattern.compile(
            "(?:我想|我要|怎么|如何|在哪|在哪里)?(?:改|修改|更改|变更)" + PASSWORD
            + "|" + PASSWORD + "(?:怎么|如何|在哪|在哪里)(?:改|修改|更改)");
    private static final String BIND_EMAIL = "(?:绑定|更换|添加)(?:找回|验证)?邮箱";
    private static final Pattern EMAIL_SETUP = Pattern.compile(
            "(?:我想|我要|怎么|如何|可以|能不能)?(?:登录后)?" + BIND_EMAIL
            + "(?:(?:怎么|如何)(?:操作|验证|确认)|(?:还)?(?:要|需要)(?:输入|填写)?(?:当前|登录)?密码)?"
            + "|(?:找回邮箱|邮箱)(?:怎么|如何)(?:绑定|更换|验证)|邮箱绑定(?:在哪|在哪里)?");
    private static final Pattern REGISTRATION_EMAIL = Pattern.compile(
            "注册(?:时|的时候|账号时)(?:可以|能|能不能|是否可以)?(?:一起|同时|就)?绑定(?:找回)?邮箱");
    private static final String NOT_RECEIVED = "(?:一直)?(?:没收到|没有收到|未收到|收不到)";
    private static final String VERIFY_MAIL = "(?:(?:绑定)?邮箱(?:的)?)?验证(?:邮件|链接)";
    private static final String RESET_MAIL = "(?:(?:找回|重置)密码(?:发的|的)?邮件|(?:密码重置|重置)邮件|密码重置链接)";
    private static final String HELP_END = "(?:[,。]?(?:怎么办|怎么重发|怎么重新发送))?";
    private static final Pattern VERIFICATION_NOT_RECEIVED = Pattern.compile(
            "(?:我)?(?:" + NOT_RECEIVED + VERIFY_MAIL + "|" + VERIFY_MAIL + NOT_RECEIVED
            + "|" + BIND_EMAIL + "[,。]?" + NOT_RECEIVED + "(?:验证)?邮件)" + HELP_END);
    private static final Pattern RESET_NOT_RECEIVED = Pattern.compile(
            "(?:我)?(?:" + NOT_RECEIVED + RESET_MAIL + "|" + RESET_MAIL + NOT_RECEIVED
            + "|(?:找回密码|重置密码|忘记密码|忘了密码)[,。]?" + NOT_RECEIVED + "邮件)" + HELP_END);
    private static final Pattern STUDENT_NUMBER_PASSWORD = Pattern.compile(
            "(?:用|通过)?学号(?:登录|登陆)(?:时)?的?(?:应该|要)?(?:用|填|输入)?(?:哪个|什么|啥)?密码(?:是?(?:哪个|什么|啥))?");
    private static final String EMAIL_SETTINGS = "[找回邮箱](/account#security)";
    private static final String VERIFY_LINK = "收到邮件后，请在 30 分钟内打开验证链接。设置页显示「已绑定」后即可用于找回密码。";
    private static final String RESET_STEPS =
            "打开[找回密码](/forgot-password)，填写已验证的找回邮箱，再通过邮件里的链接设置新密码。";
    private static final String CHANGE_STEPS =
            "打开[账户设置的修改密码](/account#password-security)，用当前密码确认后设置新密码。";
    private static final String CLARIFY = "你指的是 Campthink、教务系统，还是校园卡？如果是 Campthink，";

    private AccountPasswordHelp() {}

    public static String answer(String question) {
        if (question.length() > 80) return null;
        String compact = Normalizer.normalize(question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "").replaceFirst("^(?:请问|麻烦问一下),?", "")
                .replaceFirst("[。?!吗呢]+$", "");
        var site = SITE.matcher(compact);
        boolean namedSite = site.find();
        String request = namedSite ? site.replaceAll("") : compact;
        if (VERIFICATION_NOT_RECEIVED.matcher(request).matches()) {
            return "如果等的是 Campthink 的绑定验证邮件，请先检查垃圾邮件，到" + EMAIL_SETTINGS
                    + "核对地址并重新发送。页面提示重新登录时，登录后再发。" + VERIFY_LINK;
        }
        if (RESET_NOT_RECEIVED.matcher(request).matches()) {
            return "如果等的是 Campthink 的密码重置邮件，请检查垃圾邮件，并在[找回密码](/forgot-password)核对已验证的找回邮箱后重新申请。"
                    + "收到后请在 20 分钟内打开最新的重置链接。";
        }
        if (EMAIL_SETUP.matcher(request).matches()) {
            return "登录 Campthink 后，打开" + EMAIL_SETTINGS + "，填写邮箱并发送验证邮件。" + VERIFY_LINK;
        }
        if (REGISTRATION_EMAIL.matcher(request).matches()) {
            return "注册 Campthink 时，可以选填找回邮箱。" + VERIFY_LINK + "注册后也可在" + EMAIL_SETTINGS + "添加。";
        }
        if (STUDENT_NUMBER_PASSWORD.matcher(request).matches()) {
            return "在 Campthink 选择「学号」登录时，填写本人学号和学校的教务系统密码。使用学号登录前需关联学籍。";
        }
        String opening = namedSite ? "" : CLARIFY;
        if (VALUE.matcher(request).matches()) {
            return "我看不到你的密码。" + opening + RESET_STEPS;
        }
        if (FORGOT.matcher(request).matches() || RESET.matcher(request).matches()) {
            return opening + RESET_STEPS;
        }
        if (CHANGE.matcher(request).matches()) {
            return opening + CHANGE_STEPS + "忘记当前密码时，可通过[找回密码](/forgot-password)重置。";
        }
        return null;
    }
}
