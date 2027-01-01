package com.baobab.core.batch;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContext;
import com.baobab.core.job.JobContinuation;
import com.baobab.core.job.JobManager;
import com.baobab.core.job.JobOptions;
import com.baobab.core.job.JobQueues;
import com.baobab.core.job.JobResult;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabPages;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.query.BaobabQuery;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.DocumentService;
import com.baobab.core.service.GenericDocumentService;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.util.ClassUtils;

/**
 * Work over many items, a page at a time, in the background: every record a filter matches, or every item a
 * {@link BaobabBatchSource} gives. Each page is one step of a resumable background job: the handler does the page and
 * commits it, then the job saves where it got to and its counts, so a stopped server or a retry carries on from the
 * next page instead of starting again. The result adds up exactly what was done, failed and skipped.
 *
 * <pre>{@code
 * String job = Baobab.batches().over("Customer", List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Active")))
 *         .pageSize(200).label("December statements")
 *         .run("statements", "send", Map.of("month", "2026-12"));
 *
 * @Component("statements")
 * class Statements {
 *     public BatchOutcome send(BatchPage page) { ... return BatchOutcome.done(page.items().size()); }
 * }
 * }</pre>
 *
 * A batch over records runs as the person who started it: only records they may read, without their hidden fields.
 * {@code asSystem()} reads every record, for trusted framework and app code.
 */
@Component(BaobabBatches.BEAN)
public class BaobabBatches {
    static final String BEAN = "baobabBatches";
    private static final Logger LOG = LoggerFactory.getLogger(BaobabBatches.class);

    private final ApplicationContext context;
    private final ObjectProvider<JobManager> jobs;
    private final ObjectProvider<BaobabDB> db;
    private final ObjectProvider<BResourceRegistry> registry;
    private final ObjectProvider<BaobabSecurityService> security;
    private final ObjectProvider<BaobabRecordAccess> access;
    private final ObjectProvider<BaobabReadableRecords> readable;

    public BaobabBatches(ApplicationContext context, ObjectProvider<JobManager> jobs, ObjectProvider<BaobabDB> db,
                         ObjectProvider<BResourceRegistry> registry, ObjectProvider<BaobabSecurityService> security,
                         ObjectProvider<BaobabRecordAccess> access, ObjectProvider<BaobabReadableRecords> readable) {
        this.context = context;
        this.jobs = jobs;
        this.db = db;
        this.registry = registry;
        this.security = security;
        this.access = access;
        this.readable = readable;
    }

    /** Every record of {@code documentType} the filters match. */
    public Batch over(String documentType, List<FilterCriterion> filters) {
        registry.getObject().getRequired(documentType);
        return new Batch(documentType, filters == null ? List.of() : List.copyOf(filters), null);
    }

    /** Every item the source bean gives. */
    public Batch from(String sourceBean) {
        if (!(context.getBean(sourceBean) instanceof BaobabBatchSource))
            throw new BaobabValidationException(sourceBean + " is not a BaobabBatchSource bean.");
        return new Batch(null, List.of(), sourceBean);
    }

    /** A batch being set up; {@link #run} starts it. */
    public final class Batch {
        private final String type;
        private final List<FilterCriterion> filters;
        private final String source;
        private int size;
        private List<String> fields = List.of();
        private String label;
        private String queue = JobQueues.NORMAL;
        private Duration timeout;
        private boolean system;
        private String referenceType;
        private String referenceName;
        private String whenFailed;

        private Batch(String type, List<FilterCriterion> filters, String source) {
            this.type = type;
            this.filters = filters;
            this.source = source;
        }

        /**
         * Items per page (the framework's page size, 200, unless given; more than 1,000 is read as 1,000). It changes
         * how many steps the batch takes, never what it reads.
         */
        public Batch pageSize(int size) {
            this.size = BaobabPages.size(size);
            return this;
        }

        /**
         * Reads only these fields of each record, as rows ({@code Map}) with {@code id}, instead of whole records:
         * a page of 200 narrow rows holds a fraction of the memory of 200 records with hundreds of fields.
         *
         * <pre>{@code
         * Baobab.batches().over("Item", filters).select("name", "price").run("pricing", "raise", Map.of("percent", 5));
         * // in raise(BatchPage page): for (Map<String, Object> item : page.rows()) { ... item.get("price") ... }
         * }</pre>
         */
        public Batch select(String... fields) {
            if (type == null) throw new BaobabValidationException("select is for a batch over a document type.");
            this.fields = List.of(fields);
            return this;
        }

