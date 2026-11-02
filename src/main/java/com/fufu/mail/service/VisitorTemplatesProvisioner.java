package com.fufu.mail.service;

import com.fufu.mail.MailCenterLabels;
import com.fufu.mail.MailChannelStore;
import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.MailTemplate;
import com.fufu.mail.model.MailTrigger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.core.extension.Plugin;
import run.halo.app.extension.ExtensionClient;

/**
 * Ships a ready made rule for the online stats plugin: one template that puts a visitor
 * message in front of the administrators, and one rule that fires when such a message
 * arrives.
 *
 * <p>Like the friend link defaults, everything it writes is ordinary content — editable,
 * disableable and deletable. The template body carries a digest of what this plugin wrote,
 * so a later release can refresh an untouched default without overwriting an edit.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VisitorTemplatesProvisioner {

    public static final String ONLINE_STATS_PLUGIN = "online-stats";

    public static final String TEMPLATE = "mail-template-visitor-message";
    public static final String TRIGGER = "mail-trigger-visitor-message";

    private final ExtensionClient client;
    private final MailTemplateCatalogService catalog;
    private final MailTriggerService triggerService;
    private final MailChannelStore channelStore;

    private volatile boolean settled;

    public boolean onlineStatsPresent() {
        return client.fetch(Plugin.class, ONLINE_STATS_PLUGIN).isPresent();
    }

    /** Creates the default template and rule once, the first time the plugin is seen. */
    public void provision() {
        if (settled) {
            return;
        }
        try {
            if (!onlineStatsPresent()) {
                return;
            }
            var channel = channelStore.load();
            if (channel.visitorDefaultsSeededOrDefault()) {
                settled = true;
                return;
            }
            createTemplateIfMissing();
            createTriggerIfMissing();
            channelStore.save(channel.withVisitorDefaultsSeeded());
            settled = true;
            log.info("Provisioned the visitor message reply template and rule");
        } catch (Exception e) {
            log.warn("Failed to provision the visitor message defaults", e);
        }
    }

    /** Refreshes the default body when it still holds exactly what an earlier release wrote. */
    public void refreshDefaults() {
        try {
            var payload = payload();
            var template = catalog.findCustom(TEMPLATE).orElse(null);
            if (template == null || !MailCenterLabels.isAutoProvisioned(template)) {
                return;
            }
            var stored = MailCenterLabels.provisionedBody(template);
            if (stored == null || !stored.equals(digestOf(template.getSpec()))) {
                return;
            }
            var fresh = digestOf(payload);
            if (fresh == null || fresh.equals(stored)) {
                return;
            }
            catalog.replaceBody(TEMPLATE, payload);
            catalog.findCustom(TEMPLATE).ifPresent(updated -> {
                MailCenterLabels.setProvisionedBody(updated, fresh);
                client.update(updated);
            });
            log.info("Refreshed the default body of {}", TEMPLATE);
        } catch (Exception e) {
            log.warn("Could not refresh the visitor message template", e);
        }
    }

    private void createTemplateIfMissing() {
        if (catalog.findCustom(TEMPLATE).isPresent()) {
            return;
        }
        catalog.createCustom(TEMPLATE, payload(), true,
            Map.of(MailCenterLabels.PROVISIONED_BODY, String.valueOf(digestOf(payload()))));
    }

    private void createTriggerIfMissing() {
        if (triggerService.find(TRIGGER).isPresent()) {
            return;
        }
        var payload = new MailDto.TriggerPayload(TRIGGER, "访客留言后提醒管理员", true,
            MailTrigger.EventType.VISITOR_MESSAGE.name(), "CUSTOM", TEMPLATE,
            MailTrigger.RecipientStrategy.SITE_ADMIN.name(), List.of(), null, List.of());
        triggerService.create(payload, true);
    }

    MailDto.CustomTemplatePayload payload() {
        var content = """
            <div style="max-width:560px;margin:0 auto;padding:28px 24px;border-radius:16px;background:#f7fbfb;border:1px solid #e8eef2;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;font-size:14px;line-height:1.8;color:#0f172a;">
              <h2 style="margin:0 0 16px;font-size:18px;font-weight:650;line-height:1.4;color:#23a79e;">访客留言</h2>
              <p style="margin:0 0 14px;color:#334155;">[(${subscriber.displayName})] 你好：</p>
              <p style="margin:0 0 14px;color:#334155;"><strong>[(${visitorName})]</strong> 在站点上发来一条留言。</p>
              <div style="padding:14px 16px;margin:0 0 14px;background:#ffffff;border:1px solid #e8eef2;border-radius:12px;">
                <div style="margin-bottom:8px;color:#64748b;">留言内容</div>
                <div style="padding:10px 12px;background:#f7fbfb;border-left:3px solid #23a79e;border-radius:6px;color:#334155;word-break:break-word;" th:text="${text}"></div>
              </div>
              <div style="padding:14px 16px;margin:0 0 14px;background:#ffffff;border:1px solid #e8eef2;border-radius:12px;">
                <div th:if="${pageUrl}" style="margin-bottom:6px;word-break:break-word;"><span style="color:#64748b;">所在页面：</span><a th:href="${pageUrl}" target="_blank" style="color:#23a79e;text-decoration:none;word-break:break-all;">[(${pageTitle})]</a></div>
                <div style="margin-bottom:6px;word-break:break-word;"><span style="color:#64748b;">来源地址：</span>[(${ip})]</div>
                <div style="word-break:break-word;"><span style="color:#64748b;">留言时间：</span>[(${sentAt})]</div>
              </div>
              <p style="margin:0 0 16px;"><a th:href="${site.url}" target="_blank" style="display:inline-block;padding:9px 20px;border-radius:9999px;background:#23a79e;color:#ffffff;font-size:14px;text-decoration:none;">打开站点</a></p>
              <p style="margin:0;color:#64748b;font-size:13px;">可以在后台「在线统计」里查看这次对话并直接回复。</p>
              <div style="margin:20px 0 14px;border-top:1px solid #e3ecec;"></div>
              <p style="margin:0;color:#94a3b8;font-size:12px;">本邮件由系统自动发送，请勿直接回复。</p>
            </div>
            """;
        var raw = """
            [(${subscriber.displayName})] 你好：

            [(${visitorName})] 在站点上发来一条留言。

            留言内容：
            [(${text})]

            所在页面：[(${pageTitle})]
            [(${pageUrl})]

            来源地址：[(${ip})]
            留言时间：[(${sentAt})]

            可以在后台「在线统计」里查看这次对话并直接回复。
            """;
        return new MailDto.CustomTemplatePayload(null, "访客留言提醒",
            "访客在站内留言后自动发给管理员，默认由本插件在检测到在线统计插件时创建。",
            "访客留言：[(${visitorName})]", content, raw, variables(), true);
    }

    private static List<MailDto.TemplateVariable> variables() {
        return List.of(
            new MailDto.TemplateVariable("visitorName", "留言的访客名称，登录账号显示昵称", "string",
                "访客", false),
            new MailDto.TemplateVariable("visitorAvatar", "访客头像地址", "url", "", false),
            new MailDto.TemplateVariable("text", "留言正文", "string", "这个主题真好看", false),
            new MailDto.TemplateVariable("pageTitle", "留言时所在的页面标题", "string", "首页", false),
            new MailDto.TemplateVariable("pageUrl", "留言时所在页面的地址，已补全协议头", "url",
                "https://example.com/", false),
            new MailDto.TemplateVariable("ip", "访客的来源地址", "string", "203.0.113.8", false),
            new MailDto.TemplateVariable("sentAt", "留言时间", "string", "2026-11-02 18:00", false));
    }

    static String digestOf(MailDto.CustomTemplatePayload payload) {
        return digest(payload.subject(), payload.content(), payload.rawContent());
    }

    static String digestOf(MailTemplate.Spec spec) {
        if (spec == null) {
            return null;
        }
        return digest(spec.getSubject(), spec.getContent(), spec.getRawContent());
    }

    private static String digest(String subject, String html, String raw) {
        try {
            var digest = MessageDigest.getInstance("SHA-1");
            var text = String.join("\u0000", String.valueOf(subject), String.valueOf(html),
                String.valueOf(raw));
            var bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            var builder = new StringBuilder();
            for (var index = 0; index < 8; index++) {
                builder.append(String.format("%02x", bytes[index]));
            }
            return builder.toString();
        } catch (Exception e) {
            return null;
        }
    }
}