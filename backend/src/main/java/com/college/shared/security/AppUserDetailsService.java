package com.college.shared.security;

import com.college.identity.domain.User;
import com.college.identity.domain.UserRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class AppUserDetailsService implements UserDetailsService {

    private final UserRepository users;

    public AppUserDetailsService(UserRepository users) {
        this.users = users;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        User u = users.findByEmailIgnoreCase(User.normalizeEmail(email))
                .orElseThrow(() -> new UsernameNotFoundException("not found"));
        boolean enabled = u.getStatus() == User.Status.ACTIVE && u.getPasswordHash() != null;
        // Password-less (invited) accounts are disabled; the placeholder can never match a typed password.
        String hash = u.getPasswordHash() != null ? u.getPasswordHash() : "{noop}" + java.util.UUID.randomUUID();
        return new AppUserDetails(u.getId(), u.getEmail(), hash, enabled);
    }
}
