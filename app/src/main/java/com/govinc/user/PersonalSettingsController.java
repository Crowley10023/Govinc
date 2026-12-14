package com.govinc.user;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import com.govinc.i18n.UserLanguageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/personal-settings")
public class PersonalSettingsController {
    private final AuthorizationService authorizationService;
    private final UserRepository userRepository;
    private final UserLanguageService userLanguageService;

    @Autowired(required = false)
    private Messages messages;

    private String t(String key, String fallback) {
        return messages != null ? messages.getOrDefault(key, fallback) : fallback;
    }

    public PersonalSettingsController(AuthorizationService authorizationService, UserRepository userRepository,
                                      UserLanguageService userLanguageService) {
        this.authorizationService = authorizationService;
        this.userRepository = userRepository;
        this.userLanguageService = userLanguageService;
    }

    @GetMapping
    public Settings getSettings() {
        return toSettings(currentUser());
    }

    /**
     * Updates the provided preferences only: mailForNewTasks and/or preferredLanguage
     * (blank clears the stored language; unsupported language codes are ignored).
     */
    @PostMapping
    public Settings saveSettings(@RequestBody Settings settings) {
        String language = settings.preferredLanguage() == null ? null : userLanguageService.normalize(settings.preferredLanguage());
        boolean clearLanguage = settings.preferredLanguage() != null && settings.preferredLanguage().isBlank();
        if (settings.mailForNewTasks() == null && language == null && !clearLanguage) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, t("srv.user.settings.missingPreference", "Missing mail preference"));
        }
        User user = currentUser();
        if (settings.mailForNewTasks() != null) {
            user.setMailForNewTasks(settings.mailForNewTasks());
        }
        if (language != null || clearLanguage) {
            user.setPreferredLanguage(language);
        }
        userRepository.save(user);
        if (language != null || clearLanguage) {
            userLanguageService.updateSessionCache(language);
        }
        return toSettings(user);
    }

    private Settings toSettings(User user) {
        return new Settings(user.isMailForNewTasks(), userLanguageService.normalize(user.getPreferredLanguage()));
    }

    private User currentUser() {
        User user = authorizationService.getCurrentUser();
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, t("srv.user.settings.userNotFound", "User account not found"));
        }
        return user;
    }

    public record Settings(Boolean mailForNewTasks, String preferredLanguage) {
        public Settings(Boolean mailForNewTasks) {
            this(mailForNewTasks, null);
        }
    }
}