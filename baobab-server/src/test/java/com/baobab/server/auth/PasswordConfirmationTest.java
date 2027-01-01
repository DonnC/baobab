package com.baobab.server.auth;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class PasswordConfirmationTest {
    private final BaobabAuthenticatedUser admin = new BaobabAuthenticatedUser("1", "admin@example.org", "admin@example.org",
            "Admin", "default", Set.of(), Map.of());
    private final UsernamePasswordAuthenticationToken signedIn = UsernamePasswordAuthenticationToken.authenticated(admin, null, List.of());

    @Test
    void theRightPasswordPassesAndAWrongOneIsRefusedAndCounted() {
        var gateway = mock(BaobabAuthenticationGateway.class);
        var limits = mock(LoginRateLimiter.class);
        when(limits.passwordCheck("default", "admin@example.org")).thenReturn(new LoginRateLimiter.Decision(true, 0));
        when(gateway.authenticate(argThat((BaobabAuthenticationRequest r) -> r != null && "right".equals(r.password())))).thenReturn(admin);
        when(gateway.authenticate(argThat((BaobabAuthenticationRequest r) -> r != null && "wrong".equals(r.password()))))
                .thenThrow(new BadCredentialsException("no"));
        var confirmation = new PasswordConfirmation(gateway, limits);
        assertThatCode(() -> confirmation.confirm(signedIn, "right")).doesNotThrowAnyException();
        assertThatThrownBy(() -> confirmation.confirm(signedIn, "wrong")).isInstanceOf(BaobabPermissionDeniedException.class)
                .hasMessage("That password is not right.");
        assertThatThrownBy(() -> confirmation.confirm(null, "right")).isInstanceOf(BaobabPermissionDeniedException.class);
        verify(limits, times(2)).passwordCheck("default", "admin@example.org");
    }

    @Test
    void tooManyTriesStopBeforeThePasswordIsChecked() {
        var gateway = mock(BaobabAuthenticationGateway.class);
        var limits = mock(LoginRateLimiter.class);
        when(limits.passwordCheck(any(), any())).thenReturn(new LoginRateLimiter.Decision(false, 30));
        assertThatThrownBy(() -> new PasswordConfirmation(gateway, limits).confirm(signedIn, "right"))
                .isInstanceOf(TooManyAttemptsException.class);
        verify(gateway, never()).authenticate(any());
    }
}
