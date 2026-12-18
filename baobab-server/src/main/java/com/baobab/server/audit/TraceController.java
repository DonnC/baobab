package com.baobab.server.audit;

import java.util.Collection;
import com.baobab.core.exception.ErrorCodes;
import com.baobab.core.exception.ErrorCode;
import com.baobab.core.audit.BaobabTrace;
import com.baobab.core.audit.BaobabTraces;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What is recorded under a reference someone was shown. The same search as {@code Baobab.trace}. */
@RestController
public class TraceController {
    private final BaobabTraces traces;
    private final ErrorCodes codes;

    public TraceController(BaobabTraces traces, ErrorCodes codes) {
        this.codes = codes;
        this.traces = traces;
    }

    /** Every error code of this server, with what it means and what to do. */
    @GetMapping("/api/error-codes")
    public Collection<ErrorCode> codes() {
        return codes.all();
    }

    @GetMapping("/api/trace")
    public BaobabTrace trace(@RequestParam String reference) {
        return traces.find(reference);
    }
}
