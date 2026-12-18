package com.govinc.user;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

/** Resolves a selected directory identity to a local user without changing existing roles. */
@Service
public class DirectoryUserProvisioningService {

    @Autowired
    private UserRepository users;

    @Transactional
    public User resolveOrCreate(String email, String givenName, String surname, String displayName) {
        String normalizedEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (normalizedEmail.isBlank()) {
            throw new IllegalArgumentException("A corporate-directory user must have an e-mail address");
        }
        User existing = users.findByEmailIgnoreCase(normalizedEmail).orElse(null);
        if (existing != null) {
            return existing;
        }
        String firstName = clean(givenName);
        String lastName = clean(surname);
        if (firstName.isEmpty() && lastName.isEmpty()) {
            String name = clean(displayName);
            int split = name.lastIndexOf(' ');
            if (split > 0) {
                firstName = name.substring(0, split).trim();
                lastName = name.substring(split + 1).trim();
            } else {
                firstName = name;
            }
        }
        User created = new User(firstName, lastName, normalizedEmail);
        created.setRole(Role.ASSESSOR);
        return users.save(created);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
