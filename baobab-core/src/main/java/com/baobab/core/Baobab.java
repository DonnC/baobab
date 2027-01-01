package com.baobab.core;

import com.baobab.core.ai.BaobabAi;
import com.baobab.core.async.AsyncRun;
import com.baobab.core.async.BaobabAsync;
import com.baobab.core.audit.BaobabActivity;
import com.baobab.core.audit.BaobabReference;
import com.baobab.core.audit.BaobabTrace;
import com.baobab.core.audit.BaobabTraces;
import com.baobab.core.backup.BaobabBackups;
import com.baobab.core.barcode.BaobabBarcode;
import com.baobab.core.batch.BaobabBatches;
import com.baobab.core.cache.BaobabCache;
import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.coalesce.BaobabCoalescing;
import com.baobab.core.coalesce.Coalesce;
import com.baobab.core.counter.BaobabCounters;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Stage;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.ephemeral.BaobabEphemeral;
import com.baobab.core.ephemeral.Ephemeral;
import com.baobab.core.exception.BaobabPrintException;
import com.baobab.core.files.BaobabFiles;
import com.baobab.core.generator.BaobabSchema;
import com.baobab.core.home.BaobabAppHomes;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.idempotency.BaobabIdempotencies;
import com.baobab.core.idempotency.BaobabIdempotency;
import com.baobab.rpa.AutomationManager;
import com.baobab.core.integration.BaobabIntegrationRequests;
import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.lock.BaobabLocks;
import com.baobab.core.mention.BaobabMentions;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.module.BaobabApps;
import com.baobab.core.notification.BaobabNotifications;
import com.baobab.core.notification.NotificationBuilder;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.presence.BaobabPresence;
import com.baobab.core.print.BaobabPdfRenderer;
import com.baobab.core.print.BaobabPrinting;
import com.baobab.core.progress.BaobabProgress;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.query.BaobabQueries;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.ranking.BaobabRankings;
import com.baobab.core.ranking.Ranking;
import com.baobab.core.redis.BaobabRedis;
import com.baobab.core.redis.BaobabRedisApps;
import com.baobab.core.registry.DocumentServiceProvider;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.report.BaobabReporting;
import com.baobab.core.security.BaobabConfirmations;
import com.baobab.core.security.BaobabConnectedApps;
import com.baobab.core.security.BaobabLinkedValues;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabRecordSharing;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSecurityPosture;
import com.baobab.core.security.BaobabSecurityPostureReader;
import com.baobab.core.servers.BaobabServers;
import com.baobab.core.service.BaobabFinalDocuments;
import com.baobab.core.service.DocumentCopy;
import com.baobab.core.service.DocumentService;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.settings.BaobabSettings;
import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.stream.BaobabStreams;
import com.baobab.core.tree.BaobabTrees;
import com.baobab.core.unique.BaobabUniques;
import com.baobab.core.unique.Uniques;
import com.baobab.core.usage.BaobabUsage;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.security.TenantContext;
import com.baobab.core.workflow.BaobabWorkflows;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Static access point to the framework's services from app code.
 *
 * Usage: Baobab.db().sql(...) | Baobab.get("Task", "TASK-001") |
 * Baobab.user().getUserEmail()
 */
