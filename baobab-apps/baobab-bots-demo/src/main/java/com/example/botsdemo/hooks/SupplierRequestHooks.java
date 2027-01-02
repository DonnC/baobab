package com.example.botsdemo.hooks;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BotStart;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.example.botsdemo.document.SupplierRequest;
import org.springframework.stereotype.Component;

/** A Supplier Request set to Ready starts the registration bot, once per request. */
@Component
public class SupplierRequestHooks {

    @BaobabHook(resource = "SupplierRequest", event = HookEvent.AFTER_SAVE)
    public void startWhenReady(SupplierRequest request, HookContext context) {
        String before = context.oldDocument() == null ? null : context.oldDocument().fieldValue("status", String.class);
        if (becameReady(request.getStatus(), before)) {
            // The key makes a second save while the first run is going give back that run.
            Baobab.bots().start("register-supplier", BotStart.about(request).key(request.getName()));
        }
    }

    static boolean becameReady(String now, String before) {
        return "Ready".equals(now) && !"Ready".equals(before);
    }
}
