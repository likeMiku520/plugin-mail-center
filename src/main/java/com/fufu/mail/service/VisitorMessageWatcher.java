package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.MailTrigger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.extension.Extension;
import run.halo.app.extension.ExtensionClient;
import run.halo.app.extension.Watcher;

/**
 * Mails the site's administrators when a visitor writes in the conversation the online
 * stats plugin offers on the site.
 *
 * <p>A watch is used rather than a scan: a message is an event, and only messages that
 * are written after the rule exists should be mailed. The plugin stores each message as a
 * {@code ChatMessage} extension, so a plain extension watch is enough and no dependency on
 * that plugin's classes is needed.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VisitorMessageWatcher implements Watcher {

    private final ExtensionClient client;
    private final MailTriggerService triggerService;
    private final MailDispatchService dispatch;
    private final MailRecipientService recipients;

    private volatile boolean disposed;
    private ExecutorService worker;

    public void start() {
        if (worker != null) {
            return;
        }
        worker = Executors.newSingleThreadExecutor(runnable -> {
            var thread = new Thread(runnable, "mail-center-visitor");
            thread.setDaemon(true);
            return thread;
        });
        disposed = false;
        client.watch(this);
        log.info("Mail center visitor message watcher started");
    }

    public void stop() {
        dispose();
        if (worker != null) {
            worker.shutdownNow();
            worker = null;
        }
    }

    @Override
    public boolean isDisposed() {
        return disposed;
    }

    @Override
    public void dispose() {
        disposed = true;
    }

    /**
     * Runs on Halo's extension flow, so it only filters and hands the work to this
     * plugin's own thread; nothing here may throw or block.
     */
    @Override
    public void onAdd(Extension extension) {
        try {
            if (disposed || !ChatMessages.isVisitorMessage(extension)) {
                return;
            }
            var message = ChatMessages.toView(extension);
            var executor = worker;
            if (message == null || executor == null) {
                return;
            }
            executor.submit(() -> {
                try {
                    handle(message);
                } catch (Exception e) {
                    log.warn("Failed to mail the visitor message [{}]", message.name(), e);
                }
            });
        } catch (Exception e) {
            log.warn("Ignored an unreadable visitor message", e);
        }
    }

    void handle(MailDto.VisitorMessageView message) {
        var triggers = triggerService.listEnabled().stream()
            .filter(trigger -> trigger.getSpec() != null
                && trigger.getSpec().getEventType() == MailTrigger.EventType.VISITOR_MESSAGE)
            .toList();
        if (triggers.isEmpty()) {
            return;
        }
        var variables = variablesOf(message);
        var admins = recipients.adminEmails();
        for (var trigger : triggers) {
            var triggerName = trigger.getMetadata().getName();
            var emails = TriggerRecipients.resolve(trigger.getSpec(), null, null, admins);
            if (emails.isEmpty()) {
                log.info("Visitor message [{}] matched rule [{}] but has no address to mail",
                    message.name(), triggerName);
                note(trigger, message, "这条规则匹配到了访客留言，但没有可用的收件地址："
                    + "站点里没有带邮箱的管理员账号，规则也没有额外填写邮箱。");
                continue;
            }
            var templateType = trigger.getSpec().getTemplateType() == null
                ? "BUILTIN" : trigger.getSpec().getTemplateType().name();
            MailDispatchService.ResolvedTemplate template;
            try {
                template = dispatch.resolve(templateType, trigger.getSpec().getTemplateName());
            } catch (RuntimeException e) {
                log.warn("Visitor rule [{}] points at a template that is gone: {}", triggerName,
                    trigger.getSpec().getTemplateName());
                note(trigger, message, "规则指向的邮件模板已经不存在："
                    + trigger.getSpec().getTemplateName() + "，请到「邮件中心」重新选一个模板。");
                continue;
            }
            int sent = 0;
            int failed = 0;
            int total = 0;
            for (var email : emails) {
                var dedupKey = triggerName + '|' + MailTrigger.EventType.VISITOR_MESSAGE.name()
                    + '|' + message.name() + '|' + email;
                var result = dispatch.deliver(template, email, message.authorName(), variables,
                    null, "TRIGGER", triggerName, dedupKey);
                total++;
                if (result.success()) {
                    sent++;
                } else {
                    failed++;
                }
            }
            if (total > 0) {
                triggerService.recordRun(triggerName,
                    new MailDto.SendSummary(total, sent, failed, List.of()),
                    "最近一次命中：" + describe(message));
            }
        }
    }

    Map<String, Object> variablesOf(MailDto.VisitorMessageView message) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("visitorName", message.authorName());
        variables.put("visitorAvatar", message.authorAvatar());
        variables.put("text", message.text());
        variables.put("ip", message.ip());
        variables.put("pageTitle", message.pageTitle());
        variables.put("pageUrl", MailRenderService.absoluteUrl(message.pageUrl()));
        variables.put("sentAt", message.sentAt());
        return variables;
    }

    private static String describe(MailDto.VisitorMessageView message) {
        var text = message.text() == null ? "" : message.text().trim();
        if (text.length() > 40) {
            text = text.substring(0, 40) + "…";
        }
        return message.authorName() + "：" + text;
    }

    /** Leaves a visible trace when a matching rule could not send anything. */
    private void note(MailTrigger trigger, MailDto.VisitorMessageView message, String reason) {
        var spec = trigger.getSpec();
        var name = trigger.getMetadata().getName();
        var dedupKey = name + "|SKIPPED|" + message.name();
        dispatch.recordNote(null, message.authorName(), null,
            MailDispatchService.STATUS_SKIPPED, reason, "TRIGGER",
            spec.getTemplateType() == null ? "CUSTOM" : spec.getTemplateType().name(),
            spec.getTemplateName(), null, name, dedupKey, null);
    }
}