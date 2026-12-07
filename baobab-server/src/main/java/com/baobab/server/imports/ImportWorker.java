package com.baobab.server.imports;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.job.BaobabJob;
import com.baobab.core.job.JobContinuation;
import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Import work is dispatched, fenced and recovered by the framework's ordinary Background Job runner. */
@Component("documentImports")
public class ImportWorker {
    private final ImportService imports;
    public ImportWorker(ImportService imports) { this.imports = imports; }

    @BaobabJob(resumable = true)
    public JobContinuation process(Map<String,Object> args) {
        String id = String.valueOf(args.get("importId")), phase = String.valueOf(args.get("phase"));
        var before = imports.workState(id, phase);
        if (!before.phase().equals(phase)) return JobContinuation.done();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
        for (int count = 0; count < 100; count++) {
            if (!imports.advance(id) || System.nanoTime() >= deadline) break;
        }
        var after = imports.workState(id, phase);
        if (after.phase().equals("Failed")) throw new BaobabValidationException(after.error());
        if (!after.phase().equals(phase)) return JobContinuation.done();
        return JobContinuation.again(after.total() == 0 ? 0 : Math.min(99, after.processed() * 100 / after.total()));
    }
}
