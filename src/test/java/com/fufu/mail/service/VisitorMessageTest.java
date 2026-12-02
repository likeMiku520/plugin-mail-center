package com.fufu.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fufu.mail.model.MailTrigger;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;
import run.halo.app.extension.Metadata;

/**
 * The visitor message path reads another plugin's extension through its serialized form
 * and mails the administrators, so these tests pin the three places that can silently
 * break: which records count as messages, what the template receives, and who is mailed.
 */
class VisitorMessageTest {

    private final VisitorMessageWatcher watcher =
        new VisitorMessageWatcher(null, null, null, null);

    private final MailRenderService render = new MailRenderService(null, null);

    @Test
    void acceptsOnlyMessagesWrittenByAVisitor() {
        assertThat(ChatMessages.isVisitorMessage(message("visitor", "在吗"))).isTrue();
        assertThat(ChatMessages.isVisitorMessage(message("admin", "在的"))).isFalse();
        assertThat(ChatMessages.isVisitorMessage(message("visitor", "   "))).isFalse();
        assertThat(ChatMessages.isVisitorMessage(Map.of("kind", "Comment", "spec", Map.of())))
            .isFalse();
    }

    @Test
    void rejectsRecordsOfAnotherKindEvenWhenTheyCarryTheSameFields() {
        var extension = new OtherExtension();
        extension.setKind("Comment");
        assertThat(ChatMessages.isVisitorMessage(extension)).isFalse();
    }

    @Test
    void readsTheFieldsATemplateCanUse() {
        var view = ChatMessages.toView(message("visitor", "这个主题真好看"));

        assertThat(view).isNotNull();
        assertThat(view.name()).isEqualTo("chat-1");
        assertThat(view.text()).isEqualTo("这个主题真好看");
        assertThat(view.authorName()).isEqualTo("访客");
        assertThat(view.ip()).isEqualTo("203.0.113.8");
        assertThat(view.pageTitle()).isEqualTo("首页");
        assertThat(view.sentAt()).startsWith("20");
    }

    @Test
    void exposesAbsolutePageLinksToTheTemplate() {
        var raw = message("visitor", "你好");
        @SuppressWarnings("unchecked")
        var spec = (Map<String, Object>) raw.get("spec");
        spec.put("pageUrl", "example.com/post/1");

        var variables = watcher.variablesOf(ChatMessages.toView(raw));

        assertThat(variables.get("pageUrl")).isEqualTo("https://example.com/post/1");
        assertThat(variables.get("text")).isEqualTo("你好");
        assertThat(variables.get("visitorName")).isEqualTo("访客");
    }

    @Test
    void siteAdminStrategyUsesEveryAdministratorAddress() {
        var spec = new MailTrigger.Spec();
        spec.setRecipientStrategy(MailTrigger.RecipientStrategy.SITE_ADMIN);

        var resolved = TriggerRecipients.resolve(spec, null, null,
            List.of("owner@example.com", "editor@example.com"));

        assertThat(resolved).containsExactly("owner@example.com", "editor@example.com");
    }

    @Test
    void siteAdminStrategyNeverFallsBackToTheVisitor() {
        var spec = new MailTrigger.Spec();
        spec.setRecipientStrategy(MailTrigger.RecipientStrategy.SITE_ADMIN);

        assertThat(TriggerRecipients.resolve(spec, "visitor@example.com", null, List.of()))
            .isEmpty();
    }

    @Test
    void defaultTemplateRendersTheMessageAndThePage() {
        var payload = new VisitorTemplatesProvisioner(null, null, null, null).payload();
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("subscriber", Map.of("displayName", "博主"));
        model.put("site", Map.of("title", "小站", "url", "https://blog.example.com"));
        model.put("visitorName", "访客");
        model.put("text", "<b>纯文本</b>");
        model.put("ip", "203.0.113.8");
        model.put("pageTitle", "首页");
        model.put("pageUrl", "https://blog.example.com/");
        model.put("sentAt", "2026-11-02 18:00");

        var html = render.render("标题", payload.content(), model);

        assertThat(html).doesNotContain("${");
        assertThat(html).contains("访客");
        assertThat(html).contains("&lt;b&gt;纯文本&lt;/b&gt;");
        assertThat(html).contains("href=\"https://blog.example.com/\"");
        assertThat(html).contains("background:#23a79e");
    }

    @Test
    void aReadMessageNeverReachesTheMailer() {
        var raw = message("visitor", "在吗");
        spec(raw).put("readByAdmin", true);

        // No collaborators are set, so any attempt to mail would fail loudly here.
        watcher.deliverIfUnread(ChatMessages.toView(raw));
    }

    @Test
    void skipsTheReminderOnceTheConsoleReadTheMessage() {
        var unread = ChatMessages.toView(message("visitor", "在吗"));
        assertThat(ChatMessages.isRead(unread)).isFalse();

        var raw = message("visitor", "在吗");
        spec(raw).put("readByAdmin", true);
        var read = ChatMessages.toView(raw);

        assertThat(read.readByAdmin()).isTrue();
        assertThat(ChatMessages.isRead(read)).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec(Map<String, Object> data) {
        return (Map<String, Object>) data.get("spec");
    }

    private static Map<String, Object> message(String direction, String text) {
        var spec = new LinkedHashMap<String, Object>();
        spec.put("direction", direction);
        spec.put("text", text);
        spec.put("ip", "203.0.113.8");
        spec.put("pageTitle", "首页");
        spec.put("pageUrl", "https://blog.example.com/");
        spec.put("sentAt", Instant.parse("2026-11-02T10:00:00Z").toEpochMilli());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("apiVersion", "online-stats.halo.run/v1alpha1");
        data.put("kind", "ChatMessage");
        data.put("metadata", Map.of("name", "chat-1"));
        data.put("spec", spec);
        return data;
    }

    /** Stands in for any other extension kind that happens to be watched as well. */
    @GVK(group = "test.fufu520.cn", version = "v1alpha1", kind = "Other", plural = "others", singular = "other")
    static class OtherExtension extends AbstractExtension {

        OtherExtension() {
            setMetadata(new Metadata());
        }
    }
}