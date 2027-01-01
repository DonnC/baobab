package com.baobab.server.mention;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.mention.BaobabMentions;
import com.baobab.core.mention.Mention;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants.CommentFields;
import com.baobab.core.utils.BaobabConstants.Resources;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.notification.Notices;
import com.baobab.server.sharing.People;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Checks the mentions in comments as they are saved and tells the people mentioned. Nobody learns about a record
 * through a mention: only those who can already open it are told, and an author can only name records they can open.
 */
@Service
public class Mentions implements BaobabMentions {
    private static final int MAX_MENTIONS = 50;
    private static final int MAX_PEOPLE = 20;
    private static final int MAX_EXCERPT = 200;

    private final GenericDocumentService documents;
    private final AuthorizedDocumentWriter writer;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;
    private final BResourceRegistry registry;
    private final People people;
    private final Notices notices;

    public Mentions(GenericDocumentService documents, AuthorizedDocumentWriter writer, BaobabRecordAccess access, BaobabSecurityService security,
            BResourceRegistry registry, People people, Notices notices, HookManager hooks) {
        this.documents = documents;
        this.writer = writer;
        this.access = access;
        this.security = security;
        this.registry = registry;
        this.people = people;
        this.notices = notices;
        hooks.registerSystemHook(HookEvent.BEFORE_SAVE, this::checkComment);
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::tellAboutComment);
        hooks.registerSystemHook(HookEvent.BEFORE_DELETE, this::checkCommentDelete);
    }

    @Override
    @Transactional
    public BaobabDocument comment(BaobabDocument record, String text) {
        writer.require(Resources.COMMENT, "CREATE");
        readable(typeOf(record), idOf(record));
        return writer.write(Resources.COMMENT, null, Map.of(CommentFields.TYPE, "Comment", CommentFields.REFERENCE_TYPE, typeOf(record),
                CommentFields.REFERENCE_ID, idOf(record), CommentFields.AUTHOR, TenantContext.requireCurrent().userId(),
                CommentFields.CONTENT, text == null ? "" : text), null);
    }

    @Override
    public List<Person> people(BaobabDocument record, String query, int limit) {
        return people(typeOf(record), idOf(record), query, limit);
    }

    public List<Person> people(String type, String key, String query, int limit) {
        writer.require(Resources.COMMENT, "CREATE");
        BaobabDocument record = readable(type, key);
        return people.search(query, Math.max(1, Math.min(limit, MAX_PEOPLE))).stream()
                .map(user -> new Person(user.getId().toString(), People.label(user), People.email(user), canOpen(user, type, record)))
                .toList();
    }

    @Override
    public String check(String before, String after) {
        if (after == null) return null;
        List<Mention> known = List.copyOf(Mention.in(before));
        if (Mention.in(after).size() > MAX_MENTIONS)
            throw new BaobabValidationException("Mention at most " + MAX_MENTIONS + " people and records at once.");
        return Mention.replace(after, mention -> {
            if (known.stream().anyMatch(mention::sameAs)) return mention.toString();
            if (mention.person()) {
                BaobabDocument user = people.active(mention.id()).orElseThrow(() ->
                        new BaobabValidationException(mention.label() + " cannot be mentioned, because they are not an active user."));
                return Mention.user(mention.id(), People.label(user)).toString();
            }
            if (!reachable(mention)) throw new BaobabValidationException(
                    mention.label() + " cannot be mentioned. It was removed, or you do not have access to it.");
            return mention.toString();
        });
    }

    @Override
    @Transactional
    public List<String> tell(BaobabDocument record, String before, String after) {
        return tell(record, before, after, DeskLinks.document(typeOf(record), record.getName()));
    }

    private List<String> tell(BaobabDocument record, String before, String after, String link) {
        List<Mention> known = List.copyOf(Mention.in(before));
        String type = typeOf(record), me = TenantContext.requireCurrent().userId();
        List<String> told = new ArrayList<>();
        for (Mention mention : Mention.in(after)) {
            if (!mention.person() || known.stream().anyMatch(mention::sameAs)) continue;
            BaobabDocument user = people.active(mention.id()).orElse(null);
            if (user == null || told.contains(People.email(user)) || People.email(user).equalsIgnoreCase(me) || !canOpen(user, type, record)) continue;
            told.add(People.email(user));
        }
        if (told.isEmpty()) return told;
        String text = Mention.plain(after).strip();
        notices.send(Baobab.notify(SystemEvents.MENTIONED).document(type, record.getName()).link(link)
                .to(told.stream().map(Recipient::user).toList())
                .data("mentioned_by", nameOfAuthor(me)).data("record", record.getName())
                .data("document_type", registry.getRequired(type).resourceLabel())
                .data("text", text.length() > MAX_EXCERPT ? text.substring(0, MAX_EXCERPT - 1).strip() + "…" : text));
        return told;
    }

    private void checkComment(Document saving, HookContext context) {
        if (!Resources.COMMENT.equals(context.documentType()) || !(saving instanceof BaobabDocument comment)) return;
        String person = personSaving();
        if (person != null) {
            // The server says who wrote a comment; only its author changes it.
            BaobabDocument old = context.oldDocument();
            if (old != null) {
                String author = text(old, CommentFields.AUTHOR);
                if (!person.equalsIgnoreCase(author))
                    throw new com.baobab.core.exception.BaobabPermissionDeniedException("Only the person who wrote this comment can change it.");
                setAuthor(comment, author);
            } else {
                setAuthor(comment, person);
            }
        }
        String text = content(comment);
        String checked = check(content(context.oldDocument()), text);
        if (checked != null && !checked.equals(text)) comment.getData().put(CommentFields.CONTENT, checked);
    }

    private void checkCommentDelete(Document deleting, HookContext context) {
        if (!Resources.COMMENT.equals(context.documentType()) || !(deleting instanceof BaobabDocument comment)) return;
        String person = personSaving();
        if (person == null || person.equalsIgnoreCase(text(comment, CommentFields.AUTHOR))) return;
        var roles = security.currentSnapshot().roles();
        if (roles.contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER) || roles.contains(BaobabSecurityService.ROLE_DEVELOPER)) return;
        throw new com.baobab.core.exception.BaobabPermissionDeniedException("Only the person who wrote this comment, or an administrator, can delete it.");
    }

    private static void setAuthor(BaobabDocument comment, String author) {
        if (comment instanceof com.baobab.core.document.Comment typed) typed.setCommentBy(author);
        else comment.getData().put(CommentFields.AUTHOR, author);
    }

    /** The signed-in person making a change, or null for system work. */
    private static String personSaving() {
        return TenantContext.current().filter(execution -> !execution.systemMode())
                .map(TenantExecution::userId).filter(id -> id != null && !id.isBlank()).orElse(null);
    }

    private void tellAboutComment(Document saved, HookContext context) {
        if (!Resources.COMMENT.equals(context.documentType()) || !(saved instanceof BaobabDocument comment)) return;
        String type = text(comment, CommentFields.REFERENCE_TYPE), text = content(comment);
        if (Mention.in(text).stream().noneMatch(Mention::person) || registry.find(type).isEmpty()) return;
        documents.getDocument(type, text(comment, CommentFields.REFERENCE_ID)).ifPresent(record -> {
            record.setResourceType(type);
            tell(record, content(context.oldDocument()), text, DeskLinks.document(type, record.getName()) + "?panel=comments");
        });
    }

    private boolean reachable(Mention mention) {
        if (registry.find(mention.type()).isEmpty()) return false;
        Optional<BaobabDocument> record = documents.getDocument(mention.type(), mention.id());
        return record.isPresent() && access.allows(mention.type(), BaobabRecordAccess.READ, record.get());
    }

    private boolean canOpen(BaobabDocument user, String type, BaobabDocument record) {
        TenantExecution current = TenantContext.requireCurrent();
        try {
            return security.callAsUser(current.tenantId(), People.email(user), () -> access.allows(type, BaobabRecordAccess.READ, record));
        } catch (BaobabPermissionDeniedException notYetActive) {
            return false;
        }
    }

    private BaobabDocument readable(String type, String key) {
        writer.require(type, BaobabRecordAccess.READ);
        return writer.find(type, key).orElseThrow(() -> new BaobabNotFoundException(type, key));
    }

    private String nameOfAuthor(String me) {
        return people.active(me).map(People::label).orElse(me);
    }

    private static String content(BaobabDocument comment) {
        return comment == null ? null : text(comment, CommentFields.CONTENT);
    }

    private static String text(BaobabDocument document, String field) {
        Object value = document.fieldValue(field);
        return value == null ? "" : value.toString();
    }

    private static String typeOf(BaobabDocument record) {
        return record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName();
    }

    private static String idOf(BaobabDocument record) {
        if (record.getId() == null) throw new BaobabValidationException("Save the record before commenting on it.");
        return record.getId().toString();
    }
}