        public Batch label(String label) {
            this.label = label;
            return this;
        }

        /** The background job queue (normal unless given), such as {@code long} for slow pages. */
        public Batch queue(String queue) {
            this.queue = queue;
            return this;
        }

        /** The most time the whole batch may run, across its pages; none unless given. */
        public Batch timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /** Reads every record, not only those the person starting it may read. For trusted code. */
        public Batch asSystem() {
            this.system = true;
            return this;
        }

        /** The record the batch is about, shown on its background job. */
        public Batch about(String documentType, String name) {
            this.referenceType = documentType;
            this.referenceName = name;
            return this;
        }

        /**
         * A method on the handler's bean, {@code method(Map<String, Object> arguments, String reason)}, called once when
         * the batch gives up: a page, its read or its count failed on every try. Use it to settle what the batch was
         * doing, such as marking a send as partly done, so nothing waits for a batch that has stopped.
         * <pre>{@code
         * Baobab.batches().over("Invoice", filters).whenFailed("importStopped").run("invoiceImport", "page", args);
         * public void importStopped(Map<String, Object> arguments, String reason) { ... }
         * }</pre>
         */
        public Batch whenFailed(String method) {
            this.whenFailed = method;
            return this;
        }

        /** Starts the batch; returns its background job. {@code bean.method(BatchPage)} handles each page. */
        public String run(String bean, String method, Map<String, Object> arguments) {
            handler(bean, method);
            if (whenFailed != null) failedHandler(bean, whenFailed);
            TenantExecution caller = TenantContext.requireCurrent();
            Map<String, Object> args = new LinkedHashMap<>();
            if (type != null) {
                args.put("type", type);
                args.put("filters", BatchFilters.write(filters));
            } else {
                args.put("source", source);
            }
            args.put("bean", bean);
            args.put("method", method);
            if (whenFailed != null) args.put("when_failed", whenFailed);
            args.put("arguments", arguments == null ? Map.of() : arguments);
            args.put("size", BaobabPages.size(size));
            if (!fields.isEmpty()) args.put("select", fields);
            args.put("user", caller.userId());
            args.put("system", system || caller.systemMode());
            return jobs.getObject().enqueue(BEAN, "step", args, JobOptions.builder()
                    .label(label == null ? "Batch: " + bean + "." + method : label).queue(queue).timeout(timeout)
                    .referenceType(referenceType).referenceName(referenceName).build());
        }
    }

    /**
     * One page: reads it after where the last one ended, hands it to the handler, then records where it got to and
     * the counts. The page's own writes are the handler's; a failed page fails the job, and a retry runs it again.
     */
    @BaobabJob(label = "Batch", resumable = true, queue = JobQueues.NORMAL)
    @SuppressWarnings("unchecked")
    public JobContinuation step(JobContext job) {
        job.checkActive();
        Map<String, Object> args = job.arguments();
        Map<String, Object> at = new LinkedHashMap<>(job.checkpoint());
        Map<String, Object> handlerArguments = args.get("arguments") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        int size = BaobabPages.size(((Number) args.getOrDefault("size", 0)).intValue());
        String after = (String) at.get("after");
        int number = ((Number) at.getOrDefault("pages", 0)).intValue() + 1;
        boolean system = Boolean.TRUE.equals(args.get("system"));
        String user = (String) args.get("user");

        // The last page reaches the handler even when it is empty, so work that settles at the end always runs.
        int attempt = ((Number) at.getOrDefault("attempt", 0)).intValue() + 1;
        BatchOutcome outcome;
        Page page;
        try {
            // The count and the read are retried like the page: a dropped connection while reading is no different.
            page = as(job.tenant(), user, system, () -> {
                if (at.get("total") == null) at.put("total", count(args, handlerArguments, system));
                return read(args, handlerArguments, after, size, system);
            });
            Page read = page;
            outcome = read.items().isEmpty() && read.next() != null ? BatchOutcome.done(0)
                    : as(job.tenant(), user, system, () -> handle(args, new BatchPage(number, read.items(), handlerArguments, job.name(), read.next() == null, attempt)));
        } catch (RuntimeException failed) {
            if (attempt >= BatchPage.MAX_ATTEMPTS) {
                failedCallback(job.tenant(), user, system, args, handlerArguments, failed);
                throw failed;
            }
            // A deadlock, a failover or a busy service: the same page runs again after a short wait, from where it
            // started. Handlers keep pages safe to run twice. Waits 1, 2, 4 and 8 seconds between tries.
            LOG.warn("Batch {} page {} failed (try {} of {}), trying it again: {}", job.name(), number, attempt, BatchPage.MAX_ATTEMPTS, failed.getMessage());
            at.put("attempt", attempt);
            job.checkpoint(at);
            try {
                Thread.sleep(1000L << (attempt - 1));
            } catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
            }
            long seenSoFar = ((Number) at.getOrDefault("seen", 0)).longValue();
            long totalSoFar = at.get("total") instanceof Number known ? known.longValue() : 0;
            return JobContinuation.again(totalSoFar > 0 ? (int) Math.min(99, seenSoFar * 100 / totalSoFar) : 0);
        }
        at.remove("attempt");

