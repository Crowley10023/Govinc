package com.govinc.i18n;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Locale;

/**
 * UI language resolution: ?lang=xx (saved in a cookie and, when signed in, in the user's profile) wins, then the
 * signed-in user's stored preference, the cookie, the browser's Accept-Language and finally the default language.
 */
@Configuration
public class I18nConfig implements WebMvcConfigurer {

    public static final String LANG_PARAM = "lang";
    public static final String LANG_COOKIE = "GOVINC_LANG";

    private final I18nService i18nService;
    private final ObjectProvider<UserLanguageService> userLanguages;

    public I18nConfig(I18nService i18nService, ObjectProvider<UserLanguageService> userLanguages) {
        this.i18nService = i18nService;
        this.userLanguages = userLanguages;
    }

    /** Bean name must be "localeResolver" so DispatcherServlet and Spring Boot pick it up. */
    @Bean(name = "localeResolver")
    public LocaleResolver localeResolver() {
        return new UiLocaleResolver(i18nService, userLanguages);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        LocaleResolver resolver = localeResolver();
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String requested = request.getParameter(LANG_PARAM);
                if (requested != null && !requested.isBlank()) {
                    Locale supported = i18nService.findSupported(Locale.forLanguageTag(requested.trim()));
                    if (supported != null) {
                        resolver.setLocale(request, response, supported);
                        UserLanguageService users = userLanguages.getIfAvailable();
                        if (users != null) users.rememberChoice(request, supported);
                    }
                }
                return true;
            }
        });
    }
}
