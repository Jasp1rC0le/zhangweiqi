package com.campusai.ai;

import static com.campusai.teaching.ClassCheckInService.LOCATION_RADIUS_METERS;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Published Campthink instructions for standalone classroom check-in questions. */
public final class ClassCheckInHelp {
    private static final String CHECK_IN = "\n\n[打开课堂签到](/class-check-in)";
    private static final String RECORDS = "\n\n[查看本人考勤](/zhongde-attendance?view=STUDENT&self=1)";
    private static final String HOW = "(?:怎么|如何|怎样)";
    private static final String WHAT_TO_DO = "(?:[,。]?(?:怎么办|怎么处理|如何处理|怎么解决))?";

    private record Topic(Pattern question, String reply) {
        Topic(String question, String reply) {
            this(Pattern.compile(question), reply);
        }
    }

    private static final List<Topic> TOPICS = List.of(
            new Topic("(?:课堂签到|扫码签到|签到)?(?:二维码|签到码|课堂码)(?:显示)?(?:已经?|已)?(?:过期|失效)了?"
                    + WHAT_TO_DO + "|(?:扫了|扫到)(?:过期的)?(?:签到码|课堂码)(?:显示)?过期" + WHAT_TO_DO,
                    "课堂码过期后，请扫老师现场展示的最新码。刚提交过时，先在本人考勤核对本节结果。" + CHECK_IN + RECORDS),
            new Topic("(?:(?:提示|显示|为什么)?(?:这台|这部|这个|当前|此|我的)?)?(?:签到设备|设备|浏览器|手机)"
                    + "(?:已(?:经)?|被)(?:经)?绑定(?:了)?(?:另一位学生|其他学生|其他人|别人|他人|别的学生|其他账号)?"
                    + WHAT_TO_DO
                    + "|(?:课堂签到)?同一(?:台|部|个)?(?:手机|设备|浏览器)(?:能不能|可以|能|能否)(?:给|替|为)"
                    + "(?:两个人|两个账号|两位学生|其他人|别人|多个账号)签到",
                    "同一浏览器的签到凭据只绑定一位学生。请用本人设备签到，或请任课教师现场核对点名。" + RECORDS),
            new Topic("(?:课堂签到|签到)?(?:提示|显示)?(?:本轮)?已有(?:其他)?(?:浏览器|设备)等待核验" + WHAT_TO_DO,
                    "若刚换手机，在新手机上进入「账户与安全 → 登录会话」，确认「退出其他会话」。"
                            + "返回课堂签到，按老师本轮的要求重新验证，把新 6 位核验码当面出示给老师。" + CHECK_IN),
            new Topic("(?:签到时)?(?:为什么)?(?:提示|显示)?等待老师核验(?:设备|浏览器)" + WHAT_TO_DO
                    + "|(?:课堂)?(?:签到)?设备核验码(?:怎么用|在哪里|在哪儿|是什么)?"
                    + "|(?:课堂签到)?设备核验码(?:已)?过期(?:了)?" + WHAT_TO_DO
                    + "|(?:我)?(?:换了|更换)(?:手机|浏览器)(?:后)?(?:怎么签到|如何签到|签到要核验)",
                    "首次用新浏览器或换手机时，按本轮提示完成签到验证，再把页面上的 6 位核验码当面出示给任课老师。"
                            + "核验码过期后，如果签到还在进行，请按页面提示重新签到。"
                            + "老师在考勤页的本课次点「核验设备」，输入这组码后核对姓名和学号。确认后，本次签到会登记，这个浏览器成为你的当前签到设备。" + CHECK_IN + RECORDS),
            new Topic("(?:重新关联|重绑|改绑)(?:了)?(?:学籍|考勤账号)(?:后)?(?:怎么签到|如何签到|为什么要重新核验|怎么核验)",
                    "重新关联学籍后，课堂签到需要重新核验浏览器。用已绑定学籍的账号提交本节签到，把页面上的核验码当面交给任课老师确认。" + CHECK_IN + RECORDS),
            new Topic("(?:签到)?设备(?:核验|验证)(?:显示)?(?:失败|未通过|不可用|暂不可用|不通过)" + WHAT_TO_DO
                    + "|(?:扫码|课堂|上课)?签到(?:时)?(?:无法|不能)(?:核验设备|读取签到密钥)" + WHAT_TO_DO
                    + "|无法读取签到密钥" + WHAT_TO_DO,
                    "回到原来签到的浏览器，允许网站保存站点数据，再点「重新核验」。仍无法核验时，请任课教师点名。"
                            + CHECK_IN),
            new Topic("(?:签到|课堂签到|扫码签到|扫一扫)(?:时)?(?:相机(?:权限)?(?:被拒绝|拒绝|打不开|不可用|未授权)"
                    + "|(?:未获|没给|没有)相机权限)" + WHAT_TO_DO
                    + "|(?:扫码|课堂)签到(?:时)?(?:怎么|如何)打开相机权限",
                    "请在系统浏览器允许相机权限后重开「扫一扫」。也可先用微信扫一扫打开签到页，再使用页面上的「扫一扫」。"
                            + CHECK_IN),
            new Topic("(?:位置签到|定位签到|扫码定位|扫码并定位|签到定位|签到时定位)"
                    + "(?:失败|一直失败|精度不足|没权限|超时|不准)" + WHAT_TO_DO
                    + "|" + HOW + "(?:做|用)?(?:位置|定位)签到|(?:位置|定位)签到" + HOW + "(?:用|签|操作|做)",
                    "到老师上课的位置附近。扫码并定位时，先扫老师的最新课堂码。"
                            + "点「定位并签到」并允许定位。精度不足时，可靠近窗边再试，或请老师核对点名。" + CHECK_IN),
            new Topic(HOW + "(?:用)?扫码签到"
                    + "|" + HOW + "用微信扫一扫签到|扫码签到" + HOW + "(?:签|签到|用|操作)"
                    + "|(?:签到)?扫一扫(?:在哪儿?|在哪里)|(?:在哪儿?|在哪里)扫码签到",
                    "老师发起后，在课堂签到点「扫一扫」，把老师展示的最新课堂码放进取景框。"
                            + "保持对准直到二维码更新，随后点「定位并签到」，通过课堂 " + LOCATION_RADIUS_METERS + " 米范围核验后才会登记。"
                            + "定位不准时，可以请任课老师现场点名。" + CHECK_IN),
            new Topic(HOW + "(?:课堂|上课)?签到|(?:课堂|上课)?签到" + HOW + "(?:签|签到|用|操作)",
                    "老师发起后，打开课堂签到选择本节课，按提示扫码、定位、连手势或输入课堂密码。"
                            + "自助签到需通过 " + LOCATION_RADIUS_METERS + " 米范围核验。提交后，可在本人考勤核对结果。" + CHECK_IN),
            new Topic(HOW + "(?:用)?(?:手势|密码)签到|(?:手势|密码)签到" + HOW + "(?:签|用|操作)"
                    + "|(?:课堂)?签到密码(?:在哪儿?(?:看|找)?|在哪里(?:看|找)?|是多少|是什么)"
                    + "|(?:忘了|忘记了?)(?:课堂)?签到密码" + WHAT_TO_DO,
                    "选中本节课，按老师给的顺序连点手势，或输入老师展示的 6 位签到密码。"
                            + "然后点「定位并签到」，系统会核验 " + LOCATION_RADIUS_METERS + " 米范围。"
                            + CHECK_IN),
            new Topic("(?:我)?(?:错过了?|忘了|忘记了?|没赶上)(?:这节课|本节课|课堂|上课)?签到" + WHAT_TO_DO
                    + "|(?:课堂|本轮|这轮)?签到(?:已经?|已)?结束了?(?:[,。]?(?:怎么补签|怎么办|还能补签|可以补签|能补签))"
                    + "|(?:课堂|本节课)?签到失败[,。]?(?:还能|能不能|能否|能|可以)补签",
                    "先在本人考勤核对本节状态。签到结束后，学生无法自行提交该轮，请任课教师核对并按流程处理。" + RECORDS)
    );

    private ClassCheckInHelp() {}

    public static String answer(String question) {
        if (question == null || question.length() > 100) return null;
        String text = Normalizer.normalize(question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Z}「」“”\"]+", "").replaceFirst("^(?:请问|麻烦问一下),?", "")
                .replaceFirst("^(?:campthink(?:\\.cn)?|本站|本平台|这个网站)(?:的)?", "")
                .replaceFirst("[。?!吗呢]+$", "");
        for (Topic topic : TOPICS) {
            if (topic.question().matcher(text).matches()) return topic.reply();
        }
        return null;
    }
}
