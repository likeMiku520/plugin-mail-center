package com.fufu.mail.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * One address the operator added or moved in the mailbox.
 *
 * <p>Addresses collected by Halo or by the optional plugins are derived every time the
 * mailbox is opened, so they are not copied here. A record exists only when the operator
 * did something to one of them — added it, moved it to another group, or removed it — and
 * for those cases the record holds the decision.</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = MailContact.GROUP, version = MailContact.VERSION, kind = MailContact.KIND,
    plural = "mailcontacts", singular = "mailcontact")
public class MailContact extends AbstractExtension {

    public static final String GROUP = "mail.fufu520.cn";
    public static final String VERSION = "v1alpha1";
    public static final String KIND = "MailContact";

    @Schema
    private Spec spec;

    @Data
    @Schema(name = "MailContactSpec")
    public static class Spec {

        private String email;

        /** Displayed name; falls back to the address when empty. */
        private String name;

        /** Group the operator moved this address into, empty means its own source. */
        private String groupKey;

        /** Set when the operator removed an address that other sources still report. */
        private Boolean hidden;
    }
}