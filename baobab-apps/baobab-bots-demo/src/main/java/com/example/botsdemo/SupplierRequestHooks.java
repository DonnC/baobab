package com.example.botsdemo;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BotStart;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import org.springframework.stereotype.Component;

/** A Supplier Request set to Ready starts the registration bot, once per request. */
@Component
public class SupplierRequestHooks {

    @BaobabHook(resource = "SupplierRequest", event = HookEvent.AFTER_SAVE)
    public void startWhenReady(HookContext context) {
        BaobabDocument request = context.document();
        if (becameReady(status(request), context.oldDocument() == null ? null : status(context.oldDocument()))) {
            // The key makes a second save while the first run is going give back that run.
            Baobab.bots().start("register-supplier", BotStart.about(request).key(request.getName()));
        }
    }

    static boolean becameReady(String now, String before) {
        return "Ready".equals(now) && !"Ready".equals(before);
    }

    private static String status(BaobabDocument document) {
        Object value = document.getData().get("status");
        return value == null ? null : value.toString();
    }
}
