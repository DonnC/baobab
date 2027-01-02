package com.example.botsdemo.registry;

import com.example.botsdemo.document.SupplierRequest;
import com.example.botsdemo.service.SupplierRequestService;
import org.springframework.stereotype.Component;

/** Saves what a registration bot found on its Supplier Request, the same way whichever bot did the work. */
@Component
public class Registrations {
    private final SupplierRequestService requests;

    public Registrations(SupplierRequestService requests) {
        this.requests = requests;
    }

    /** Keeps the reference, whether check-supplier confirmed it, and a note for the person reading the request. */
    public void save(String requestName, String reference, boolean confirmed, String note) {
        SupplierRequest stored = requests.getDocument("SupplierRequest", requestName).orElseThrow();
        stored.setRegistryReference(reference);
        stored.setChecked(confirmed);
        stored.setStatus(confirmed ? "Registered" : "Problem");
        stored.setBotNote(note);
        requests.save(stored);
    }
}
