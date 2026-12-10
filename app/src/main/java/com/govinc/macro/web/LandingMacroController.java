package com.govinc.macro.web;

import com.govinc.macro.service.LandingMacroService;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * {@code /api/me/landing-macros}: the macros of the current user's landing page. Always the caller's own selection;
 * there is no way to read or change another user's list. CSRF applies to PUT and DELETE.
 */
@RestController
@RequestMapping("/api/me/landing-macros")
public class LandingMacroController {

    @Autowired
    private MacroApiSupport support;
    @Autowired
    private MacroApiMapper mapper;
    @Autowired
    private MacroRequestParser parser;
    @Autowired
    private LandingMacroService landingService;

    /** {@code landing}: the tiles in order; {@code macros}: every runnable macro for the customise dialog. */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> get() {
        User user = support.requireUser();
        return mapper.landing(landingService.get(user));
    }

    /** Body {@code {"macroIds": [3, 1]}}: the selected macros in display order; every id must be runnable by the caller. */
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> put(@RequestBody String body) {
        User user = support.requireUser();
        return mapper.landing(landingService.save(user, parser.macroIds(body)));
    }

    /** Back to the default list (all visible macros by name). */
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> reset() {
        User user = support.requireUser();
        return mapper.landing(landingService.reset(user));
    }
}
