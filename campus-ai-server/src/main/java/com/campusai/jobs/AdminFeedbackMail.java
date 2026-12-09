package com.campusai.jobs;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;

@Component
public class AdminFeedbackMail {
    static final String JOB_TYPE = "AI_FEEDBACK_MAIL";

    private final JdbcTemplate jdbc;
    private final ObjectProvider<JavaMailSender> sender;
    private final long recipientId;
    private final boolean configured;
    private final String from;
    private final String adminUrl;

    public AdminFeedbackMail(JdbcTemplate jdbc, ObjectProvider<JavaMailSender> sender,
            @Value("${APP_FEEDBACK_ALERT_ADMIN_ID:0}") long recipientId,
            @Value("${app.jobs.enabled:true}") boolean jobsEnabled,
            @Value("${spring.mail.host:}") String smtpHost,
            @Value("${app.auth.mail-from:}") String from,
            @Value("${app.auth.public-web-url:http://localhost:5173}") String webUrl) {
        this.jdbc = jdbc;
        this.sender = sender;
        this.recipientId = recipientId;
        this.configured = jobsEnabled && recipientId > 0 && !smtpHost.isBlank() && !from.isBlank();
        this.from = from;
        this.adminUrl = webUrl.strip().replaceAll("/+$", "") + "/admin";
    }

    /** Join the existing feedback transaction so notification work follows its commit. */
    public void enqueue(Long feedbackId) {
        if (!configured) return;
        jdbc.update("""
            INSERT INTO background_jobs (school_id,job_type,ref_id,dedupe_key,max_attempts)
            SELECT account.school_id, ?, feedback.id, CONCAT(account.school_id, ':', feedback.id), 4
            FROM ai_message_feedback feedback
            JOIN users account ON account.id=feedback.user_id
            JOIN users recipient ON recipient.id=? AND recipient.school_id=account.school_id
                AND recipient.status=1 AND recipient.role='ADMIN'
            JOIN account_emails address ON address.user_id=recipient.id
            WHERE feedback.id=? AND feedback.helpful=FALSE
            ON DUPLICATE KEY UPDATE dedupe_key=background_jobs.dedupe_key
            """, JOB_TYPE, recipientId, feedbackId);
    }

    boolean deliver(Long schoolId, Long feedbackId) {
        if (!configured) return false;
        var rows = jdbc.query("""
            SELECT address.email,feedback.message_id
            FROM ai_message_feedback feedback
            JOIN users account ON account.id=feedback.user_id AND account.school_id=?
            JOIN users recipient ON recipient.id=? AND recipient.school_id=account.school_id
                AND recipient.status=1 AND recipient.role='ADMIN'
            JOIN account_emails address ON address.user_id=recipient.id
            WHERE feedback.id=? AND feedback.helpful=FALSE
              AND NOT EXISTS (SELECT 1 FROM ai_feedback_resolutions r
                              WHERE r.feedback_id=feedback.id AND r.resolved_at>=feedback.updated_at)
            """, (result, row) -> new Recipient(result.getString("email"), result.getLong("message_id")),
                schoolId, recipientId, feedbackId);
        if (rows.isEmpty()) return false;

        Recipient recipient = rows.get(0);
        JavaMailSender mail = sender.getIfAvailable();
        if (mail == null) throw new IllegalStateException("Feedback email transport unavailable");
        String title = "Campthink 有一条待核实的回答反馈";
        String reference = "消息 #" + recipient.messageId();
        String description = reference + " 收到一条「需要改进」的评价。请在管理后台的「回答反馈」查看并处理。";
        String html = """
            <div style="max-width:540px;padding:24px;font:16px/1.65 Arial,sans-serif;color:#302637;background:#faf7fa">
              <p style="margin:0;color:#69455f;font-weight:bold">Campthink</p>
              <h1 style="font-size:22px;margin:12px 0">%s</h1>
              <p>%s</p>
              <p><a style="color:#583c58;font-weight:bold" href="%s">打开 Campthink 管理后台</a></p>
            </div>
            """.formatted(title, description, HtmlUtils.htmlEscape(adminUrl));
        try {
            var message = mail.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            var address = new InternetAddress(from, true);
            if (address.getPersonal() == null || address.getPersonal().isBlank()) {
                address.setPersonal("Campthink", StandardCharsets.UTF_8.name());
            }
            helper.setFrom(address);
            helper.setTo(recipient.email());
            helper.setSubject(title + " · " + reference);
            helper.setText(description + "\n\n" + adminUrl, html);
            mail.send(message);
        } catch (MessagingException | UnsupportedEncodingException failure) {
            throw new IllegalStateException("Unable to prepare feedback email", failure);
        }
        return true;
    }

    private record Recipient(String email, long messageId) {}
}
