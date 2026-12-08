package com.baobab.server.auth;

import static com.baobab.core.security.BaobabUserFields.*;

import com.baobab.core.document.User;
import com.baobab.core.exception.*;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.*;
import com.baobab.core.security.*;
import com.baobab.core.service.UserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static com.baobab.core.security.BaobabUserFields.*;

/** Trusted profile mapping; HTTP and job entry points must authorize before calling. */
@Service
public class BaobabIdentityUsers {
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final BaobabDB db;
    private final BResourceRegistry registry;
    public BaobabIdentityUsers(JdbcTemplate jdbc, UserService users, BaobabDB db, BResourceRegistry registry) {
        this.jdbc=jdbc; this.users=users; this.db=db; this.registry=registry;
    }
    public Optional<User> find(String source, String externalId) {
        var ids=jdbc.query("SELECT user_id FROM baobab_user_identity WHERE tenant_id=? AND source=? AND external_id=?",
                (rs,n)->UUID.fromString(rs.getString(1)), TenantContext.requireTenantId(), source, externalId);
        return ids.stream().findFirst().flatMap(id->db.getDocumentById(registry.getRequired("User"),id))
                .flatMap(row->users.getDocument("User",row.getName()));
    }
    public Optional<BaobabUserProfile> localProfile(String key) {
        return users.getDocument("User",key).or(() -> find(BaobabSecurityService.LOCAL_IDENTITY_SOURCE,key)).map(this::profile);
    }
    public BaobabUserPage localUsers(BaobabUserQuery query) {
        int offset = 0;
        if(query.cursor()!=null) try { offset=Integer.parseInt(query.cursor()); }
        catch(NumberFormatException error) { throw new BaobabValidationException("Invalid user page cursor",error); }
        if(offset<0 || offset>1000000) throw new BaobabValidationException("Invalid user page cursor");
        var filters=query.search()==null || query.search().isBlank()?List.<FilterCriterion>of():List.of(new FilterCriterion("email",SqlFilterOperator.LIKE,"%"+query.search()+"%"));
        var found=users.getList("User",filters,ListOrder.ascending("email"),query.limit()+1,offset);
        boolean more=found.size()>query.limit();
        return new BaobabUserPage(found.stream().limit(query.limit()).map(this::profile).toList(),more?Integer.toString(offset+query.limit()):null);
    }
    private BaobabUserProfile profile(User user) {
        return new BaobabUserProfile(Objects.toString(user.getData().get(EXTERNAL_ID),user.getId().toString()),user.getEmail(),
                user.getFirstName(),user.getLastName(),user.getPhone(),Boolean.TRUE.equals(user.getEnabled()) && STATUS_ACTIVE.equals(user.getStatus()),Map.of());
    }
    @Transactional
    public User upsert(String source, BaobabUserProfile profile) {
        if(source==null || !source.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,139}"))
            throw new BaobabValidationException("Invalid identity source");
        var existing=find(source,profile.externalId());
        String email=profile.email().trim().toLowerCase(Locale.ROOT);
        var matches=db.getList(User.class,List.of(new FilterCriterion("email",SqlFilterOperator.EQ,email)));
        if(matches.stream().anyMatch(other->existing.isEmpty() || !Objects.equals(other.getId(),existing.get().getId())))
            throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,
                    "This email belongs to a different identity. Link or resolve the account explicitly.");
        User user=existing.orElseGet(User::new);
        user.setEmail(email); user.setName(email);
        user.setFirstName(profile.firstName()==null || profile.firstName().isBlank()?email:profile.firstName());
        user.setLastName(profile.lastName()); user.setPhone(profile.phone());
        user.setDisplayName((user.getFirstName()+" "+Objects.toString(user.getLastName(),"")).trim());
        if(existing.isEmpty() || !profile.enabled()) user.setEnabled(profile.enabled());
        // Preserve locally locked/invited accounts; remote enabled is not an administrative unlock.
        if(!profile.enabled()) user.setStatus(STATUS_DISABLED);
        else if(existing.isEmpty()) user.setStatus(STATUS_ACTIVE);
        user.getData().put(IDENTITY_SOURCE,source); user.getData().put(EXTERNAL_ID,profile.externalId());
        user.getData().put(PROVIDER_DATA,profile.additionalData()); user.getData().put(LAST_SYNC_AT,Instant.now().toString());
        users.save(user);
        if(existing.isEmpty()) try { jdbc.update("INSERT INTO baobab_user_identity(tenant_id,source,external_id,user_id) VALUES (?,?,?,?)",
                TenantContext.requireTenantId(),source,profile.externalId(),user.getId());
        } catch (org.springframework.dao.DuplicateKeyException conflict) {
            throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,"This identity was linked concurrently. Retry the operation.",conflict);
        }
        return user;
    }
}
