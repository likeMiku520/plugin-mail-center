package com.fufu.mail.service;

import com.fufu.mail.dto.MailDto;
import com.fufu.mail.model.MailContact;
import com.fufu.mail.model.MailContactGroup;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import run.halo.app.extension.ExtensionClient;
import run.halo.app.extension.ExtensionUtil;
import run.halo.app.extension.ListOptions;
import run.halo.app.extension.Metadata;

/**
 * The mailbox: every address the site already knows, grouped by where it came from, plus
 * the groups and addresses the operator adds.
 *
 * <p>Addresses collected elsewhere — accounts, visitors, link applications, the site's own
 * administrators — are derived on every read, so they stay correct when the sources change.
 * A {@link MailContact} record exists only when the operator did something to one of them
 * (added, moved or removed it); that record is applied on top of the derived list.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MailContactService {

    static final String SOURCE_USERS = "users";
    static final String SOURCE_VISITORS = "visitors";
    static final String SOURCE_LINKS = "links";
    static final String SOURCE_ADMIN = "admin";
    static final String SOURCE_UNSORTED = "unsorted";

    private static final Map<String, String> SYSTEM_GROUPS = new LinkedHashMap<>();

    static {
        SYSTEM_GROUPS.put(SOURCE_ADMIN, "管理员");
        SYSTEM_GROUPS.put(SOURCE_USERS, "站内用户");
        SYSTEM_GROUPS.put(SOURCE_LINKS, "链接邮箱");
        SYSTEM_GROUPS.put(SOURCE_VISITORS, "留言访客");
        SYSTEM_GROUPS.put(SOURCE_UNSORTED, "未分类");
    }

    private final ExtensionClient client;
    private final MailRecipientService recipients;

    /** Every address, grouped, with the operator's own groups and decisions applied. */
    public MailDto.ContactBook book() {
        var overrides = overrides();
        var groups = new LinkedHashMap<String, List<MailDto.Contact>>();
        for (var key : SYSTEM_GROUPS.keySet()) {
            groups.put(key, new ArrayList<>());
        }
        var seen = new LinkedHashMap<String, String>();

        addDerived(groups, seen, overrides, SOURCE_ADMIN, adminContacts());
        addDerived(groups, seen, overrides, SOURCE_USERS, userContacts());
        addDerived(groups, seen, overrides, SOURCE_LINKS, linkContacts());
        addDerived(groups, seen, overrides, SOURCE_VISITORS, visitorContacts());

        for (var contact : storedContacts(overrides, seen)) {
            var target = contact.groupKey() == null || contact.groupKey().isBlank()
                ? SOURCE_UNSORTED : contact.groupKey();
            groups.computeIfAbsent(target, ignored -> new ArrayList<>()).add(contact);
        }

        var customGroups = customGroups();
        for (var custom : customGroups) {
            groups.computeIfAbsent(custom.key(), ignored -> new ArrayList<>());
        }

        var result = new ArrayList<MailDto.ContactGroup>();
        var order = 0;
        for (var key : SYSTEM_GROUPS.keySet()) {
            var contacts = groups.getOrDefault(key, List.of());
            result.add(new MailDto.ContactGroup(key, SYSTEM_GROUPS.get(key), true, order++,
                contacts));
        }
        for (var custom : customGroups) {
            result.add(new MailDto.ContactGroup(custom.key(), custom.name(), false, order++,
                groups.getOrDefault(custom.key(), List.of())));
        }
        var total = result.stream().mapToInt(group -> group.contacts().size()).sum();
        return new MailDto.ContactBook(result, total);
    }

    public MailDto.Contact add(MailDto.ContactPayload payload) {
        var email = requireEmail(payload == null ? null : payload.email());
        var name = payload.name() == null || payload.name().isBlank() ? email : payload.name().trim();
        var groupKey = blankTo(payload.groupKey(), SOURCE_UNSORTED);
        var record = upsert(email, name, groupKey, false);
        return new MailDto.Contact(record.getMetadata().getName(), email, name, null, SOURCE_UNSORTED,
            SYSTEM_GROUPS.getOrDefault(groupKey, groupKey), groupKey, true);
    }

    public void move(MailDto.ContactMove payload) {
        var email = requireEmail(payload == null ? null : payload.email());
        var groupKey = blankTo(payload.groupKey(), SOURCE_UNSORTED);
        var name = payload.name() == null || payload.name().isBlank() ? email : payload.name().trim();
        upsert(email, name, groupKey, false);
    }

    /** Removes the address from the mailbox; derived addresses are only hidden. */
    public void remove(String email) {
        var normalized = requireEmail(email);
        var record = findContact(normalized);
        if (record == null) {
            var created = upsert(normalized, normalized, null, true);
            log.debug("Hid the derived address {} as {}", email, created.getMetadata().getName());
            return;
        }
        var spec = record.getSpec();
        if (spec != null && spec.getGroupKey() != null && !spec.getGroupKey().isBlank()) {
            spec.setHidden(true);
            client.update(record);
            return;
        }
        client.delete(record);
    }

    public MailDto.ContactGroup addGroup(MailDto.ContactGroupPayload payload) {
        var name = payload == null || payload.name() == null ? "" : payload.name().trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("分类名称不能为空");
        }
        var existing = groupByName(name);
        if (existing != null) {
            throw new IllegalArgumentException("已经有同名分类了");
        }
        var group = new MailContactGroup();
        var metadata = new Metadata();
        metadata.setName("mail-group-" + digest(name));
        group.setMetadata(metadata);
        group.setSpec(new MailContactGroup.Spec());
        group.getSpec().setName(name);
        group.getSpec().setOrder(nextGroupOrder());
        client.create(group);
        return new MailDto.ContactGroup(group.getMetadata().getName(), name, false,
            group.getSpec().getOrder(), List.of());
    }

    /** Deletes a group and keeps its addresses, which fall back to 手动添加. */
    public void deleteGroup(String key) {
        var group = client.fetch(MailContactGroup.class, key).orElse(null);
        if (group == null) {
            return;
        }
        for (var contact : contactsInGroup(key)) {
            if (contact.getSpec() != null) {
                contact.getSpec().setGroupKey(SOURCE_UNSORTED);
                client.update(contact);
            }
        }
        client.delete(group);
    }

    // ---------------------------------------------------------------------------------

    private void addDerived(Map<String, List<MailDto.Contact>> groups,
                            Map<String, String> seen,
                            Map<String, MailContact> overrides,
                            String sourceKey,
                            List<MailDto.Recipient> contacts) {
        for (var contact : contacts) {
            var email = contact.email() == null ? "" : contact.email().trim();
            var key = email.toLowerCase(Locale.ROOT);
            if (email.isBlank() || seen.containsKey(key)) {
                continue;
            }
            var override = overrides.get(key);
            if (override != null && Boolean.TRUE.equals(override.getSpec().getHidden())) {
                continue;
            }
            seen.put(key, sourceKey);
            var target = override != null && notBlank(override.getSpec().getGroupKey())
                ? override.getSpec().getGroupKey() : sourceKey;
            var displayName = override != null && notBlank(override.getSpec().getName())
                ? override.getSpec().getName() : contact.displayName();
            var recordName = override == null ? null : override.getMetadata().getName();
            groups.computeIfAbsent(target, ignored -> new ArrayList<>())
                .add(new MailDto.Contact(recordName, email, displayName, contact.avatar(), sourceKey,
                    SYSTEM_GROUPS.getOrDefault(sourceKey, sourceKey), target, true));
        }
    }

    private List<MailDto.Contact> storedContacts(Map<String, MailContact> overrides,
                                                 Map<String, String> seen) {
        var result = new ArrayList<MailDto.Contact>();
        for (var record : client.listAll(MailContact.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            var spec = record.getSpec();
            if (spec == null || spec.getEmail() == null || spec.getEmail().isBlank()) {
                continue;
            }
            if (Boolean.TRUE.equals(spec.getHidden())) {
                continue;
            }
            var key = spec.getEmail().trim().toLowerCase(Locale.ROOT);
            if (seen.containsKey(key)) {
                continue;
            }
            seen.put(key, SOURCE_UNSORTED);
            var groupKey = notBlank(spec.getGroupKey()) ? spec.getGroupKey() : SOURCE_UNSORTED;
            result.add(new MailDto.Contact(record.getMetadata().getName(), spec.getEmail().trim(),
                notBlank(spec.getName()) ? spec.getName() : spec.getEmail().trim(), null,
                SOURCE_UNSORTED, SYSTEM_GROUPS.getOrDefault(SOURCE_UNSORTED, SOURCE_UNSORTED), groupKey,
                true));
        }
        return result;
    }

    private List<MailDto.Recipient> adminContacts() {
        var admins = recipients.adminEmails();
        if (admins.isEmpty()) {
            return List.of();
        }
        return recipients.users("").stream()
            .filter(user -> admins.stream().anyMatch(email -> email.equalsIgnoreCase(user.email())))
            .toList();
    }

    private List<MailDto.Recipient> userContacts() {
        var admins = recipients.adminEmails().stream().map(String::toLowerCase).toList();
        return recipients.users("").stream()
            .filter(user -> !admins.contains(user.email().toLowerCase(Locale.ROOT)))
            .toList();
    }

    private List<MailDto.Recipient> visitorContacts() {
        return recipients.visitors("");
    }

    private List<MailDto.Recipient> linkContacts() {
        return recipients.linkApplications("");
    }

    private Map<String, MailContact> overrides() {
        var map = new LinkedHashMap<String, MailContact>();
        for (var record : client.listAll(MailContact.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            var spec = record.getSpec();
            if (spec != null && spec.getEmail() != null) {
                map.put(spec.getEmail().trim().toLowerCase(Locale.ROOT), record);
            }
        }
        return map;
    }

    private List<MailDto.ContactGroup> customGroups() {
        var groups = new ArrayList<MailDto.ContactGroup>();
        for (var group : client.listAll(MailContactGroup.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            var spec = group.getSpec();
            if (spec == null || spec.getName() == null) {
                continue;
            }
            groups.add(new MailDto.ContactGroup(group.getMetadata().getName(), spec.getName(),
                false, spec.getOrder() == null ? 100 : spec.getOrder(), List.of()));
        }
        groups.sort(Comparator.comparingInt(MailDto.ContactGroup::order));
        return groups;
    }

    private MailContactGroup groupByName(String name) {
        for (var group : client.listAll(MailContactGroup.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            if (group.getSpec() != null && name.equalsIgnoreCase(group.getSpec().getName())) {
                return group;
            }
        }
        return null;
    }

    private int nextGroupOrder() {
        var max = 100;
        for (var group : client.listAll(MailContactGroup.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            if (group.getSpec() != null && group.getSpec().getOrder() != null) {
                max = Math.max(max, group.getSpec().getOrder() + 10);
            }
        }
        return max;
    }

    private List<MailContact> contactsInGroup(String groupKey) {
        return client.listAll(MailContact.class, new ListOptions(), ExtensionUtil.defaultSort())
            .stream()
            .filter(record -> record.getSpec() != null && groupKey.equals(record.getSpec().getGroupKey()))
            .toList();
    }

    private MailContact findContact(String email) {
        var key = email.toLowerCase(Locale.ROOT);
        for (var record : client.listAll(MailContact.class, new ListOptions(),
            ExtensionUtil.defaultSort())) {
            var spec = record.getSpec();
            if (spec != null && spec.getEmail() != null
                && spec.getEmail().trim().toLowerCase(Locale.ROOT).equals(key)) {
                return record;
            }
        }
        return null;
    }

    private MailContact upsert(String email, String name, String groupKey, boolean hidden) {
        var record = findContact(email);
        if (record == null) {
            record = new MailContact();
            var metadata = new Metadata();
            metadata.setName("mail-contact-" + digest(email.toLowerCase(Locale.ROOT)));
            record.setMetadata(metadata);
            record.setSpec(new MailContact.Spec());
            record.getSpec().setEmail(email);
            record.getSpec().setName(name);
            record.getSpec().setGroupKey(groupKey);
            record.getSpec().setHidden(hidden ? Boolean.TRUE : null);
            client.create(record);
            return record;
        }
        record.getSpec().setName(name);
        record.getSpec().setGroupKey(groupKey);
        record.getSpec().setHidden(hidden ? Boolean.TRUE : null);
        client.update(record);
        return record;
    }

    private static String requireEmail(String email) {
        var normalized = email == null ? null : MailDispatchService.normalizeEmail(email.trim());
        if (normalized == null || !normalized.contains("@")) {
            throw new IllegalArgumentException("邮箱地址不合法");
        }
        return normalized;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankTo(String value, String fallback) {
        return notBlank(value) ? value : fallback;
    }

    private static String digest(String value) {
        try {
            var bytes = MessageDigest.getInstance("SHA-1")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            var builder = new StringBuilder();
            for (var index = 0; index < 6; index++) {
                builder.append(String.format("%02x", bytes[index]));
            }
            return builder.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}