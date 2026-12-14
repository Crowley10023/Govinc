package com.govinc.macro.service;

import com.govinc.macro.model.Macro;
import com.govinc.macro.model.UserLandingMacro;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The personal selection of macros on the landing page (CR-007 point 1). A user who never customised the list gets all
 * visible macros ordered by name. A customised list keeps the chosen macros in the chosen order; macros that became
 * visible after the last save are only reported as new (they are not added to the list).
 */
@Service
public class LandingMacroService {

    /** @param macro the macro, {@code selected} on the landing page, {@code isNew} not yet seen in the customise dialog */
    public record Entry(Macro macro, boolean selected, boolean isNew) { }

    /**
     * @param customised {@code false} while the default list applies
     * @param landing    the macros of the landing page in display order
     * @param dialog     every macro the user may run: the landing macros in order, then the others by name
     * @param newCount   number of macros the user has not seen when customising the list (0 unless customised)
     */
    public record Landing(boolean customised, List<Macro> landing, List<Entry> dialog, int newCount) { }

    @Autowired
    private MacroService macroService;
    @Autowired
    private UserLandingMacroRepository landingMacros;
    @Autowired
    private UserRepository users;

    @Transactional(readOnly = true)
    public Landing get(User user) {
        List<Macro> visible = macroService.visibleForCurrentUser();
        List<UserLandingMacro> rows = landingMacros.findByUserOrdered(user.getId());
        if (rows.isEmpty()) {
            return new Landing(false, visible, visible.stream().map(m -> new Entry(m, true, false)).toList(), 0);
        }
        Map<Long, Macro> visibleById = visible.stream().collect(Collectors.toMap(Macro::getId, m -> m, (a, b) -> a, LinkedHashMap::new));
        Set<Long> known = rows.stream().map(r -> r.getMacro().getId()).collect(Collectors.toSet());
        List<Macro> landing = rows.stream().filter(UserLandingMacro::isSelected)
                .map(r -> visibleById.get(r.getMacro().getId())).filter(m -> m != null).toList();
        List<Entry> dialog = new ArrayList<>(landing.stream().map(m -> new Entry(m, true, false)).toList());
        Set<Long> selectedIds = landing.stream().map(Macro::getId).collect(Collectors.toSet());
        int newCount = 0;
        for (Macro macro : visible) {
            if (selectedIds.contains(macro.getId())) {
                continue;
            }
            boolean isNew = !known.contains(macro.getId());
            if (isNew) {
                newCount++;
            }
            dialog.add(new Entry(macro, false, isNew));
        }
        List<Entry> unselected = dialog.subList(landing.size(), dialog.size());
        unselected.sort(Comparator.comparing(e -> e.macro().getName().toLowerCase(Locale.ROOT)));
        return new Landing(true, landing, dialog, newCount);
    }

    /**
     * Stores the user's selection (ids in display order). Every id must be a macro the user may run, otherwise nothing
     * is stored. All other visible macros are remembered as seen.
     */
    @Transactional
    public Landing save(User user, List<Long> macroIds) {
        List<Macro> visible = macroService.visibleForCurrentUser();
        Map<Long, Macro> visibleById = visible.stream().collect(Collectors.toMap(Macro::getId, m -> m, (a, b) -> a, LinkedHashMap::new));
        Set<Long> selected = new LinkedHashSet<>(macroIds == null ? List.of() : macroIds);
        List<String> invalid = selected.stream().filter(id -> id == null || !visibleById.containsKey(id)).map(String::valueOf).toList();
        if (!invalid.isEmpty()) {
            throw new MacroRequestException(MacroRequestException.Kind.INVALID, "macro.error.selectionInvalid", String.join(", ", invalid));
        }
        landingMacros.deleteByUserId(user.getId());
        User owner = users.getReferenceById(user.getId());
        int position = 1;
        for (Long id : selected) {
            landingMacros.save(new UserLandingMacro(owner, visibleById.get(id), position++, true));
        }
        for (Macro macro : visible) {
            if (!selected.contains(macro.getId())) {
                landingMacros.save(new UserLandingMacro(owner, macro, position++, false));
            }
        }
        landingMacros.flush();
        return get(user);
    }

    /** Back to the default list. */
    @Transactional
    public Landing reset(User user) {
        landingMacros.deleteByUserId(user.getId());
        return get(user);
    }
}
