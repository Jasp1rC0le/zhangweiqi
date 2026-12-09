package com.campusai.service.impl;

import com.campusai.ai.ClassCheckInHelp;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClassCheckInHelpTest {
    @Test
    void scannerHelpGivesTheCurrentEntryAndExpiryRecovery() {
        assertThat(ClassCheckInHelp.answer("请问，Ｃａｍｐｔｈｉｎｋ 签到二维码过期怎么办？"))
                .contains("最新码", "核对本节结果", "(/class-check-in)", "(/zhongde-attendance?view=STUDENT&self=1)");
        assertThat(ClassCheckInHelp.answer("怎么用微信扫一扫签到？"))
                .contains("取景框", "直到二维码更新", "定位并签到", "20 米范围核验", "(/class-check-in)");
        assertThat(ClassCheckInHelp.answer("课堂签到怎么签到"))
                .contains("扫码、定位、连手势或输入课堂密码", "选择本节课", "(/class-check-in)");
        assertThat(ClassCheckInHelp.answer("扫码签到相机权限被拒绝怎么办"))
                .contains("系统浏览器允许相机权限", "微信扫一扫");
        assertThat(ClassCheckInHelp.answer("扫码并定位精度不足"))
                .contains("先扫老师的最新课堂码", "定位并签到", "靠近窗边", "老师核对点名");
    }

    @Test
    void deviceConflictUsesTheTeacherHandoffAndVerificationGivesRecovery() {
        assertThat(ClassCheckInHelp.answer("提示此浏览器已绑定另一位学生。"))
                .contains("只绑定一位学生", "任课教师现场核对", "(/zhongde-attendance?view=STUDENT&self=1)")
                .doesNotContain("重新核验");
        assertThat(ClassCheckInHelp.answer("同一台手机能给两个人签到吗"))
                .contains("同一浏览器", "本人设备");
        assertThat(ClassCheckInHelp.answer("签到设备核验失败怎么办"))
                .contains("原来签到的浏览器", "重新核验", "(/class-check-in)");
        assertThat(ClassCheckInHelp.answer("课堂签到提示本轮已有浏览器等待核验怎么办"))
                .contains("退出其他会话", "重新验证", "新 6 位核验码");
        assertThat(ClassCheckInHelp.answer("忘了课堂签到密码怎么办"))
                .contains("老师展示的 6 位签到密码", "定位并签到", "20 米范围");
        assertThat(ClassCheckInHelp.answer("本轮签到结束了，还能补签吗"))
                .contains("核对本节状态", "任课教师", "(/zhongde-attendance?view=STUDENT&self=1)");
    }

    @Test
    void personalRecordsSchoolRulesAndOtherServicesKeepTheirOwnRoutes() {
        for (String question : List.of("今天软件工程签到了吗", "上周三我有没有签到", "这节课还有谁待点名",
                "帮我把这节课补签成按时", "学校规定错过签到会处分吗", "学习通的签到二维码过期怎么办",
                "定位失败怎么办", "怎么扫码签到，另外我的考勤结果是什么", "密码签到 123456",
                "老师上一轮二维码签到多少人", "扫码帮我查同学考勤")) {
            assertThat(ClassCheckInHelp.answer(question)).as(question).isNull();
        }
    }
}
