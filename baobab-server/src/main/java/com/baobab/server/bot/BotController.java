package com.baobab.server.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BaobabBots;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.bot.BotStart;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabRecordAccess;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bots over REST, as the signed-in user: start a run, and control one. Runs and bots are read through the document
 * API ({@code /api/document/BotRun}, {@code /api/document/Bot}), so this controller only does what reads can't.
 */
@RestController
@RequestMapping("/api/bots")
class BotController {
    /** The Role Permission action that lets people start a bot. */
    static final String START = "start";

    private final BaobabBots bots;

    BotController(BaobabBots bots) {
        this.bots = bots;
    }

    /** {@code reference_type} and {@code reference_name}: the record the run is about. {@code key}: one unfinished run per key. */
    record StartRequest(@Nullable Map<String, Object> input, @Nullable String reference_type,
                        @Nullable String reference_name, @Nullable String key) {}

    /** {@code command}: pause, resume, stop, try-again or signal. {@code signal} and {@code data} go with signal. */
    record CommandRequest(String command, @Nullable String signal, @Nullable Map<String, Object> data) {}

    @PostMapping("/{bot}/runs")
    @ResponseStatus(HttpStatus.CREATED)
    BotRunView start(@PathVariable String bot, @RequestBody(required = false) @Nullable StartRequest request) {
        if (!Baobab.can(BotRecords.BOT, START)) throw new BaobabPermissionDeniedException("Not permitted to start bots.");
        StartRequest body = request == null ? new StartRequest(null, null, null, null) : request;
        BotStart start = body.input() == null ? BotStart.none() : BotStart.input(body.input());
        if (present(body.reference_type()) || present(body.reference_name())) {
            if (!present(body.reference_type()) || !present(body.reference_name())) {
                throw new BaobabValidationException("Give both reference_type and reference_name, or neither.");
            }
            BaobabDocument record = Baobab.get(body.reference_type(), body.reference_name())
                    .orElseThrow(() -> new BaobabNotFoundException(body.reference_type(), body.reference_name()));
            if (!Baobab.can(record, BaobabRecordAccess.READ)) throw new BaobabNotFoundException(body.reference_type(), body.reference_name());
            start = start.record(record);
        }
        if (present(body.key())) start = start.key(body.key());
        String run = bots.start(bot, start);
        return bots.get(run).orElseThrow(() -> new BaobabNotFoundException("Bot run", run));
    }

    @PostMapping("/runs/{run}/commands")
    BotRunView command(@PathVariable String run, @RequestBody CommandRequest request) {
        String command = request.command() == null ? "" : request.command().trim().toLowerCase();
        switch (command) {
            case "pause" -> bots.pause(run);
            case "resume" -> bots.resume(run);
            case "stop" -> bots.stop(run);
            case "try-again" -> bots.tryAgain(run);
            case "signal" -> {
                if (!Baobab.can(BotRecords.RUN, BotService.OPERATE)) throw new BaobabPermissionDeniedException("Not permitted to signal bot runs.");
                bots.signal(run, request.signal(), request.data() == null ? Map.of() : request.data());
            }
            default -> throw new BaobabValidationException("Unknown command \"" + request.command() + "\": use pause, resume, stop, try-again or signal.");
        }
        return bots.get(run).orElseThrow(() -> new BaobabNotFoundException("Bot run", run));
    }

    private static boolean present(@Nullable String value) {
        return value != null && !value.isBlank();
    }
}
