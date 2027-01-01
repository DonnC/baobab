package com.baobab.core.service;

import com.baobab.core.batch.BatchOutcome;
import com.baobab.core.batch.BatchPage;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabException;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Submits or cancels many final records in the background, a page at a time, through {@code Baobab.batches()}. Each
 * record is its own transaction with the same checks, hooks and permissions as one by hand, so a refused record is
 * counted as failed and the rest carry on. Records already past the step are skipped.
 */
@Component(FinalDocumentBatch.BEAN)
public class FinalDocumentBatch {
    public static final String BEAN = "baobabFinalDocumentBatch";
    private static final Logger log = LoggerFactory.getLogger(FinalDocumentBatch.class);

    private final BaobabFinalDocuments steps;

    public FinalDocumentBatch(BaobabFinalDocuments steps) {
        this.steps = steps;
    }

    public BatchOutcome submit(BatchPage page) {
        String type = String.valueOf(page.arguments().get("document_type"));
        return each(page, record -> record.isDraft(), record -> steps.submit(type, record.getName()));
    }

    public BatchOutcome cancel(BatchPage page) {
        String type = String.valueOf(page.arguments().get("document_type"));
        String reason = String.valueOf(page.arguments().get("reason"));
        return each(page, record -> record.isSubmitted(), record -> steps.cancel(type, record.getName(), reason));
    }

    private BatchOutcome each(BatchPage page, Predicate<BaobabDocument> due,
            Consumer<BaobabDocument> step) {
        int done = 0, failed = 0, skipped = 0;
        for (Object item : page.items()) {
            if (!(item instanceof BaobabDocument record) || !due.test(record)) {
                skipped++;
                continue;
            }
            try {
                step.accept(record);
                done++;
            } catch (BaobabException refused) {
                failed++;
                log.info("{} was not moved in batch {}: {}", record.getName(), page.batch(), refused.getMessage());
            }
        }
        return BatchOutcome.of(done, failed, skipped);
    }
}
