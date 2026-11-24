package com.yudong.aistudy.security;

import com.yudong.aistudy.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class CurrentUser {

    /** Reads the identity established by the JWT authentication filter for this request. */
    public Long requireUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken)
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)
                || !(jwt.getClaims().get(JwtClaimNames.SUB) instanceof String subject)) {
            throw unauthorized();
        }

        try {
            long userId = Long.parseLong(subject);
            if (userId > 0) {
                return userId;
            }
        } catch (NumberFormatException ignored) {
            // Missing, malformed or overflowing IDs must never become an unrestricted query.
        }
        throw unauthorized();
    }

    private BusinessException unauthorized() {
        return new BusinessException(HttpStatus.UNAUTHORIZED, "Authentication required or user identity invalid");
    }
}
