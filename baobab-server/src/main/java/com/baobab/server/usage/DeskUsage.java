package com.baobab.server.usage;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.ranking.BaobabRankings;
import com.baobab.core.ranking.Ranking;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.Ranked;
import com.baobab.core.unique.BaobabUniques;
import com.baobab.core.usage.BaobabUsage;
import com.baobab.server.audit.DocumentViews;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Sign-ins as a unique count per day, openings as rankings: a few small Redis values per workspace and person, however
 * many people and openings there are.
 */
@Service
public class DeskUsage implements BaobabUsage {
    static final String SIGNED_IN = "baobab.signed-in";
    static final String OPENED = "baobab.opened";
    static final String OPENED_BY = "baobab.opened-by.";
    private static final int MAX = 50;
    /** Types kept per workspace; the least opened drop off. */
    private static final int KEPT_TYPES = 500;
    /** Types kept per person. */
    private static final int KEPT_PER_PERSON = 30;
    private static final Duration KEPT_FOR = Duration.ofDays(90);

    private final BaobabUniques uniques;
    private final BaobabRankings rankings;
    private final BaobabSecurityService security;

    private DocumentViews views;
    private BaobabRecordAccess access;

    @Autowired
    void views(DocumentViews views, BaobabRecordAccess access) {
        this.views = views;
        this.access = access;
    }

    @Override
    public long seenThisWeek(String documentType, String name) {
        if (documentType == null || name == null || !access.allows(documentType, BaobabRecordAccess.READ, name)) {
            throw new BaobabPermissionDeniedException("You cannot open this record.");
        }
        return views.seenThisWeek(documentType, name);
    }

    public DeskUsage(BaobabUniques uniques, BaobabRankings rankings, BaobabSecurityService security) {
        this.uniques = uniques;
        this.rankings = rankings;
        this.security = security;
    }

    /** People signing in with a password; programs signing in with an API secret are not people. */
    @EventListener
    public void on(BaobabSignInEvent event) {
        if (event.outcome() != BaobabSignInEvent.Outcome.SUCCEEDED || BaobabSignInEvent.API_SECRET.equals(event.method())) return;
        if (event.username() == null || event.username().isBlank()) return;
        uniques.named(SIGNED_IN).keepingDays(31).add(event.username().toLowerCase(Locale.ROOT));
    }

    @Override
    public SignIns signIns() {
        requireManager();
        var signedIn = uniques.named(SIGNED_IN).keepingDays(31);
        return new SignIns(signedIn.count(), signedIn.countLastDays(7), signedIn.countLastDays(30));
    }

    @Override
    public List<Ranked> mostOpened(int count) {
        requireManager();
        return rankings.named(OPENED).keeping(KEPT_TYPES).keptFor(KEPT_FOR).top(bounded(count));
    }

    @Override
    public List<Ranked> myMostOpened(int count) {
        return mine().top(bounded(count));
    }

    @Override
    public void opened(String documentType) {
        if (documentType == null || !documentType.matches("[A-Za-z0-9 _.-]{1,140}")) {
            throw new BaobabValidationException("Not a document type: " + documentType);
        }
        rankings.named(OPENED).keeping(KEPT_TYPES).keptFor(KEPT_FOR).add(documentType);
        mine().add(documentType);
    }

    private Ranking mine() {
        String user = TenantContext.current().map(execution -> execution.userId()).orElse(null);
        if (user == null || user.isBlank()) throw new BaobabPermissionDeniedException("Sign in first.");
        // A fixed-length id from the person's name, so any name fits a key.
        return rankings.named(OPENED_BY + UUID.nameUUIDFromBytes(user.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)))
                .keeping(KEPT_PER_PERSON).keptFor(KEPT_FOR);
    }

    private void requireManager() {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode() || snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)) return;
        throw new BaobabPermissionDeniedException("Only a System Manager can see how the workspace is used.");
    }

    private static int bounded(int count) {
        return Math.max(1, Math.min(MAX, count));
    }
}
