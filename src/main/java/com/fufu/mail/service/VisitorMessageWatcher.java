package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.MailTrigger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
 * <p>A message is not mailed the instant it arrives: the console is usually open while
 * someone is reading, and a reminder for a message that was already seen is noise. The
 * message is therefore held for {@link #GRACE_SECONDS} and dropped when the console marks
 * it read in the meantime. The read flag is learned from the watch itself, because that
 * plugin writes it back to the same extension, so no read of a foreign scheme is needed.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VisitorMessageWatcher implements Watcher {

    /** How long a message waits for the console to read it before a mail goes out. */
    static final long GRACE_SECONDS = 3;

    /** Upper bound on held read flags, so a long conversation cannot grow the map forever. */
    private static final int MAX_TRACKED = 500;

    private final ExtensionClient client;
    private final MailTriggerService triggerService;
    private final MailDispatchService dispatch;
    private final MailRecipientService recipients;

    /** Whether the console has read a message, keyed by its record name. */
    private final Map<String, Boolean> readFlags = new ConcurrentHashMap<>();

    private volatile boolean disposed;
    private ScheduledExecutorService worker;

    public void start() {
        if (worker != null) {
            return;
        }
        worker = Executors.newSingleThreadScheduledExecutor(runnable -> {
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
     * Runs on Halo's extension flow, so it only filters and schedules; nothing here may
     * throw or block.
     */
    @Override
    public void onAdd(Extension extension) {
        try {
            if (disposed || !ChatMessages.isVisitorMessage(extension)) {
                return;
            }
            var message = ChatMessages.toView(extension);
            if (message == null || message.name() == null) {
                return;
            }
            remember(message.name(), ChatMessages.isReadByAdmin(extension));
            var executor = worker;
            if (executor == null) {
                return;
            }
            executor.schedule(() -> {
                try {
                    deliverIfUnread(message);
                } catch (Exception e) {
                    log.warn("Failed to mail the visitor message [{}]", message.name(), e);
                }
            }, GRACE_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Ignored an unreadable visitor message", e);
        }
    }

    /** Tracks the read flag the console writes back, so a read message is skipped. */
    @Override
    public void onUpdate(Extension oldExtension, Extension newExtension) {
        try {
            if (disposed || newExtension == null || !ChatMessages.isVisitorMessage(newExtension)) {
                return;
            }
            var message = ChatMessages.toView(newExtension);
            if (message == null || message.name() == null) {
                return;
            }
            remember(message.name(), ChatMessages.isReadByAdmin(newExtension));
        } catch (Exception e) {
            log.debug("Ignored an unreadable visitor message update", e);
        }
    }

    void deliverIfUnread(MailDto.VisitorMessageView message) {
        var read = readFlags.remove(message.name());
        if (Boolean.TRUE.equals(read) || ChatMessages.isRead(message)) {
            log.info("Visitor message [{}] was read within {}s, no reminder sent",
                message.name(), GRACE_SECONDS);
            return;
        }
        handle(message);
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

    private void remember(String name, boolean read) {
        if (readFlags.size() > MAX_TRACKED) {
            readFlags.clear();
        }
        readFlags.put(name, read);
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