        long done = add(at, "done", outcome.done());
        long failed = add(at, "failed", outcome.failed());
        long skipped = add(at, "skipped", outcome.skipped());
        long seen = add(at, "seen", page.items().size());
        if (!page.items().isEmpty()) at.put("pages", number);
        at.put("after", page.next());
        job.checkpoint(at);
        long total = ((Number) at.get("total")).longValue();
        if (page.next() == null) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("items", seen);
            result.put("done", done);
            result.put("failed", failed);
            result.put("skipped", skipped);
            result.put("pages", at.getOrDefault("pages", 0));
            job.result(JobResult.json(result));
            return JobContinuation.done();
        }
        int progress = total > 0 ? (int) Math.min(99, seen * 100 / total) : 0;
        return JobContinuation.again(progress);
    }

    private record Page(List<?> items, String next) {
    }

    /** The next page: records after the last id, as the person who started it, or the source's next slice. */
    private Page read(Map<String, Object> args, Map<String, Object> handlerArguments, String after, int size, boolean system) {
        String source = (String) args.get("source");
        if (source != null) {
            BaobabBatchSource.Slice slice = context.getBean(source, BaobabBatchSource.class).next(handlerArguments, after, size);
            if (slice.items().size() > size)
                throw new BaobabValidationException(source + " returned " + slice.items().size() + " items for a page of " + size + ".");
            // An empty slice that still has a next cursor is a page whose items were all left out (such as disabled
            // people), not the end; it ends only when there is no next cursor, or the cursor stops moving.
            String next = slice.nextAfter() == null || slice.nextAfter().equals(after) ? null : slice.nextAfter();
            return new Page(slice.items(), next);
        }
        String type = (String) args.get("type");
        if (args.get("select") instanceof List<?> picked) {
            // Narrow rows through the query builder, which applies the reader's record limits and hidden fields itself.
            scoped(type, List.of(), system);
            BaobabQuery query = Baobab.query(type).select(picked.stream().map(String::valueOf).toArray(String[]::new));
            BatchFilters.read(args.get("filters")).forEach(query::where);
            BaobabQuery.QueryPage rows = query.pageAfter(after, size);
            return new Page(rows.rows(), rows.more() ? rows.next() : null);
        }
        List<FilterCriterion> filters = scoped(type, BatchFilters.read(args.get("filters")), system);
        DocumentService<? extends BaobabDocument> service = documents(type);
        List<? extends BaobabDocument> records = BaobabPages.page((where, order, n) -> service.getList(type, where, order, n, 0),
                filters, after == null ? null : UUID.fromString(after), size);
        if (!system) {
            Set<String> hidden = readable.getObject().of(type).hiddenFields();
            records.forEach(record -> hidden.forEach(record.getData()::remove));
        }
        String next = records.size() < size ? null : String.valueOf(records.get(records.size() - 1).getId());
        return new Page(records, next);
    }

    private long count(Map<String, Object> args, Map<String, Object> handlerArguments, boolean system) {
        String source = (String) args.get("source");
        if (source != null) return context.getBean(source, BaobabBatchSource.class).count(handlerArguments);
        String type = (String) args.get("type");
        return db.getObject().count(registry.getObject().getRequired(type), scoped(type, BatchFilters.read(args.get("filters")), system));
    }

    /** The filters, plus the starter's record limits when the batch runs as them; refused without read access. */
    private List<FilterCriterion> scoped(String type, List<FilterCriterion> filters, boolean system) {
        if (system) return filters;
        if (!security.getObject().hasDocumentPermission(type, BaobabRecordAccess.READ))
            throw new BaobabPermissionDeniedException("The person who started this batch may not read " + type + ".");
        List<FilterCriterion> all = new ArrayList<>(filters);
        all.addAll(access.getObject().conditions(type, BaobabRecordAccess.READ));
        return all;
    }

    @SuppressWarnings("unchecked")
    private DocumentService<? extends BaobabDocument> documents(String type) {
        return context.getBean(DocumentServiceRegistry.class).getServiceByName(type)
                .orElseGet(() -> context.getBean(GenericDocumentService.class));
    }

    private BatchOutcome handle(Map<String, Object> args, BatchPage page) {
        Object bean = context.getBean((String) args.get("bean"));
        Method method = handler((String) args.get("bean"), (String) args.get("method"));
        try {
            Object outcome = method.invoke(bean, page);
            return outcome instanceof BatchOutcome counted ? counted : BatchOutcome.done(page.items().size());
        } catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException("Batch page " + page.number() + " failed: " + cause.getMessage(), cause);
        } catch (IllegalAccessException closed) {
            throw new IllegalStateException(closed);
        }
    }

    /** Tells the handler's when-failed method that the batch gave up; its own failure is logged, not thrown. */
    private void failedCallback(String tenant, String user, boolean system, Map<String, Object> args,
                                Map<String, Object> handlerArguments, RuntimeException failed) {
        Object name = args.get("when_failed");
        if (name == null) return;
        String reason = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
        try {
            Object bean = context.getBean((String) args.get("bean"));
            Method method = failedHandler((String) args.get("bean"), String.valueOf(name));
            as(tenant, user, system, () -> {
                try {
                    method.invoke(bean, handlerArguments, reason);
                } catch (InvocationTargetException | IllegalAccessException broken) {
                    throw new IllegalStateException(broken.getCause() == null ? broken : broken.getCause());
                }
                return null;
            });
        } catch (RuntimeException notTold) {
            LOG.warn("Batch {}: its when-failed method {} failed too: {}", args.get("bean"), name, notTold.getMessage(), notTold);
        }
    }

    /** The when-failed method {@code bean.method(Map, String)}; refused at start when it doesn't exist. */
    private Method failedHandler(String bean, String method) {
        Class<?> type = ClassUtils.getUserClass(context.getBean(bean));
        for (Method candidate : type.getMethods()) {
            if (candidate.getName().equals(method) && candidate.getParameterCount() == 2
                    && Map.class.isAssignableFrom(candidate.getParameterTypes()[0]) && candidate.getParameterTypes()[1] == String.class) return candidate;
        }
        throw new BaobabValidationException(bean + " has no public method " + method + "(Map<String, Object>, String).");
    }

    /** The handler {@code bean.method(BatchPage)}; refused when it doesn't exist, so a batch never starts to fail later. */
    private Method handler(String bean, String method) {
        Object target;
        try {
            target = context.getBean(bean);
        } catch (RuntimeException missing) {
            throw new BaobabValidationException("No bean named " + bean + " to handle the batch.");
        }
        Class<?> type = ClassUtils.getUserClass(target);
        for (Method candidate : type.getMethods()) {
            if (candidate.getName().equals(method) && candidate.getParameterCount() == 1
                    && candidate.getParameterTypes()[0] == BatchPage.class) return candidate;
        }
        throw new BaobabValidationException(bean + " has no public method " + method + "(BatchPage).");
    }

    private <T> T as(String tenant, String user, boolean system, Supplier<T> work) {
        if (system || user == null) return TenantContext.callAs(TenantContext.system(tenant), work);
        return security.getObject().callAsUser(tenant, user, work);
    }

    private static long add(Map<String, Object> at, String key, long amount) {
        long value = ((Number) at.getOrDefault(key, 0)).longValue() + amount;
        at.put(key, value);
        return value;
    }
}
