package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.LinkApplicationRecord;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import run.halo.app.core.extension.User;
import run.halo.app.core.extension.content.Comment;
import run.halo.app.extension.ExtensionClient;
import run.halo.app.extension.ExtensionUtil;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.PageRequestImpl;

/**
 * Builds the address book the console picks recipients from: registered accounts and
 * everyone who ever left a comment with an email address.
 */
@Component
@RequiredArgsConstructor
public class MailRecipientService {

    private static final int COMMENT_SCAN_SIZE = 500;

    /** Role names Halo gives to an account that may open the console and change settings. */
    private static final String ADMIN_ROLE = "role-template-admin";

    private static final String SUPER_ROLE = "super-role";

    private final ExtensionClient client;

    public MailDto.RecipientDirectory directory(String keyword, int limit) {
        var normalized = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        var users = users(normalized);
        var visitors = visitors(normalized);
        var links = linkApplications(normalized);
        var max = Math.max(1, Math.min(limit, 500));
        return new MailDto.RecipientDirectory(
            users.stream().limit(max).toList(),
            visitors.stream().limit(max).toList(),
            links.stream().limit(max).toList(),
            users.size(),
            visitors.size(),
            links.size());
    }

    /**
     * Addresses the links plugin collected while handling friend link applications.
     *
     * <p>The link itself carries no address: the plugin keeps it on the application record,
     * so that is what is read here. One entry per address, named after the site the
     * applicant asked to exchange links with.</p>
     */
    public List<MailDto.Recipient> linkApplications(String keyword) {
        var collected = new LinkedHashMap<String, MailDto.Recipient>();
        List<LinkApplicationRecord> applications;
        try {
            applications = client.listAll(LinkApplicationRecord.class, new ListOptions(),
                ExtensionUtil.defaultSort());
        } catch (Exception e) {
            // The links plugin is optional and may not be installed at all.
            return List.of();
        }
        for (var application : applications) {
            var spec = application.getSpec();
            if (spec == null) {
                continue;
            }
            var email = spec.getEmail() == null ? null : spec.getEmail().trim();
            if (email == null || email.isBlank() || !email.contains("@")) {
                continue;
            }
            var siteName = spec.getDisplayName() == null || spec.getDisplayName().isBlank()
                ? (spec.getUrl() == null ? email : spec.getUrl()) : spec.getDisplayName().trim();
            if (!matches(keyword, email, siteName, null)) {
                continue;
            }
            var key = email.toLowerCase(Locale.ROOT);
            if (collected.containsKey(key)) {
                continue;
            }
            var lastSeen = application.getMetadata() == null
                || application.getMetadata().getCreationTimestamp() == null ? null
                : application.getMetadata().getCreationTimestamp().toString();
            collected.put(key, new MailDto.Recipient(email, siteName, spec.getLogo(), "link", false,
                lastSeen));
        }
        return new ArrayList<>(collected.values());
    }

    /**
     * Addresses of every account that holds an administrator role, which is what a
     * "notify the site owner" rule resolves to.
     */
    public List<String> adminEmails() {
        var emails = new ArrayList<String>();
        for (var user : client.listAll(User.class, new ListOptions(), ExtensionUtil.defaultSort())) {
            var spec = user.getSpec();
            if (spec == null || spec.getEmail() == null || spec.getEmail().isBlank()) {
                continue;
            }
            if (isAdministrator(user)) {
                emails.add(spec.getEmail().trim());
            }
        }
        return emails;
    }

    private static boolean isAdministrator(User user) {
        var annotations = user.getMetadata() == null ? null : user.getMetadata().getAnnotations();
        var roles = annotations == null ? null : annotations.get(User.ROLE_NAMES_ANNO);
        if (roles == null || roles.isBlank()) {
            return false;
        }
        return roles.contains(ADMIN_ROLE) || roles.contains(SUPER_ROLE);
    }

    public List<MailDto.Recipient> users(String keyword) {
        var matched = new ArrayList<MailDto.Recipient>();
        for (var user : client.listAll(User.class, new ListOptions(), ExtensionUtil.defaultSort())) {
            var spec = user.getSpec();
            if (spec == null || spec.getEmail() == null || spec.getEmail().isBlank()) {
                continue;
            }
            var email = spec.getEmail().trim();
            var displayName = spec.getDisplayName() == null || spec.getDisplayName().isBlank()
                ? email : spec.getDisplayName();
            if (!matches(keyword, email, displayName, user.getMetadata().getName())) {
                continue;
            }
            matched.add(new MailDto.Recipient(email, displayName, spec.getAvatar(), "user",
                spec.isEmailVerified(), null));
        }
        return matched;
    }

    public List<MailDto.Recipient> visitors(String keyword) {
        Map<String, MailDto.Recipient> collected = new LinkedHashMap<>();
        var page = client.listBy(Comment.class, new ListOptions(),
            PageRequestImpl.of(1, COMMENT_SCAN_SIZE, ExtensionUtil.defaultSort()));
        for (var comment : page.getItems()) {
            var spec = comment.getSpec();
            if (spec == null || spec.getOwner() == null) {
                continue;
            }
            var owner = spec.getOwner();
            if (!Comment.CommentOwner.KIND_EMAIL.equalsIgnoreCase(owner.getKind())) {
                continue;
            }
            var email = owner.getName();
            if (email == null || email.isBlank() || !email.contains("@")) {
                continue;
            }
            email = email.trim();
            var displayName = owner.getDisplayName() == null || owner.getDisplayName().isBlank()
                ? email : owner.getDisplayName();
            if (collected.containsKey(email)) {
                continue;
            }
            if (!matches(keyword, email, displayName, null)) {
                continue;
            }
            collected.put(email, new MailDto.Recipient(email, displayName,
                owner.getAnnotation(Comment.CommentOwner.AVATAR_ANNO), "visitor", false,
                comment.getMetadata().getCreationTimestamp() == null
                    ? null : comment.getMetadata().getCreationTimestamp().toString()));
        }
        return new ArrayList<>(collected.values());
    }

    /** Resolves the email of a Halo account, used by triggers that mail a post author. */
    public String emailOfUser(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        return client.fetch(User.class, username)
            .map(User::getSpec)
            .map(spec -> spec.getEmail())
            .filter(email -> email != null && !email.isBlank())
            .orElse(null);
    }

    public String displayNameOfUser(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        return client.fetch(User.class, username)
            .map(User::getSpec)
            .map(spec -> spec.getDisplayName())
            .orElse(null);
    }

    private static boolean matches(String keyword, String email, String displayName, String name) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        return email.toLowerCase(Locale.ROOT).contains(keyword)
            || displayName.toLowerCase(Locale.ROOT).contains(keyword)
            || name != null && name.toLowerCase(Locale.ROOT).contains(keyword);
    }
}