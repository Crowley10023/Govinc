package com.govinc.i18n;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class I18nLanguagesTest {

    private final I18nService i18n = new I18nService(List.of("en", "de", "fr", "es", "cs"));

    @Test
    void fiveLanguagesWithNativeNamesInTheConfiguredOrder() {
        assertThat(i18n.languages()).extracting(I18nService.Language::code).containsExactly("en", "de", "fr", "es", "cs");
        assertThat(i18n.languages()).extracting(I18nService.Language::nativeName)
                .containsExactly("English", "Deutsch", "Français", "Español", "Čeština");
    }

    @Test
    void regionalVariantsAreMappedToTheBaseLanguage() {
        assertThat(i18n.findSupported("cs-CZ")).isEqualTo(Locale.forLanguageTag("cs"));
        assertThat(i18n.findSupported("es-MX")).isEqualTo(Locale.forLanguageTag("es"));
        assertThat(i18n.findSupported("es-ES")).isEqualTo(Locale.forLanguageTag("es"));
        assertThat(i18n.findSupported("de-CH")).isEqualTo(Locale.forLanguageTag("de"));
        assertThat(i18n.findSupported("pl")).isNull();
    }

    @Test
    void czechAndSpanishBundlesLoadWithDiacritics() {
        assertThat(java.util.ResourceBundle.getBundle("messages", Locale.forLanguageTag("cs")).getString("nav.home")).isEqualTo("Úvodní stránka");
        assertThat(java.util.ResourceBundle.getBundle("messages", Locale.forLanguageTag("es")).getString("login.title")).isEqualTo("Iniciar sesión");
    }
}
