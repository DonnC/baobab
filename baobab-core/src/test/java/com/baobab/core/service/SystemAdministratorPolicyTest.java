package com.baobab.core.service;

import com.baobab.core.document.Role;
import com.baobab.core.document.User;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecurityService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemAdministratorPolicyTest {
    final BaobabDB db = mock(BaobabDB.class);
    final BResourceRegistry registry = mock(BResourceRegistry.class);
    final BResourceDefinition users = mock(BResourceDefinition.class);
    final BResourceDefinition roles = mock(BResourceDefinition.class);
    final UserService service = new UserService(db, registry, mock(PasswordEncoder.class));
    final Role role = new Role();

    SystemAdministratorPolicyTest() {
        when(registry.getRequired("User")).thenReturn(users);
        when(registry.getRequired("Role")).thenReturn(roles);
        role.setId(UUID.randomUUID());
        role.setName(BaobabSecurityService.ROLE_SYSTEM_MANAGER);
        role.setRoleName(BaobabSecurityService.ROLE_SYSTEM_MANAGER);
        when(db.getDocument(roles, role.getName())).thenReturn(Optional.of(role));
    }
    User admin() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setName(BaobabSecurityService.ADMIN_EMAIL);
        user.setEmail(BaobabSecurityService.ADMIN_EMAIL);
        user.setEnabled(true);
        user.setStatus("Active");
        user.setPrimaryRole(role.getId());
        when(db.getDocumentById(users, user.getId())).thenReturn(Optional.of(user));
        return user;
    }
    @Test void administratorCannotBeDeletedDisabledOrDemoted() {
        User admin = admin();
        assertThatThrownBy(() -> service.beforeDelete(admin)).isInstanceOf(BaobabValidationException.class);
        admin.setEnabled(false);
        assertThatThrownBy(() -> service.beforeSave(admin)).isInstanceOf(BaobabValidationException.class);
        admin.setEnabled(true);
        admin.setPrimaryRole(UUID.randomUUID());
        assertThatThrownBy(() -> service.beforeSave(admin)).isInstanceOf(BaobabValidationException.class);
    }
    @Test void administratorIdentityCannotBeRenamedToEscapeProtection() {
        User persisted = admin();
        User incoming = new User();
        incoming.setId(persisted.getId());
        incoming.setName("renamed@example.org");
        incoming.setEmail("renamed@example.org");
        assertThatThrownBy(() -> service.beforeSave(incoming)).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> service.beforeDelete(incoming)).isInstanceOf(BaobabValidationException.class);
    }
    @Test void administratorProfileAndTestUserRemainEditable() {
        User admin = admin();
        admin.setDisplayName("My administrator");
        assertThatCode(() -> service.beforeSave(admin)).doesNotThrowAnyException();
        User example = new User();
        example.setName(BaobabSecurityService.DEVELOPER_EMAIL);
        example.setEmail("edited@example.org");
        example.setEnabled(false);
        assertThatCode(() -> service.beforeSave(example)).doesNotThrowAnyException();
    }
    @Test void systemManagerRoleCannotBeDeletedOrRenamed() {
        RoleService rolesService = new RoleService(db, registry);
        when(db.getDocumentById(roles, role.getId())).thenReturn(Optional.of(role));
        assertThatThrownBy(() -> rolesService.beforeDelete(role)).isInstanceOf(BaobabValidationException.class);
        Role renamed = new Role();
        renamed.setId(role.getId());
        renamed.setName("Renamed");
        renamed.setRoleName("Renamed");
        assertThatThrownBy(() -> rolesService.beforeSave(renamed)).isInstanceOf(BaobabValidationException.class);
    }
}
