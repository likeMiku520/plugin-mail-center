package com.fufu.mail.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import run.halo.app.extension.AbstractExtension;
import run.halo.app.extension.GVK;

/**
 * The links plugin's application record, declared here so the console can offer the
 * addresses that plugin already collected.
 *
 * <p>The links plugin is optional and its classes are not on this plugin's classpath, so
 * the same group and kind are declared again. Reading only needs the shape; everything
 * outside {@code spec} is carried by {@link AbstractExtension}.</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@GVK(group = "core.halo.run", version = "v1alpha1", kind = "LinkApplication",
    plural = "linkapplications", singular = "linkapplication")
@JsonIgnoreProperties(ignoreUnknown = true)
public class LinkApplicationRecord extends AbstractExtension {

    @Schema
    private Spec spec;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Spec {

        private String url;

        private String displayName;

        private String logo;

        private String description;

        /** The address the applicant typed; the links plugin keeps it only here. */
        private String email;

        private String backlink;

        /** Left untyped: only its presence matters for sorting, not its shape. */
        private Object status;
    }
}