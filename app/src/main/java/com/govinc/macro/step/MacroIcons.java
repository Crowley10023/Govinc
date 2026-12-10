package com.govinc.macro.step;

import java.util.List;

/**
 * The icons a macro can use: a selection from the GX icon set ({@code #gx-i-<name>} in {@code fragments/icons.html}),
 * without the icons that stand for interface controls.
 */
public final class MacroIcons {

    public static final List<String> ALLOWED = List.of(
            "clipboard", "shield", "building", "chart", "compass", "user", "users", "globe", "clock", "plus",
            "check-circle", "list", "list-check", "link", "layers", "book", "tag", "target", "gauge", "template",
            "sitemap", "grid", "pie", "activity", "folder", "key", "sparkles", "database", "mail", "inbox",
            "calendar", "refresh", "lock", "eye", "home");

    private MacroIcons() { }
}
