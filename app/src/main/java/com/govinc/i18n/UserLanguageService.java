package com.govinc.i18n;

import com.govinc.authorization.AuthorizationService;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Locale;
import java.util.Optional;

/**
 * Per-user preferred language (users.preferred_language): lookup for the locale resolver (cached in the
 * HTTP session, anonymous requests never touch the database), persistence, and the language of mail recipients.
 */
@Service
public class UserLanguageService {

    /** Session attribute holding the signed-in user's preferred language tag, or "" when there is none. */
    static final String SESSION_ATTRIBUTE = UserLanguageService.class.getName() + ".PREFERRED";

    private final UserRepository userRepository;
    private final I18nService i18nService;
    private AuthorizationService authorizationService;

    public UserLanguageService(UserRepository userRepository, I18nService i18nService) {
        this.userRepository = userRepository;
        this.i18nService = i18nService;
    }

    @Autowired(required = false)
    void setAuthorizationService(AuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    /** Supported language tag for the value (e.g. "de-CH" -> "de"), or null when blank/unsupported. */
    public String normalize(String languageTag) {
        Locale supported = i18nService.findSupported(languageTag);
        return supported != null ? supported.toLanguageTag() : null;
    }

    /** The signed-in user's stored language if it is still supported, else null. Null for anonymous requests. */
    public Locale preferredLocale(HttpServletRequest request) {
        if (authorizationService == null || !isSignedIn()) return null;
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object cached = session.getAttribute(SESSION_ATTRIBUTE);
            if (cached instanceof String tag) return tag.isEmpty() ? null : i18nService.findSupported(tag);
        }
        User user = authorizationService.getCurrentUser();
        String tag = user != null ? normalize(user.getPreferredLanguage()) : null;
        if (session != null) session.setAttribute(SESSION_ATTRIBUTE, tag != null ? tag : "");
        return tag != null ? i18nService.findSupported(tag) : null;
    }

    /** Stores an explicit language choice for the signed-in user (no-op for anonymous requests). */
    public void rememberChoice(HttpServletRequest request, Locale locale) {
        if (authorizationService == null || locale == null || !isSignedIn()) return;
        String tag = normalize(locale.toLanguageTag());
        User user = authorizationService.getCurrentUser();
        if (tag == null || user == null) return;
        if (!tag.equals(user.getPreferredLanguage())) {
            user.setPreferredLanguage(tag);
            userRepository.save(user);
        }
        HttpSession session = request.getSession(false);
        if (session != null) session.setAttribute(SESSION_ATTRIBUTE, tag);
    }

    /** Keeps the session cache in sync after the preference was changed through the personal settings API. */
    public void updateSessionCache(String tag) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return;
        HttpSession session = attributes.getRequest().getSession(false);
        if (session != null) session.setAttribute(SESSION_ATTRIBUTE, tag != null ? tag : "");
    }

    /** Language for a mail to this address: the recipient's stored preference, else the default language. */
    public Locale localeForEmail(String email) {
        if (email != null && !email.isBlank()) {
            String trimmed = email.trim();
            Optional<User> user = userRepository.findByEmail(trimmed);
            if (user == null || user.isEmpty()) user = userRepository.findByEmail(trimmed.toLowerCase(Locale.ROOT));
            if (user != null && user.isPresent()) {
                Locale preferred = i18nService.findSupported(user.get().getPreferredLanguage());
                if (preferred != null) return preferred;
            }
        }
        return i18nService.getDefaultLocale();
    }

    private boolean isSignedIn() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
    }
}
