package com.fufu.mail;

import com.fufu.mail.model.LinkApplicationRecord;
import com.fufu.mail.model.MailContact;
import com.fufu.mail.model.MailContactGroup;
import com.fufu.mail.model.MailSendLog;
import com.fufu.mail.model.MailTemplate;
import com.fufu.mail.model.MailTrigger;
import com.fufu.mail.service.LinkApplicationWatcher;
import com.fufu.mail.service.LinkTemplatesProvisioner;
import com.fufu.mail.service.MailLogService;
import com.fufu.mail.service.MailTriggerPoller;
import com.fufu.mail.service.SystemTemplates;
import com.fufu.mail.service.TemplateOriginals;
import com.fufu.mail.service.VisitorMessageWatcher;
import com.fufu.mail.service.VerificationTemplateProvisioner;
import com.fufu.mail.service.VisitorTemplatesProvisioner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.extension.Scheme;
import run.halo.app.extension.SchemeManager;
import run.halo.app.plugin.BasePlugin;
import run.halo.app.plugin.PluginContext;

/**
 * Plugin entry point. Registers the three custom models, starts the workers that keep
 * the record count bounded and the automatic rules running, and hooks the optional
 * links plugin so friend link decisions get answered.
 */
@Component
@Slf4j
public class MailCenterPlugin extends BasePlugin {

    private final SchemeManager schemeManager;
    private final MailTriggerPoller triggerPoller;
    private final MailLogService logService;
    private final LinkApplicationWatcher linkWatcher;
    private final LinkTemplatesProvisioner linkProvisioner;
    private final SystemTemplates systemTemplates;
    private final TemplateOriginals templateOriginals;
    private final VisitorMessageWatcher visitorWatcher;
    private final VisitorTemplatesProvisioner visitorProvisioner;
    private final VerificationTemplateProvisioner verificationProvisioner;

    public MailCenterPlugin(PluginContext pluginContext, SchemeManager schemeManager,
                            MailTriggerPoller triggerPoller, MailLogService logService,
                            LinkApplicationWatcher linkWatcher,
                            LinkTemplatesProvisioner linkProvisioner,
                            SystemTemplates systemTemplates,
                            TemplateOriginals templateOriginals,
                            VisitorMessageWatcher visitorWatcher,
                            VisitorTemplatesProvisioner visitorProvisioner,
                            VerificationTemplateProvisioner verificationProvisioner) {
        super(pluginContext);
        this.schemeManager = schemeManager;
        this.triggerPoller = triggerPoller;
        this.logService = logService;
        this.linkWatcher = linkWatcher;
        this.linkProvisioner = linkProvisioner;
        this.systemTemplates = systemTemplates;
        this.templateOriginals = templateOriginals;
        this.visitorWatcher = visitorWatcher;
        this.visitorProvisioner = visitorProvisioner;
        this.verificationProvisioner = verificationProvisioner;
    }

    @Override
    public void start() {
        schemeManager.register(MailTemplate.class);
        schemeManager.register(MailSendLog.class);
        schemeManager.register(MailTrigger.class);
        schemeManager.register(MailContact.class);
        schemeManager.register(MailContactGroup.class);
        registerOptionalSchemes();
        logService.start();
        triggerPoller.start();
        systemTemplates.provision();
        templateOriginals.capture();
        linkProvisioner.provision();
        linkProvisioner.refreshDefaults();
        linkWatcher.start();
        visitorProvisioner.provision();
        visitorProvisioner.refreshDefaults();
        verificationProvisioner.provision();
        visitorWatcher.start();
    }

    /**
     * Declares the shape of the links plugin's application record so its addresses can be
     * offered as recipients. That plugin may already have declared the same kind, and it
     * may be absent entirely; neither is a reason to fail the start.
     */
    private void registerOptionalSchemes() {
        try {
            schemeManager.register(LinkApplicationRecord.class);
        } catch (Exception e) {
            log.debug("Link application scheme is already available", e);
        }
    }

    @Override
    public void stop() {
        try {
            schemeManager.unregister(Scheme.buildFromType(LinkApplicationRecord.class));
        } catch (Exception e) {
            log.debug("Link application scheme was not registered by this plugin", e);
        }
        visitorWatcher.stop();
        linkWatcher.stop();
        triggerPoller.stop();
        logService.stop();
        schemeManager.unregister(Scheme.buildFromType(MailContactGroup.class));
        schemeManager.unregister(Scheme.buildFromType(MailContact.class));
        schemeManager.unregister(Scheme.buildFromType(MailTrigger.class));
        schemeManager.unregister(Scheme.buildFromType(MailSendLog.class));
        schemeManager.unregister(Scheme.buildFromType(MailTemplate.class));
    }
}