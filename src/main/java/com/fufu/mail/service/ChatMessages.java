package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import run.halo.app.extension.Extension;
import run.halo.app.infra.utils.JsonUtils;

/**
 * Reads the online stats plugin's {@code ChatMessage} extension without linking against it.
 * That plugin is optional, so nothing here refers to its classes; the record is read from
 * its serialized form instead, the same way the links plugin's applications are read.
 */
public final class ChatMessages {

    public static final String KIND = "ChatMessage";

    /** Messages written by the person browsing the site, as opposed to the console reply. */
    public static final String DIRECTION_VISITOR = "visitor";

    private static final DateTimeFormatter TIME =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private ChatMessages() {
    }

    /** Matches on kind and direction only; the apiVersion is not part of the check. */
    public static boolean isVisitorMessage(Extension extension) {
        return extension != null && KIND.equals(extension.getKind())
            && isVisitorMessage(asMap(extension));
    }

    static boolean isVisitorMessage(Map<String, Object> data) {
        if (data == null || !KIND.equals(text(data.get("kind")))) {
            return false;
        }
        var spec = spec(data);
        if (spec == null || !DIRECTION_VISITOR.equals(text(spec.get("direction")))) {
            return false;
        }
        var body = text(spec.get("text"));
        return body != null && !body.isBlank();
    }

    public static MailDto.VisitorMessageView toView(Extension extension) {
        return toView(asMap(extension));
    }

    static MailDto.VisitorMessageView toView(Map<String, Object> data) {
        if (!isVisitorMessage(data)) {
            return null;
        }
        var spec = spec(data);
        var metadata = data.get("metadata");
        String name = null;
        if (metadata instanceof Map<?, ?> map) {
            name = text(map.get("name"));
        }
        var authorName = text(spec.get("authorName"));
        return new MailDto.VisitorMessageView(
            name,
            text(spec.get("text")),
            authorName == null || authorName.isBlank() ? "访客" : authorName,
            text(spec.get("authorAvatar")),
            text(spec.get("ip")),
            text(spec.get("pageUrl")),
            text(spec.get("pageTitle")),
            formatTime(spec.get("sentAt")),
            isReadByAdmin(spec));
    }

    /** Whether the console has already opened this message. */
    static boolean isReadByAdmin(Extension extension) {
        var spec = spec(asMap(extension));
        return spec != null && isReadByAdmin(spec);
    }

    static boolean isRead(MailDto.VisitorMessageView view) {
        return view != null && Boolean.TRUE.equals(view.readByAdmin());
    }

    private static boolean isReadByAdmin(Map<String, Object> spec) {
        var value = spec.get("readByAdmin");
        if (value instanceof Boolean flag) {
            return flag;
        }
        return value != null && "true".equalsIgnoreCase(value.toString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Extension extension) {
        if (extension == null) {
            return null;
        }
        try {
            return JsonUtils.mapper().convertValue(extension, Map.class);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> spec(Map<String, Object> data) {
        var spec = data == null ? null : data.get("spec");
        return spec instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static String formatTime(Object value) {
        if (value instanceof Number number) {
            return TIME.format(Instant.ofEpochMilli(number.longValue()));
        }
        return value == null ? null : value.toString();
    }
}