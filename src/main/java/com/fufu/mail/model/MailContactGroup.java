package com.fufu.mail.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * A group the operator added to the mailbox. Groups that mirror a real source — accounts,
 * visitors, link applications, administrators — are virtual and never stored here.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = MailContactGroup.GROUP, version = MailContactGroup.VERSION,
    kind = MailContactGroup.KIND, plural = "mailcontactgroups", singular = "mailcontactgroup")
public class MailContactGroup extends AbstractExtension {

    public static final String GROUP = "mail.fufu520.cn";
    public static final String VERSION = "v1alpha1";
    public static final String KIND = "MailContactGroup";

    @Schema
    private Spec spec;

    @Data
    @Schema(name = "MailContactGroupSpec")
    public static class Spec {

        private String name;

        /** Order among the groups the operator created; lower comes first. */
        private Integer order;
    }
}