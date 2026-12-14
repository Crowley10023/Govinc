package com.govinc.i18n;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.LocaleContextResolver;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.util.WebUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.Locale;

/**
 * Resolves the UI locale per request: explicit choice of this request (?lang=) &gt; signed-in user's stored
 * preference &gt; cookie GOVINC_LANG &gt; Accept-Language &gt; configured default language.
 */
public class UiLocaleResolver implements LocaleContextResolver {

    private static final String REQUEST_ATTRIBUTE = UiLocaleResolver.class.getName() + ".LOCALE";

    private final I18nService i18nService;
    private final ObjectProvider<UserLanguageService> userLanguages;
    private final CookieLocaleResolver cookieWriter;

    public UiLocaleResolver(I18nService i18nService, ObjectProvider<UserLanguageService> userLanguages) {
        this.i18nService = i18nService;
        this.userLanguages = userLanguages;
        this.cookieWriter = new CookieLocaleResolver(I18nConfig.LANG_COOKIE);
        cookieWriter.setCookieMaxAge(Duration.ofDays(365));
        cookieWriter.setCookieHttpOnly(true);
        cookieWriter.setCookieSameSite("Lax");
    }

    @Override
    public Locale resolveLocale(HttpServletRequest request) {
        Locale resolved = (Locale) request.getAttribute(REQUEST_ATTRIBUTE);
        if (resolved == null) {
            resolved = determine(request);
            request.setAttribute(REQUEST_ATTRIBUTE, resolved);
        }
        return resolved;
    }

    @Override
    public LocaleContext resolveLocaleContext(HttpServletRequest request) {
        return () -> resolveLocale(request);
    }

    @Override
    public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
        cookieWriter.setLocale(request, response, locale);
        request.setAttribute(REQUEST_ATTRIBUTE, locale != null ? locale : determine(request));
    }

    @Override
    public void setLocaleContext(HttpServletRequest request, HttpServletResponse response, LocaleContext localeContext) {
        setLocale(request, response, localeContext != null ? localeContext.getLocale() : null);
    }

    private Locale determine(HttpServletRequest request) {
        UserLanguageService users = userLanguages.getIfAvailable();
        Locale preferred = users != null ? users.preferredLocale(request) : null;
        if (preferred != null) return preferred;

        Cookie cookie = WebUtils.getCookie(request, I18nConfig.LANG_COOKIE);
        if (cookie != null && StringUtils.hasText(cookie.getValue())) {
            Locale fromCookie = i18nService.findSupported(parse(cookie.getValue()));
            if (fromCookie != null) return fromCookie;
        }

        if (StringUtils.hasText(request.getHeader("Accept-Language"))) {
            for (Locale candidate : Collections.list(request.getLocales())) {
                Locale supported = i18nService.findSupported(candidate);
                if (supported != null) return supported;
            }
        }
        return i18nService.getDefaultLocale();
    }

    private static Locale parse(String value) {
        try {
            return StringUtils.parseLocale(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
