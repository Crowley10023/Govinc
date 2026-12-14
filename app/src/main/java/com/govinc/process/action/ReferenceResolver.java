package com.govinc.process.action;

import com.govinc.process.entity.ContextPaths;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Turns the references of an action (literal {@code TYPE:id}, {@code ROLE:name} or a context path) into entities. */
@Component
public class ReferenceResolver {

    @Autowired
    private UserRepository userRepository;

    /** Entity references behind a value; a role is not expanded here. */
    public List<EntityRef> refs(String value, ProcessContext context) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        Optional<EntityRef> literal = EntityRef.parse(value);
        if (literal.isPresent()) {
            return List.of(literal.get());
        }
        return ContextPaths.resolveEntities(value, context);
    }

    /** The first reference of the given type, if any. */
    public Optional<Long> firstId(String value, EntityType type, ProcessContext context) {
        return refs(value, context).stream().filter(r -> r.type() == type).map(EntityRef::id).findFirst();
    }

    /** All users behind a value: user references, all holders of a role, users of a path. Duplicates are removed. */
    public List<User> users(String value, ProcessContext context) {
        Map<Long, User> found = new LinkedHashMap<>();
        for (EntityRef ref : refs(value, context)) {
            if (ref.type() == EntityType.USER) {
                userRepository.findById(ref.id()).ifPresent(u -> found.putIfAbsent(u.getId(), u));
            } else if (ref.type() == EntityType.ROLE) {
                userRepository.findByRoleOrderByIdAsc(Role.valueOf(ref.key())).forEach(u -> found.putIfAbsent(u.getId(), u));
            }
        }
        return new ArrayList<>(found.values());
    }

    /** E-mail addresses behind a value: of the users, or of an e-mail path. Blank addresses are dropped. */
    public List<String> emails(String value, ProcessContext context) {
        Map<String, String> found = new LinkedHashMap<>();
        if (value != null && ContextPaths.isEmailPath(value)) {
            ContextPaths.resolveEmails(value, context).forEach(e -> found.putIfAbsent(e.toLowerCase(), e));
        } else {
            users(value, context).stream().map(User::getEmail).filter(e -> e != null && !e.isBlank())
                    .forEach(e -> found.putIfAbsent(e.toLowerCase(), e));
        }
        return new ArrayList<>(found.values());
    }
}
