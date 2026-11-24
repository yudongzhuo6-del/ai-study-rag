package com.yudong.aistudy.security;

import com.yudong.aistudy.mapper.AppUserMapper;
import com.yudong.aistudy.model.entity.AppUser;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DatabaseJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final AppUserMapper appUserMapper;

    public DatabaseJwtAuthenticationConverter(AppUserMapper appUserMapper) {
        this.appUserMapper = appUserMapper;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        AppUser user = appUserMapper.selectById(Long.valueOf(jwt.getSubject()));
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw new InvalidBearerTokenException("Account unavailable");
        }
        // Authorities are assigned by the server, never copied from client-supplied claims.
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_USER")), jwt.getSubject());
    }
}
