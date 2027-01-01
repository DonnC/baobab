package com.baobab.server.auth;

import com.baobab.core.security.BaobabSecurityService;

import static com.baobab.core.security.BaobabUserFields.*;

import com.baobab.core.document.User;
import com.baobab.core.exception.*;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.*;
import com.baobab.core.security.*;
import com.baobab.core.service.UserService;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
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
    private final ObjectProvider<BaobabSecurityService> security;
    public BaobabIdentityUsers(JdbcTemplate jdbc, UserService users, BaobabDB db, BResourceRegistry registry) {
        this(jdbc,users,db,registry,null);
    }
    @Autowired
    public BaobabIdentityUsers(JdbcTemplate jdbc, UserService users, BaobabDB db, BResourceRegistry registry,
            ObjectProvider<BaobabSecurityService> security) {
        this.jdbc=jdbc; this.users=users; this.db=db; this.registry=registry; this.security=security;
    }
    /**
     * Accounts a directory entry is never linked to just because the email matches: the built-in administrator and
     * anyone holding System Manager or Developer. Otherwise whoever can edit an email address in the directory could
     * take them over.
     */
    private boolean privileged(User user) {
        if (BaobabSecurityService.ADMIN_EMAIL.equalsIgnoreCase(user.getEmail())) return true;
        var service=security==null?null:security.getIfAvailable();
        if (service==null) return false;
        var roles=service.resolveSnapshot(TenantContext.requireTenantId(),user.getEmail(),false).roles();
        return roles.contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER) || roles.contains(BaobabSecurityService.ROLE_DEVELOPER);
    }
    /** A linked person signs in only through the directory, so a Baobab password they had is removed. */
    private void forgetLocalPassword(String email) {
        try { jdbc.update("DELETE FROM baobab_auth_credentials WHERE tenant_id=? AND user_name=?",TenantContext.requireTenantId(),email); }
        catch(org.springframework.jdbc.BadSqlGrammarException noLocalPasswords) { }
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
    /** Set when the directory, not an administrator, disabled the user, so the directory may enable them again. */
    public static final String DISABLED_BY_DIRECTORY = "disabled_by_directory";

    /** Disables linked users the directory no longer lists (leavers). Never deletes. Returns how many were disabled. */
    @Transactional
    public int disableMissing(String source, Set<String> seen) {
        var linked=jdbc.queryForList("SELECT external_id,user_id FROM baobab_user_identity WHERE tenant_id=? AND source=?",
                TenantContext.requireTenantId(),source);
        int disabled=0;
        for(var row:linked) {
            if(seen.contains(String.valueOf(row.get("external_id")))) continue;
            var user=db.getList(User.class,List.of(new FilterCriterion("id",SqlFilterOperator.EQ,row.get("user_id"))),1,0).stream().findFirst();
            if(user.isEmpty() || STATUS_DISABLED.equals(user.get().getStatus())) continue;
            if(BaobabSecurityService.ADMIN_EMAIL.equalsIgnoreCase(user.get().getEmail())) continue; // never disabled by a sync
            user.get().setEnabled(false); user.get().setStatus(STATUS_DISABLED);
            user.get().getData().put(DISABLED_BY_DIRECTORY,true); users.save(user.get()); disabled++;
        }
        return disabled;
    }
    /** Whether a directory has linked the user with this email; such people sign in only through the directory. */
    public boolean isLinked(String email) {
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM baobab_user_identity i JOIN tabUser u ON u.id=i.user_id WHERE i.tenant_id=? AND lower(u.email)=?",
                Integer.class,TenantContext.requireTenantId(),email==null?"":email.strip().toLowerCase(Locale.ROOT));
        return count!=null && count>0;
    }
    public int linkedCount(String source) {
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM baobab_user_identity WHERE tenant_id=? AND source=?",Integer.class,TenantContext.requireTenantId(),source);
        return count==null?0:count;
    }

    @Transactional
    public User upsert(String source, BaobabUserProfile profile) {
        if(source==null || !source.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,139}"))
            throw new BaobabValidationException("Invalid identity source");
        var existing=find(source,profile.externalId());
        String email=profile.email().trim().toLowerCase(Locale.ROOT);
        var matches=db.getList(User.class,List.of(new FilterCriterion("email",SqlFilterOperator.EQ,email)),10,0);
        // An account an administrator added with the same email and no directory link is linked, keeping its roles.
        Optional<User> unlinked=existing.isPresent()?Optional.empty():matches.stream()
                .filter(other->Objects.toString(other.getData().get(EXTERNAL_ID),"").isBlank() && !privileged(other)).findFirst();
        if(matches.stream().anyMatch(other->!(existing.isPresent() && Objects.equals(other.getId(),existing.get().getId()))
                && !(unlinked.isPresent() && Objects.equals(other.getId(),unlinked.get().getId()))))
            throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,
                    "This email belongs to a different identity. Link or resolve the account explicitly.");
        boolean link=existing.isEmpty();
        User user=existing.or(()->unlinked).orElseGet(User::new);
        boolean created=user.getId()==null;
        user.setEmail(email); user.setName(email);
        user.setFirstName(profile.firstName()==null || profile.firstName().isBlank()?email:profile.firstName());
        user.setLastName(profile.lastName()); user.setPhone(profile.phone());
        user.setDisplayName((user.getFirstName()+" "+Objects.toString(user.getLastName(),"")).trim());
        if(!profile.enabled()) {
            if(!STATUS_DISABLED.equals(user.getStatus()) || created) user.getData().put(DISABLED_BY_DIRECTORY,true);
            user.setEnabled(false); user.setStatus(STATUS_DISABLED);
        } else if(created) { user.setEnabled(true); user.setStatus(STATUS_ACTIVE); }
        else if(Boolean.TRUE.equals(user.getData().get(DISABLED_BY_DIRECTORY))) {
            // Only the directory's own disabling is undone; an administrator's stays.
            user.setEnabled(true); user.setStatus(STATUS_ACTIVE); user.getData().remove(DISABLED_BY_DIRECTORY);
        }
        user.getData().put(IDENTITY_SOURCE,source); user.getData().put(EXTERNAL_ID,profile.externalId());
        user.getData().put(PROVIDER_DATA,profile.additionalData()); user.getData().put(LAST_SYNC_AT,Instant.now().toString());
        users.save(user);
        // Directory people sign in only through the directory: an old Baobab password must not outlive the link.
        if(!BaobabSecurityService.LOCAL_IDENTITY_SOURCE.equals(source)) forgetLocalPassword(email);
        if(link) try { jdbc.update("INSERT INTO baobab_user_identity(tenant_id,source,external_id,user_id) VALUES (?,?,?,?)",
                TenantContext.requireTenantId(),source,profile.externalId(),user.getId());
        } catch (DuplicateKeyException conflict) {
            throw new BaobabAuthenticationException(BaobabAuthenticationException.Reason.IDENTITY_CONFLICT,"This identity was linked concurrently. Retry the operation.",conflict);
        }
        return user;
    }
}
