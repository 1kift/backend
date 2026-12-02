package io.github.kift.server.api.auth.userdetails;

import io.github.kift.domain.user.entity.UserEntity;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

// @Data 를 쓰지 않는다: 인증 주체(principal)는 바뀌면 안 되므로 setter 를 열지 않는다.
@Getter
@RequiredArgsConstructor
public class CustomUserDetails implements UserDetails {

    private final @NonNull UserEntity user;

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (user.getRole() == null) {
            return List.of();
        }
        return List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
    }

    @Override
    public @Nullable String getPassword() {
        return user.getPassword();
    }

    @Override
    public String getUsername() {
        return user.getEmail();
    }
}
