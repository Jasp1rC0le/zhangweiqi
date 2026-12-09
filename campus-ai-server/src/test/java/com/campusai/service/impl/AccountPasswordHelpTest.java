package com.campusai.service.impl;

import com.campusai.ai.AccountPasswordHelp;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AccountPasswordHelpTest {
    @Test
    void ambiguousPersonalQuestionsClarifyTheAccountBeforeOfferingRecovery() {
        for (String question : List.of("我的密码是多少", "请问，我的登录密码是什么？", "帮我找回密码")) {
            assertThat(AccountPasswordHelp.answer(question)).as(question)
                    .contains("你指的是 Campthink、教务系统，还是校园卡", "已验证的找回邮箱", "(/forgot-password)");
        }
        assertThat(AccountPasswordHelp.answer("我的密码是多少")).startsWith("我看不到你的密码。");
    }

    @Test
    void asksAboutTheNamedSiteAndUsesTheExistingActions() {
        assertThat(AccountPasswordHelp.answer("Ｃａｍｐｔｈｉｎｋ 密码忘了，怎么办？"))
                .contains("(/forgot-password)", "邮件里的链接").doesNotContain("你指的是");
        assertThat(AccountPasswordHelp.answer("怎么修改这个网站的登录密码？"))
                .contains("(/account#password-security)", "当前密码");
        assertThat(AccountPasswordHelp.answer("Campthink网站初始密码是什么"))
                .startsWith("我看不到你的密码。").contains("(/forgot-password)");
    }

    @Test
    void guidesStudentsToTheVerifiedEmailWorkflow() {
        for (String question : List.of("怎么绑定邮箱", "登录后绑定邮箱还要输入当前密码吗", "注册时可以绑定邮箱吗")) {
            assertThat(AccountPasswordHelp.answer(question)).as(question)
                    .contains("(/account#security)", "30 分钟", "验证链接", "已绑定");
        }
        assertThat(AccountPasswordHelp.answer("注册时可以绑定邮箱吗")).contains("选填");
    }

    @Test
    void distinguishesMissingVerificationFromMissingResetMail() {
        for (String question : List.of("Campthink 没收到邮箱验证邮件", "绑定邮箱没收到验证邮件", "邮箱验证邮件收不到")) {
            assertThat(AccountPasswordHelp.answer(question)).as(question)
                    .contains("(/account#security)", "垃圾邮件", "重新发送")
                    .doesNotContain("(/forgot-password)");
        }
        for (String question : List.of("找回密码的邮件没收到", "收不到重置密码邮件", "忘了密码，没收到邮件怎么办？")) {
            assertThat(AccountPasswordHelp.answer(question)).as(question)
                    .contains("(/forgot-password)", "已验证的找回邮箱", "20 分钟")
                    .doesNotContain("(/account#security)");
        }
    }

    @Test
    void studentNumberLoginUsesAcademicCredentials() {
        assertThat(AccountPasswordHelp.answer("学号登录用哪个密码？"))
                .contains("教务系统密码", "关联学籍").doesNotContain("(/forgot-password)");
    }

    @Test
    void preservesQuestionsAboutOtherAccountsAndClassroomCodes() {
        for (String question : List.of("教务系统密码忘了怎么办", "校园卡初始密码是多少", "改校园卡密码",
                "课堂签到密码是多少", "Campthink 手势签到密码", "找回 Wi-Fi 密码", "如何写密码学课程报告",
                "忘了密码，另外图书馆几点关门", "教务处邮箱绑定怎么操作", "QQ邮箱验证邮件收不到",
                "绑定邮箱没收到验证码，图书馆在哪里", "缴费平台学号登录用哪个密码")) {
            assertThat(AccountPasswordHelp.answer(question)).as(question).isNull();
        }
    }
}
