package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.MailTrigger;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.core.extension.Plugin;
import run.halo.app.extension.ExtensionClient;

/**
 * Ships the "邮箱验证码" rule for the comment skin plugin.
 *
 * <p>The rule exists so the skin plugin never has to know a template name or carry a
 * mail configuration of its own: it calls the trigger endpoint with
 * {@code rule = mail-trigger-email-verification} and the mail center decides which
 * template to render. Everything written here is ordinary content — the template body
 * and the rule can both be edited, disabled or deleted from the console.
 *
 * <p>Like the friend link and visitor message defaults, the rule is created only while
 * the skin plugin is installed, so an unrelated site does not collect rules it cannot
 * use.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationTemplateProvisioner {

    /** Plugin that asks for the codes. */
    public static final String SKIN_PLUGIN = "plugin-comment-skin";

    public static final String TEMPLATE = "mail-template-email-verification";

    public static final String TRIGGER = "mail-trigger-email-verification";

    private final ExtensionClient client;
    private final MailTemplateCatalogService catalog;
    private final MailTriggerService triggerService;

    private volatile boolean settled;

    /** Creates the default template and rule when the skin plugin is present. */
    public void provision() {
        if (settled) {
            return;
        }
        try {
            if (client.fetch(Plugin.class, SKIN_PLUGIN).isEmpty()) {
                return;
            }
            createTemplateIfMissing();
            createTriggerIfMissing();
            settled = true;
            log.info("Provisioned the email verification template and rule");
        } catch (Exception e) {
            log.warn("Failed to provision the email verification defaults", e);
        }
    }

    private void createTemplateIfMissing() {
        if (catalog.findCustom(TEMPLATE).isPresent()) {
            return;
        }
        catalog.createCustom(TEMPLATE, payload(), true);
    }

    private void createTriggerIfMissing() {
        if (triggerService.find(TRIGGER).isPresent()) {
            return;
        }
        var payload = new MailDto.TriggerPayload(TRIGGER, "邮箱验证码", true,
            MailTrigger.EventType.EMAIL_VERIFICATION.name(), "CUSTOM", TEMPLATE,
            MailTrigger.RecipientStrategy.FIXED.name(), List.of(), null, List.of());
        triggerService.create(payload, true);
    }

    MailDto.CustomTemplatePayload payload() {
        var content = """
            <div style="max-width:560px;margin:0 auto;padding:28px 24px;border-radius:16px;background:#f7fbfb;border:1px solid #e8eef2;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;font-size:14px;line-height:1.8;color:#0f172a;">
              <h2 style="margin:0 0 16px;font-size:18px;font-weight:650;line-height:1.4;color:#23a79e;">邮箱验证码</h2>
              <p style="margin:0 0 14px;color:#334155;">你正在验证这个邮箱，用于在站点评论区发表评论。</p>
              <div style="padding:18px 16px;margin:0 0 14px;background:#ffffff;border:1px solid #e8eef2;border-radius:12px;text-align:center;">
                <div style="margin-bottom:8px;color:#64748b;">验证码</div>
                <div style="font-size:30px;font-weight:700;letter-spacing:8px;color:#23a79e;">[(${code})]</div>
              </div>
              <p style="margin:0 0 14px;color:#334155;">验证码 5 分钟内有效。如果不是你本人操作，忽略这封邮件即可。</p>
              <div style="margin:20px 0 14px;border-top:1px solid #e3ecec;"></div>
              <p style="margin:0;color:#94a3b8;font-size:12px;">本邮件由系统自动发送，请勿直接回复。</p>
            </div>
            """;
        var raw = """
            你正在验证这个邮箱，用于在站点评论区发表评论。

            验证码：[(${code})]

            验证码 5 分钟内有效。如果不是你本人操作，忽略这封邮件即可。
            """;
        return new MailDto.CustomTemplatePayload(null, "邮箱验证码",
            "访客在评论区验证邮箱时发送的验证码，由评论增强插件触发。",
            "邮箱验证码：[(${code})]", content, raw, variables(), true);
    }

    private static List<MailDto.TemplateVariable> variables() {
        return List.of(
            new MailDto.TemplateVariable("code", "本次的验证码", "string", "123456", false));
    }
}