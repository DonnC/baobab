package com.baobab.server.audit;

import com.baobab.core.audit.BaobabTrace;
import com.baobab.core.audit.BaobabTraces;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What is recorded under a reference someone was shown. The same search as {@code Baobab.trace}. */
@RestController
public class TraceController {
    private final BaobabTraces traces;

    public TraceController(BaobabTraces traces) {
        this.traces = traces;
    }

    @GetMapping("/api/trace")
    public BaobabTrace trace(@RequestParam String reference) {
        return traces.find(reference);
    }
}
