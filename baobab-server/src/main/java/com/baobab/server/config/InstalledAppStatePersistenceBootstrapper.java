package com.baobab.server.config;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
@Order(220)
@Slf4j
public class InstalledAppStatePersistenceBootstrapper implements ApplicationRunner {

    private static final String INSTALLED_APP_DOCUMENT = BaobabConstants.Resources.INSTALLED_APP;
    private static final String INSTALLED_APP_EVENT_DOCUMENT = BaobabConstants.Resources.INSTALLED_APP_EVENT;
    private static final String BOOTSTRAP_SOURCE = BaobabConstants.InstalledAppEvents.SOURCE_SERVER_BOOTSTRAP;

    private final WorkspaceAppResourceLoader appResourceLoader;
    private final DocumentService<BaobabDocument> documentService;

    public InstalledAppStatePersistenceBootstrapper(
            WorkspaceAppResourceLoader appResourceLoader,
            DocumentService<BaobabDocument> documentService) {
        this.appResourceLoader = appResourceLoader;
        this.documentService = documentService;
    }

    @Override
    public void run(ApplicationArguments args) {
        appResourceLoader.configuredAppModules().forEach(app -> record(app, BOOTSTRAP_SOURCE));
    }

    /**
     * Brings the app's Installed App record up to {@code configuredApp}'s state and records the change as an event
     * from {@code source}, once: an event already recorded for the same state is not added again.
     */
    public void record(WorkspaceAppResourceLoader.ConfiguredAppModule configuredApp, String source) {
        Map<String, Object> nextState = toInstalledAppPayload(configuredApp);
        Optional<BaobabDocument> existing = documentService.getDocument(INSTALLED_APP_DOCUMENT, configuredApp.manifest().appId());
        if (existing.isPresent() && sameState(snapshotAppState(existing.get()), nextState)) {
            return; // Preserve persisted identity and lifecycle metadata on a no-op restart.
        }

        GenericDocument installedApp = new GenericDocument();
        installedApp.setResourceType(INSTALLED_APP_DOCUMENT);
        existing.ifPresent(current -> {
            installedApp.setId(current.getId());
            installedApp.setName(current.getName());
            installedApp.setVersion(current.getVersion()); // Saves are refused without the version they replace.
        });
        documentService.hydrateDocument(INSTALLED_APP_DOCUMENT, installedApp, nextState);
        if (existing.isPresent()) {
            documentService.save(installedApp);
        } else {
            documentService.insert(INSTALLED_APP_DOCUMENT, installedApp);
        }

        String eventType = determineEventType(existing, nextState);
        if (eventType == null) {
            return;
        }
        String eventKey = buildEventKey(configuredApp.manifest().appId(), eventType, nextState);
        if (documentService.getDocument(INSTALLED_APP_EVENT_DOCUMENT, eventKey).isPresent()) {
            return;
        }

        GenericDocument event = new GenericDocument();
        event.setResourceType(INSTALLED_APP_EVENT_DOCUMENT);
        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("event_key", eventKey);
        eventPayload.put("app_id", configuredApp.manifest().appId());
        eventPayload.put("artifact_id", configuredApp.manifest().artifactId());
        eventPayload.put("event_type", eventType);
        eventPayload.put("source", source);
        eventPayload.put("previous_state", existing.map(this::snapshotAppState).orElse(null));
        eventPayload.put("current_state", nextState);
        documentService.hydrateDocument(INSTALLED_APP_EVENT_DOCUMENT, event, eventPayload);
        documentService.insert(INSTALLED_APP_EVENT_DOCUMENT, event);
    }