@NullMarked
@Component
public class Baobab implements ApplicationContextAware, DisposableBean,
        ApplicationListener<ContextClosedEvent> {

    /**
     * Open application contexts, newest first. An application has one; tests may hold several, and when one
     * closes, static calls must fall back to a context that is still open rather than to the closed one.
     */
    private static final Deque<ApplicationContext> CONTEXTS = new ConcurrentLinkedDeque<>();
    private static volatile @Nullable ApplicationContext context;
    private @Nullable ApplicationContext own;

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        own = applicationContext;
        CONTEXTS.push(applicationContext);
        Baobab.context = applicationContext;
    }

    /**
     * A closing context leaves as soon as it starts closing, before its beans (its connection pool among them) are
     * destroyed, so no static call reaches a context that is half closed.
     */
    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        if (event.getApplicationContext() == own) destroy();
    }

    @Override
    public void destroy() {
        CONTEXTS.remove(own);
        Baobab.context = CONTEXTS.peekFirst();
    }

    /**
     * The database gateway. Raw SQL through it is read-only and takes an explicit
     * RawSqlMode; prefer {@link #sql(String, List)} for tenant-scoped reports.
     */
    public static BaobabDB db() {
        return getInstance(BaobabDB.class);
    }

    /**
     * The document lifecycle service: hooks, validation and history apply, permissions do not.
     * It trusts its caller, so check {@link #requirePermission(String, String)} before acting
     * on a request's behalf.
     */
    public static <T extends BaobabDocument> DocumentService<T> service(Class<T> docClass) {
        return DocumentServiceProvider.registry()
                .getService(docClass)
                .orElseThrow(() -> new IllegalStateException("No service registered for: " + docClass.getSimpleName()));
    }

    /**
     * Access the document service registry directly for dynamic dispatch.
     */
    public static DocumentServiceRegistry registry() {
        return getInstance(DocumentServiceRegistry.class);
    }

    /**
     * Access the global metadata registry.
     */
    public static BResourceRegistry meta() {
        return getInstance(BResourceRegistry.class);
    }

    /**
     * Access the hook manager.
     */
    public static HookManager hooks() {
        return getInstance(HookManager.class);
    }

    /**
     * Spring's caches in this server's memory, kept apart by workspace (what {@code @Cacheable} uses). For a cache
     * every server of the site shares, use {@link #cache(String)}.
     */
    public static BaobabCaches cache() {
        return getInstance(BaobabCaches.class);
    }

    public static BaobabMetrics metrics() {
        return getInstance(BaobabMetrics.class);
    }

    public static RealtimeService realtime() {
        return getInstance(RealtimeService.class);
    }

    /**
     * The current workspace's System Settings, as the framework applies them: regional formats and today's date,
     * security limits, upload rules, retention and the Desk announcement.
     *
     * <pre>{@code
     * LocalDate today = Baobab.settings().today();
     * String total = Baobab.settings().regional().amount(invoice.getTotal());
     * }</pre>
     */
    public static BaobabSettings settings() {
        return getInstance(BaobabSettingsProvider.class).current();
    }

    /**
     * The site's backups: what is kept, the next scheduled one, and {@code backUpNow()}. System Managers of the main
     * workspace only. See {@link com.baobab.core.backup.BaobabBackups}.
     *
     * <pre>{@code
     * String job = Baobab.backups().backUpNow();
     * }</pre>
     */
    public static BaobabBackups backups() {
        return getInstance(BaobabBackups.class);
    }

    /**
     * The servers running this site and what is wrong between them: a different site key, a files folder that is not
     * shared, versions that differ, no server running jobs. System Managers of the main workspace only. See
     * {@link com.baobab.core.servers.BaobabServers}.
     *
     * <pre>{@code
     * List<String> problems = Baobab.servers().problems();
     * }</pre>
     */
    public static BaobabServers servers() {
        return getInstance(BaobabServers.class);
    }

    /**
     * How Desk is used in this workspace: people signed in today, this week and this month, the most opened document
     * types (System Managers), and the signed-in person's own most opened types. See
     * {@link com.baobab.core.usage.BaobabUsage}.
     *
     * <pre>{@code
     * long today = Baobab.usage().signIns().today();
     * }</pre>
     */
    public static BaobabUsage usage() {
        return getInstance(BaobabUsage.class);
    }

    /**
     * Refuses a sensitive change until the signed-in person has confirmed who they are, on Baobab's own confirmation
     * page, within the last few minutes (System Settings sets how many). Desk and the portal client send them to that
     * page when this refuses ({@code CONFIRM_FIRST}, 403); afterwards they do the change again. See
     * {@link com.baobab.core.security.BaobabConfirmations}.
     */
    public static void requireConfirmed() {
        getInstance(BaobabConfirmations.class).require();
    }

    /**
     * Get the current authenticated user context.
     */
    public static BaobabLocal.Context user() {
        return BaobabLocal.get();
    }

    /**
     * Get the current active tenant ID.
     */
    public static String tenant() {
        return BaobabLocal.get().getTenantId();
    }

    /**
     * Read-only SQL limited to the current tenant. The query must select {@code tenant_id};
     * rows of other tenants are dropped. Each joined tenant-owned table needs its own
     * {@code tenant_id = ?} condition, because only the outer result is filtered.
     */
    public static List<Map<String, @Nullable Object>> sql(String query, List<?> params) {
        return db().sql(null, query, params, RawSqlMode.TENANT_SCOPED);
    }

    /**
     * Runs {@code work} in one database transaction: everything it saves is kept together, or nothing is when it
     * throws. Joins a transaction already running.
     */
    public static <T> T transaction(Supplier<T> work) {
        var template = new TransactionTemplate(
                getInstance(PlatformTransactionManager.class));
        return template.execute(status -> work.get());
    }

    /**
     * Locks one record until the current transaction ends: a second command on the same record waits for the first,
     * and commands on other records go on. Use it to keep a rule that reads then writes, such as a balance or stock
     * count, from being broken by two requests at once. Call it inside {@link #transaction(Supplier)}; false when the
     * record isn't there. Lock records in one order (by name, say) when a command locks several.
     * <pre>{@code
     * Baobab.transaction(() -> {
     *     Baobab.lock("Branch", branch);          // other requests for this branch wait here
     *     long onHand = countOnHand(branch);      // read...
     *     if (onHand < quantity) throw new BaobabValidationException("Only " + onHand + " in stock.");
     *     issue(branch, quantity);                // ...and write, with nobody in between
     *     return null;
     * });
     * }</pre>
     * There is no REST form: a lock lasts one transaction, which a single request already is.
     */
    public static boolean lock(String documentType, String name) {
        return db().lock(documentType, name);
    }

    /** Read-only SQL across every tenant, for framework and operator work. Never pass it user input. */
    public static List<Map<String, @Nullable Object>> sqlAcrossTenants(String query, List<?> params) {
        return db().sql(null, query, params, RawSqlMode.PRIVILEGED);
    }

    /**
     * Reads a document as the current user: empty when it does not exist or is outside their
     * record scope ({@link BaobabRecordScope}) and not shared with them, and
     * {@link BaobabPermissionDeniedException} when the user may not read it. Wrap trusted
     * work in {@link #asSystem(Supplier)}; services from {@link #service(Class)} never check.
     */
    public static Optional<BaobabDocument> get(String documentType, String name) {
        BaobabRecordAccess access = requireReach(documentType);
        return DocumentServiceProvider.registry()
                .getServiceByName(documentType)
                .flatMap(svc -> svc.getDocument(documentType, name).map(BaobabDocument.class::cast))
                .filter(record -> access.within(documentType, BaobabRecordAccess.READ, record));
    }

    /**
     * Fields of the records a record links to, as the current user may read them, named as Fill From names them:
     * {@code Baobab.linked("Task", "TASK-001", "project.client", "project.owner")}. {@code project.client.city} follows
     * one more Link (up to 3). Empty when the record is out of reach; a path the user may not read gives null.
     * See {@link com.baobab.core.security.BaobabLinkedValues}.
     */
    public static Map<String, @Nullable Object> linked(String documentType, String name, String... paths) {
        return get(documentType, name)
                .map(record -> linked(documentType, record, paths))
                .orElse(Map.of());
    }

    /**
     * Fields of the records {@code record} links to, as the current user may read them:
     * {@code Baobab.linked("Task", task, "project.client")}. For a record your code already holds, such as in a hook.
     */
    public static Map<String, @Nullable Object> linked(String documentType, BaobabDocument record, String... paths) {
        return getInstance(BaobabLinkedValues.class).values(documentType, record, List.of(paths));
    }

    /**
     * Printing saved records as HTML or PDF, with the caller's own access: {@code Baobab.print().pdf("Invoice", name, null)}.
     * See {@link com.baobab.core.print.BaobabPrinting}.
     */
    /** A QR code to make as PNG, SVG or a data address: {@code Baobab.qr(link).size(240).png()}. */
    public static BaobabBarcode qr(String text) {
        return BaobabBarcode.qr(text);
    }

    /** A barcode of the given format: {@code Baobab.barcode(Format.CODE_128, "INV-1").svg()}. */
    public static BaobabBarcode barcode(BaobabBarcode.Format format, String text) {
        return BaobabBarcode.of(format, text);
    }

    /**
     * Work over many items a page at a time, in the background, resuming where it stopped:
     * {@code Baobab.batches().over("Customer", filters).run("statements", "send", args)}. See
     * {@link com.baobab.core.batch.BaobabBatches}.
     */
    public static BaobabBatches batches() {
        return getInstance(BaobabBatches.class);
    }

    /**
     * Work on virtual threads, as the person who started it, with a time limit: several waits at once
     * ({@code group()}), many items a few at a time ({@code each}), one call with a fallback ({@code call}), or
     * without waiting ({@code background}, {@code afterCommit}). See {@link com.baobab.core.async.AsyncRun}.
     */
    public static AsyncRun async() {
        return getInstance(BaobabAsync.class).run();
    }

    /**
     * A cache shared by every server of the site (Redis), kept apart for each workspace:
     * {@code Baobab.cache("billing.rates").get(key, Rates.class, Duration.ofMinutes(10), this::fetch)} computes a
     * missing value once for the whole site. See {@link com.baobab.core.cache.BaobabCache}.
     */
    public static BaobabCache cache(String name) {
        return getInstance(BaobabSharedCaches.class).named(name);
    }

    /**
     * Locks shared by every server of the site, with a lease: {@code tryAcquire}, {@code acquire} (waits),
     * {@code withLock} (renews while the work runs) and {@code once} (at most once per period across servers). See
     * {@link com.baobab.core.lock.BaobabLocks}.
     */
    public static BaobabLocks locks() {
        return getInstance(BaobabLocks.class);
    }

    /**
     * Messages every server of the site receives at once: {@code publish(topic, Map.of("id", id))}, then
     * {@code subscribe(topic, handler)} or {@code @BaobabOnSiteEvent(topic)} on a bean method. Ids, not data. See
     * {@link com.baobab.core.siteevent.BaobabSiteEvents}.
     */
    public static BaobabSiteEvents siteEvents() {
        return getInstance(BaobabSiteEvents.class);
    }

    /**
     * Work done at most once for a key, whatever the retries: {@code Baobab.idempotent("billing.charge",
     * Duration.ofHours(24)).run(paymentId, Charge.class, () -> gateway.charge(...))} returns the first answer to every
     * repeat, on any server. See {@link com.baobab.core.idempotency.BaobabIdempotency}.
     */
    public static BaobabIdempotency idempotent(String name, Duration kept) {
        return getInstance(BaobabIdempotencies.class).named(name, kept);
    }

    /**
     * Limits counted on every server of the site: {@code Baobab.limits().rate("billing.quote", 100,
     * Duration.ofMinutes(1)).require(customerId)} refuses with 429 once used up; {@code attempts(...)} locks after
     * too many tries. See {@link com.baobab.core.limit.BaobabLimits}.
     */
    public static BaobabLimits limits() {
        return getInstance(BaobabLimits.class);
    }

    /**
     * Direct Redis in an app's own key space, for what the framework's shared parts do not cover:
     * {@code Baobab.redis("loan").command("HINCRBY", "branch-totals", "harare", "1250")}. Needs Redis. See
     * {@link com.baobab.core.redis.BaobabRedis}.
     */
    public static BaobabRedis redis(String app) {
        return getInstance(BaobabRedisApps.class).app(app);
    }

    /**
     * Short-lived values every server shares: one-time tokens ({@code issue} and {@code take}), confirmation codes, wizard
     * drafts. {@code Baobab.ephemeral("loan.offer-links").keptFor(Duration.ofHours(24)).issue(offer)}. See
     * {@link com.baobab.core.ephemeral.BaobabEphemeral}.
     */
    public static Ephemeral ephemeral(String name) {
        return getInstance(BaobabEphemeral.class).named(name);
    }

    /**
     * A top list every server shares: {@code Baobab.rankings("task.most-opened").add(project)}, then {@code top(10)}.
     * See {@link com.baobab.core.ranking.BaobabRankings}.
     */
    public static Ranking rankings(String name) {
        return getInstance(BaobabRankings.class).named(name);
    }

    /**
     * A per-day count of different things every server shares: {@code Baobab.uniques("desk.people").add(user)}, then
     * {@code count()} or {@code countLastDays(7)}. See {@link com.baobab.core.unique.BaobabUniques}.
     */
    public static Uniques uniques(String name) {
        return getInstance(BaobabUniques.class).named(name);
    }

    /**
     * Folds a burst of the same work into at most one run per window across every server, plus one at the window's
     * end if it was asked for again: {@code Baobab.coalesce("search.reindex.Invoice").atMostEvery(Duration.ofSeconds(10)).run(work)}.
     * See {@link com.baobab.core.coalesce.BaobabCoalescing}.
     */
    public static Coalesce coalesce(String name) {
        return getInstance(BaobabCoalescing.class).named(name);
    }

    /**
     * Streams of events every server shares, kept in order: {@code Baobab.streams().named("billing.payments").add(data)}
     * and {@code @BaobabOnStream(stream, group)} to handle each event once per group. See
     * {@link com.baobab.core.stream.BaobabStreams}.
     */
    public static BaobabStreams streams() {
        return getInstance(BaobabStreams.class);
    }

    /**
     * Who has a record open and who is changing it, on every server: {@code Baobab.presence().here("Loan", "LN-1",
     * editing)}. See {@link com.baobab.core.presence.BaobabPresence}.
     */
    public static BaobabPresence presence() {
        return getInstance(BaobabPresence.class);
    }

    /**
     * Live progress of long work, shared by every server and sent to the person it belongs to:
     * {@code Baobab.progress("import:" + id).start(rows, "Checking").add(1)...finish("Done")}. See
     * {@link com.baobab.core.progress.BaobabProgressTracker}.
     */
    public static BaobabProgress progress(String key) {
        return getInstance(BaobabProgressTracker.class).of(key);
    }

    /**
     * Counters shared by every server: {@code Baobab.counters().named("billing.quotes").add(customerId)}, and
     * {@code recordChanges("Loan")} for cache keys that move on when records change. See
     * {@link com.baobab.core.counter.BaobabCounters}.
     */
    public static BaobabCounters counters() {
        return getInstance(BaobabCounters.class);
    }

    public static BaobabPrinting print() {
        return getInstance(BaobabPrinting.class);
    }

    /**
     * Turns any HTML an app builds into a PDF, safely: {@code Baobab.pdf().render(html, out)}. Needs the baobab-pdf
     * module or another {@link com.baobab.core.print.BaobabPdfRenderer}; throws {@code BaobabPrintException} without one.
     */
    public static BaobabPdfRenderer pdf() {
        if (context == null) {
            throw new IllegalStateException("Baobab framework not initialized. Ensure Spring application is running.");
        }
        BaobabPdfRenderer found = context.getBeanProvider(BaobabPdfRenderer.class).getIfAvailable();
        if (found == null) {
            throw new BaobabPrintException(BaobabPrintException.Reason.NOT_INSTALLED,
                    "This server makes no PDF files: the baobab-pdf module is not installed.");
        }
        return found;
    }

    /**
     * A notification about a named event, sent to people on one or more channels:
     * {@code Baobab.notify("task.assigned").document(task).to(Recipient.user(email)).send()}.
     * It is recorded with the caller's transaction and sent after commit.
     */
    public static NotificationBuilder notify(String event) {
        return getInstance(BaobabNotifications.class).notify(event);
    }

    /**
     * The plain value of a Secret (Password) field on a saved record, for trusted server code that must use a stored
     * credential, such as calling a supplier's API. Use it at the point of use and never return, log or store it:
     * REST, Desk, lists, Version history, imports, templates and the assistant only ever see {@code {"isSet": true}}.
     * For a column of a table field pass {@code "table.column"}. {@code null} when the field is empty.
     */
    public static @Nullable String secret(BaobabDocument document, String field) {
        return getInstance(BaobabSecrets.class).reveal(document, field);
    }

    /** A notification whose subject, body and channels the code gives. */
    public static NotificationBuilder notification() {
        return getInstance(BaobabNotifications.class).notification();
    }

    /**
     * The record of a single document type (settings, for example): the saved one, or a new unsaved one with the
     * type's defaults. Like {@link #service(Class)} it trusts its caller and checks no permission, because code
     * reads its settings to apply them; save changes with {@code Baobab.service(type).save(record)}.
     */
    public static <T extends BaobabDocument> T single(Class<T> type) {
        return service(type).getSingle(type.getSimpleName());
    }

    /** {@link #single(Class)} for a document type without a class in your code. */
    public static BaobabDocument single(String documentType) {
        return getInstance(GenericDocumentService.class).getSingle(documentType);
    }

    /**
     * Lists documents as the current user: READ permission required, record scopes applied, equality filters on
     * {@code equals}. Use it when an app works with another app's documents without depending on its classes.
     */
    public static List<BaobabDocument> list(String documentType, Map<String, @Nullable Object> equals, int limit) {
        BaobabRecordAccess access = requireReach(documentType);
        List<FilterCriterion> filters = new ArrayList<>();
        equals.forEach((field, value) -> filters.add(new FilterCriterion(field, SqlFilterOperator.EQ, value)));
        filters.addAll(access.conditions(documentType, BaobabRecordAccess.READ, filters));
        return untyped(documentType).getList(documentType, filters, limit, 0);
    }

    /**
     * A query of one document type as the current user may read it: columns, link paths ({@code "customer.region"}),
     * formulas, filters, groups and totals, run as one SQL statement with their permissions, record limits and hidden
     * fields applied. See {@link com.baobab.core.query.BaobabQuery}.
     *
     * <pre>{@code
     * Baobab.query("SalesInvoice").groupBy("customer.region").sum("total", "invoiced").count("invoices").rows();
     * }</pre>
     */
    public static BaobabQuery query(String documentType) {
        return getInstance(BaobabQueries.class).query(documentType);
    }

    /**
     * Saved reports (Report records): a page of rows, or an export as a background job that notifies the person when
     * the file is ready. App reports implement {@link com.baobab.core.report.BaobabReportSource}.
     */
    public static BaobabReporting reports() {
        return getInstance(BaobabReporting.class);
    }

    /**
     * Files app code makes, stored like uploads: in a folder, private or public, optionally attached to a record.
     * See {@link com.baobab.core.files.BaobabFiles}.
     */
    public static BaobabFiles files() {
        return getInstance(BaobabFiles.class);
    }

    /**
     * Turning installed apps off and on, without uninstalling them and without a restart. See
     * {@link com.baobab.core.module.BaobabApps}.
     */
    public static BaobabApps apps() {
        return getInstance(BaobabApps.class);
    }

    /**
     * How this workspace is protected: password length, sign-in limits, session length, directory sign-in, when the
     * site key was rotated, how many System Managers and API secrets there are. Facts only, never secret values; for
     * System Managers of the main workspace and server code. See {@link com.baobab.core.security.BaobabSecurityPosture}.
     */
    public static BaobabSecurityPosture securityPosture() {
        return getInstance(BaobabSecurityPostureReader.class).read();
    }

    /** A query from its plain-data form, as a saved report or REST holds it. */
    public static BaobabQuery query(BaobabQuery.Spec spec) {
        return getInstance(BaobabQueries.class).query(spec);
    }

    /**
     * What the current user may read of a document type, for SQL of your own: the ids within their permissions, record
     * scopes and shares, the fields hidden from them, and the records themselves with field policies applied.
     */
    public static BaobabReadableRecords.Readable readable(String documentType) {
        return getInstance(BaobabReadableRecords.class).of(documentType);
    }

    private static BaobabRecordAccess requireReach(String documentType) {
        BaobabRecordAccess access = getInstance(BaobabRecordAccess.class);
        if (!access.canReach(documentType, BaobabRecordAccess.READ)) {
            requirePermission(documentType, BaobabRecordAccess.READ);
        }
        return access;
    }

    /**
     * Submit, cancel and amend for a final document type (one with {@code "submittable": true}), as the current user:
     * {@code Baobab.documents("Timesheet").submit("TS-0042")}. See {@link com.baobab.core.service.BaobabFinalDocuments}.
     */
    public static FinalDocuments documents(String documentType) {
        return new FinalDocuments(documentType, getInstance(BaobabFinalDocuments.class));
    }

    /** The final-document steps for one document type; see {@link #documents(String)}. */
    public record FinalDocuments(String documentType, BaobabFinalDocuments steps) {
        /** Draft to Submitted. */
        public BaobabDocument submit(String name) { return steps.submit(documentType, name); }
        /** Submitted to Cancelled, with why; refused while submitted records still link to it. */
        public BaobabDocument cancel(String name, String reason) { return steps.cancel(documentType, name, reason); }
        /** A new draft from a cancelled record, named with a revision suffix; returns the draft. */
        public BaobabDocument amend(String name) { return steps.amend(documentType, name); }
        /**
         * Submits every draft the filters match, in the background as the current person; returns the background job.
         * Each record is checked and saved on its own, so one refusal doesn't stop the rest.
         */
        public String submitAll(List<FilterCriterion> filters) {
            return steps.submitAll(documentType, filters);
        }
        /** Cancels every submitted record the filters match, with one reason, in the background; returns the job. */
        public String cancelAll(List<com.baobab.core.persistence.FilterCriterion> filters, String reason) {
            return steps.cancelAll(documentType, filters, reason);
        }
    }

    /**
     * Creates a document as the current user: CREATE permission required, and the document's own service, hooks
     * and validation run as for any save.
     */
    public static BaobabDocument create(String documentType, Map<String, @Nullable Object> values) {
        requirePermission(documentType, "CREATE");
        DocumentService<BaobabDocument> service = untyped(documentType);
        BaobabDocument document;
        try {
            // The document's own class when it has one, so its service, hooks and validation see what they expect.
            document = service.getDocClass() == BaobabDocument.class ? new GenericDocument()
                    : service.getDocClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot create a " + documentType, failure);
        }
        document.setResourceType(documentType);
        return service.insert(documentType, service.applyInput(documentType, document, values));
    }

    /**
     * The values a new record may take from this one, as Desk's Duplicate does: without its id, name and owner,
     * fields marked {@code no_copy}, unique fields and passwords. Change what differs and pass them to {@link #create}.
     */
    public static Map<String, @Nullable Object> copyValues(BaobabDocument record) {
        return DocumentCopy.values(meta(), record);
    }

    @SuppressWarnings("unchecked")
    private static DocumentService<BaobabDocument> untyped(String documentType) {
        return (DocumentService<BaobabDocument>) DocumentServiceProvider.registry().getServiceByName(documentType)
                .orElseThrow(() -> new IllegalArgumentException("No document type " + documentType));
    }

    /** Whether the current user may perform {@code action} (READ, CREATE, WRITE, DELETE, DESIGN) on the document. */
    public static boolean can(String documentType, String action) {
        return getInstance(BaobabSecurityService.class).hasDocumentPermission(documentType, action);
    }

    /**
     * Whether the current user may perform {@code action} on this record: their role, the record scopes and, for READ
     * and WRITE, a share. {@link BaobabRecordAccess#DIRECT} asks whether they reach it without a share.
     */
    public static boolean can(BaobabDocument record, String action) {
        return getInstance(BaobabRecordAccess.class).allows(
                record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName(), action, record);
    }

    /** Shares one record with a user or role: {@code Baobab.sharing().share(task, RecordGrant.user(email).edit())}. */
    public static BaobabRecordSharing sharing() {
        return getInstance(BaobabRecordSharing.class);
    }

    /**
     * Bots: start one, read a run or pause it, from any code including another bot's step, with the same rules as
     * REST: {@code Baobab.bots().start("supplier-onboarding", null, "supplier:" + name, Map.of(), StartOptions.about("Supplier", name))}.
     * The same contract as the Java SDK's AutomationClient. Throws a configuration error while bots are off.
     */
    public static AutomationManager bots() {
        return getInstance(AutomationManager.class);
    }

    /** Approval workflows: {@code Baobab.workflow().act(loan, "Approve", Act.reason("Within limit"))}. */
    public static BaobabWorkflows workflow() {
        return getInstance(BaobabWorkflows.class);
    }

    /**
     * Where a record stands, whatever its workflow calls its states: {@code Baobab.stage(loan).isApproved()},
     * {@code isDraft()}, {@code isInReview()}, {@code isReturned()}, {@code isRejected()}, {@code isSubmitted()},
     * {@code isCancelled()}, {@code isFinished()}. See {@link Stage}.
     */
    public static Stage stage(BaobabDocument record) {
        return workflow().stage(record);
    }

    /** Where a record the signed-in user may read stands: {@code Baobab.stage("Loan", "LN-0042").isApproved()}. */
    public static Stage stage(String documentType, String name) {
        return workflow().stage(documentType, name);
    }

    /** Applications people sign in to with their Baobab account: {@code Baobab.connectedApps().newSecret(name)}. */
    public static BaobabConnectedApps connectedApps() {
        return getInstance(BaobabConnectedApps.class);
    }

    /** An app's home page for the current user, and the numbers and lists on it: {@code Baobab.homes().home("task")}. */
    public static BaobabAppHomes homes() {
        return getInstance(BaobabAppHomes.class);
    }

    /**
     * The reference of the running request or job, such as {@code 7K4M2Q}, to show to people and search
     * for later; empty outside both.
     */
    public static Optional<String> reference() {
        return BaobabReference.current();
    }

    /**
     * What people did and what happened to records. An app records its own steps and asks where a record is:
     * {@code Baobab.activity().record("loan.submitted", loan)}, {@code Baobab.activity().latest(loan, "loan.*")}.
     */
    public static BaobabActivity activity() {
        return getInstance(BaobabActivity.class);
    }

    /**
     * Integration Request records: calls to or from other systems, kept to look at later. A plain record; saving one
     * sends, waits for and retries nothing: {@code Baobab.integrationRequests().save(IntegrationRequest.outbound("fiscal", "submit"))}.
     */
    public static BaobabIntegrationRequests integrationRequests() {
        return getInstance(BaobabIntegrationRequests.class);
    }

    /** The exceptions and activity behind a reference, as the current user may read them. */
    public static BaobabTrace trace(String reference) {
        return getInstance(BaobabTraces.class).find(reference);
    }

    /** The workspace's model for an app's own features: {@code Baobab.ai().client().prompt().user(text).call().content()}. */
    public static BaobabAi ai() {
        return getInstance(BaobabAi.class);
    }

    /** Comments that mention people, and the same for an app's own texts: {@code Baobab.mentions().comment(task, text)}. */
    public static BaobabMentions mentions() {
        return getInstance(BaobabMentions.class);
    }

    /**
     * Records of a tree document type as the current user may read them:
     * {@code Baobab.tree("Account").children("Assets", 50, 0)}, {@code roots}, {@code ancestors}, {@code descendants}, {@code isUnder}.
     */
    public static BaobabTrees.Tree tree(String documentType) {
        return getInstance(BaobabTrees.class).of(documentType);
    }

    /** Where the database differs from the document definitions: {@code Baobab.schema().differences("Task")}. */
    public static BaobabSchema schema() {
        return getInstance(BaobabSchema.class);
    }

    /** Throws {@link BaobabPermissionDeniedException} (403) unless the current user may perform {@code action}. */
    public static void requirePermission(String documentType, String action) {
        if (!can(documentType, action)) {
            throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT)
                    + " " + documentType);
        }
    }

    /** Runs {@code work} as the framework in the current tenant, with every permission check passing. */
    public static <T> T asSystem(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), work);
    }

    private static <T> T getInstance(Class<T> beanClass) {
        if (context == null) {
            throw new IllegalStateException("Baobab framework not initialized. Ensure Spring application is running.");
        }
        return context.getBean(beanClass);
    }
}
