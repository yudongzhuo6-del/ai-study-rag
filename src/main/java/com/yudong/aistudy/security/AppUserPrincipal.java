package com.yudong.aistudy.security;

import com.yudong.aistudy.model.entity.AppUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

import java.util.List;

public class AppUserPrincipal extends User {

    private final Long userId;

    public AppUserPrincipal(AppUser user) {
        super(user.getUsername(), user.getPasswordHash(), Boolean.TRUE.equals(user.getEnabled()),
                true, true, true, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        this.userId = user.getId();
    }

    public Long getUserId() {
        return userId;
    }
}