    private Map<String, Object> toInstalledAppPayload(WorkspaceAppResourceLoader.ConfiguredAppModule configuredApp) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(BaobabConstants.InstalledAppFields.APP_ID, configuredApp.manifest().appId());
        payload.put(BaobabConstants.InstalledAppFields.ARTIFACT_ID, configuredApp.manifest().artifactId());
        payload.put(BaobabConstants.InstalledAppFields.APP_NAME, configuredApp.manifest().appName());
        payload.put(BaobabConstants.InstalledAppFields.APP_LABEL, configuredApp.manifest().appLabel());
        payload.put(BaobabConstants.InstalledAppFields.PACKAGE_NAME, configuredApp.manifest().packageName());
        payload.put(BaobabConstants.InstalledAppFields.APP_VERSION, configuredApp.manifest().version());
        payload.put(BaobabConstants.InstalledAppFields.MANIFEST_VERSION, configuredApp.manifest().manifestVersion());
        payload.put(BaobabConstants.InstalledAppFields.AUTHOR, configuredApp.manifest().author());
        payload.put(BaobabConstants.InstalledAppFields.AUTHOR_EMAIL, configuredApp.manifest().authorEmail());
        payload.put(BaobabConstants.InstalledAppFields.DESCRIPTION, configuredApp.manifest().description());
        payload.put(BaobabConstants.InstalledAppFields.ENABLED, configuredApp.entry().enabled());
        payload.put(BaobabConstants.InstalledAppFields.INSTALLED, configuredApp.entry().installed());
        payload.put(BaobabConstants.InstalledAppFields.INSTALL_ORDER, configuredApp.entry().installOrder());
        return payload;
    }

    private String determineEventType(Optional<BaobabDocument> existing, Map<String, Object> nextState) {
        if (existing.isEmpty()) {
            return BaobabConstants.InstalledAppEvents.INSTALLED;
        }
        Map<String, Object> currentState = snapshotAppState(existing.get());
        if (!Objects.equals(currentState.get(BaobabConstants.InstalledAppFields.APP_VERSION),
                nextState.get(BaobabConstants.InstalledAppFields.APP_VERSION))) {
            return BaobabConstants.InstalledAppEvents.UPDATED;
        }
        if (!Objects.equals(currentState.get(BaobabConstants.InstalledAppFields.ENABLED),
                nextState.get(BaobabConstants.InstalledAppFields.ENABLED))) {
            return Boolean.TRUE.equals(nextState.get(BaobabConstants.InstalledAppFields.ENABLED))
                    ? BaobabConstants.InstalledAppEvents.ENABLED
                    : BaobabConstants.InstalledAppEvents.DISABLED;
        }
        if (!Objects.equals(currentState.get(BaobabConstants.InstalledAppFields.INSTALLED),
                nextState.get(BaobabConstants.InstalledAppFields.INSTALLED))) {
            return Boolean.TRUE.equals(nextState.get(BaobabConstants.InstalledAppFields.INSTALLED))
                    ? BaobabConstants.InstalledAppEvents.INSTALLED
                    : BaobabConstants.InstalledAppEvents.UNINSTALLED;
        }
        if (!Objects.equals(currentState.get(BaobabConstants.InstalledAppFields.INSTALL_ORDER),
                nextState.get(BaobabConstants.InstalledAppFields.INSTALL_ORDER))) {
            return BaobabConstants.InstalledAppEvents.REORDERED;
        }
        return null;
    }

    private boolean sameState(Map<String, Object> current, Map<String, Object> next) {
        return next.entrySet().stream().allMatch(entry -> {
            Object previous = current.get(entry.getKey());
            Object value = entry.getValue();
            if (previous instanceof Number && value instanceof Number) {
                return previous.toString().equals(value.toString());
            }
            return Objects.equals(previous, value);
        });
    }

    private String buildEventKey(String appId, String eventType, Map<String, Object> nextState) {
        return appId + ":" + eventType + ":" + nextState.get(BaobabConstants.InstalledAppFields.APP_VERSION) + ":"
                + nextState.get(BaobabConstants.InstalledAppFields.ENABLED) + ":"
                + nextState.get(BaobabConstants.InstalledAppFields.INSTALLED) + ":"
                + nextState.get(BaobabConstants.InstalledAppFields.INSTALL_ORDER);
    }

    private Map<String, Object> snapshotAppState(BaobabDocument document) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put(BaobabConstants.InstalledAppFields.APP_ID, document.getData().get(BaobabConstants.InstalledAppFields.APP_ID));
        snapshot.put(BaobabConstants.InstalledAppFields.ARTIFACT_ID,
                document.getData().get(BaobabConstants.InstalledAppFields.ARTIFACT_ID));
        snapshot.put(BaobabConstants.InstalledAppFields.APP_NAME,
                document.getData().get(BaobabConstants.InstalledAppFields.APP_NAME));
        snapshot.put(BaobabConstants.InstalledAppFields.APP_LABEL,
                document.getData().get(BaobabConstants.InstalledAppFields.APP_LABEL));
        snapshot.put(BaobabConstants.InstalledAppFields.PACKAGE_NAME,
                document.getData().get(BaobabConstants.InstalledAppFields.PACKAGE_NAME));
        snapshot.put(BaobabConstants.InstalledAppFields.APP_VERSION,
                document.getData().get(BaobabConstants.InstalledAppFields.APP_VERSION));
        snapshot.put(BaobabConstants.InstalledAppFields.MANIFEST_VERSION,
                document.getData().get(BaobabConstants.InstalledAppFields.MANIFEST_VERSION));
        snapshot.put(BaobabConstants.InstalledAppFields.AUTHOR,
                document.getData().get(BaobabConstants.InstalledAppFields.AUTHOR));
        snapshot.put(BaobabConstants.InstalledAppFields.DESCRIPTION,
                document.getData().get(BaobabConstants.InstalledAppFields.DESCRIPTION));
        snapshot.put(BaobabConstants.InstalledAppFields.ENABLED,
                document.getData().get(BaobabConstants.InstalledAppFields.ENABLED));
        snapshot.put(BaobabConstants.InstalledAppFields.INSTALLED,
                document.getData().get(BaobabConstants.InstalledAppFields.INSTALLED));
        snapshot.put(BaobabConstants.InstalledAppFields.INSTALL_ORDER,
                document.getData().get(BaobabConstants.InstalledAppFields.INSTALL_ORDER));
        return snapshot;
    }
}
