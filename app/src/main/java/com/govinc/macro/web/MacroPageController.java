package com.govinc.macro.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * The management pages of macros (CR-007 point 1). They only render the shell; all data is loaded through the
 * {@code /api/macros} endpoints, which check the role again. ADMIN and ISM only (URL security).
 */
@Controller
public class MacroPageController {

    @GetMapping("/macros")
    public String list() {
        return "macro-list";
    }

    @GetMapping("/macros/new")
    public String create(Model model) {
        model.addAttribute("macroId", "");
        model.addAttribute("macroNew", true);
        return "macro-editor";
    }

    @GetMapping("/macros/{id}")
    public String edit(@PathVariable Long id, Model model) {
        model.addAttribute("macroId", id);
        model.addAttribute("macroNew", false);
        return "macro-editor";
    }
}
