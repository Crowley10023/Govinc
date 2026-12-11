package com.govinc.translation;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.maturity.MaturityAnswer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lets the Govinc Excel re-import read an export that was written in a content language (CR-008 point 5): the translated
 * control names, descriptions and answer texts of a catalog are indexed like the originals (description first, then the
 * composite key, then reference and name when unique), per language, so a translated workbook resolves to the same
 * controls and answers as an untranslated one. Used as a fallback after the original texts did not match.
 */
@Component
public class TranslatedCatalogIndex {

    private final ContentTranslationService translations;

    public TranslatedCatalogIndex(ContentTranslationService translations) {
        this.translations = translations;
    }

    /** Resolves translated texts of one catalog to its controls and maturity answers. */
    public static final class Index {
        private final List<LanguageIndex> languages = new ArrayList<>();
        private final Map<String, MaturityAnswer> answers = new HashMap<>();

        public boolean isEmpty() {
            return languages.isEmpty() && answers.isEmpty();
        }

        /** Same order as the original lookup: description, composite key, reference (unique), name (unique). */
        public SecurityControl resolveControl(String ref, String name, String desc) {
            String kRef = normalise(ref);
            String kName = normalise(name);
            String kDesc = normalise(desc);
            for (LanguageIndex index : languages) {
                SecurityControl control = null;
                if (!kDesc.isEmpty()) control = index.byDesc.get(kDesc);
                if (control == null) {
                    String compound = kRef + "||" + kName + "||" + kDesc;
                    if (!compound.equals("||||")) control = index.byCompound.get(compound);
                }
                if (control == null && !kRef.isEmpty()) control = index.byRef.get(kRef);
                if (control == null && !kName.isEmpty()) control = index.byName.get(kName);
                if (control != null) return control;
            }
            return null;
        }

        public MaturityAnswer resolveAnswer(String text) {
            return answers.get(normalise(text));
        }
    }

    private static final class LanguageIndex {
        final Map<String, SecurityControl> byDesc = new HashMap<>();
        final Map<String, SecurityControl> byCompound = new HashMap<>();
        final Map<String, SecurityControl> byRef = new HashMap<>();
        final Map<String, SecurityControl> byName = new HashMap<>();
        final Set<String> ambiguousDesc = new HashSet<>();
        final Set<String> ambiguousRef = new HashSet<>();
        final Set<String> ambiguousName = new HashSet<>();
    }

    public Index build(SecurityCatalog catalog) {
        Index index = new Index();
        List<SecurityControl> controls = catalog.getSecurityControls();
        List<Long> controlIds = controls.stream().map(SecurityControl::getId).toList();
        Map<String, Map<Long, Map<String, String>>> byLanguage = group(translations.findAllLanguages(TranslationTypes.CONTROL, controlIds));
        for (Map.Entry<String, Map<Long, Map<String, String>>> language : byLanguage.entrySet()) {
            LanguageIndex languageIndex = new LanguageIndex();
            for (SecurityControl control : controls) {
                Map<String, String> texts = language.getValue().getOrDefault(control.getId(), Map.of());
                String kRef = normalise(control.getReference());
                String kName = normalise(texts.getOrDefault(TranslationTypes.FIELD_NAME, control.getName()));
                String kDesc = normalise(texts.getOrDefault(TranslationTypes.FIELD_DETAIL, control.getDetail()));
                if (!kDesc.isEmpty() && languageIndex.byDesc.putIfAbsent(kDesc, control) != null) languageIndex.ambiguousDesc.add(kDesc);
                String compound = kRef + "||" + kName + "||" + kDesc;
                if (!compound.equals("||||")) languageIndex.byCompound.putIfAbsent(compound, control);
                if (!kRef.isEmpty() && languageIndex.byRef.putIfAbsent(kRef, control) != null) languageIndex.ambiguousRef.add(kRef);
                if (!kName.isEmpty() && languageIndex.byName.putIfAbsent(kName, control) != null) languageIndex.ambiguousName.add(kName);
            }
            languageIndex.ambiguousDesc.forEach(languageIndex.byDesc::remove);
            languageIndex.ambiguousRef.forEach(languageIndex.byRef::remove);
            languageIndex.ambiguousName.forEach(languageIndex.byName::remove);
            index.languages.add(languageIndex);
        }
        if (catalog.getMaturityModel() != null) {
            List<MaturityAnswer> answers = new ArrayList<>(catalog.getMaturityModel().getMaturityAnswers());
            List<Long> answerIds = answers.stream().map(MaturityAnswer::getId).toList();
            Map<String, Map<Long, Map<String, String>>> answerTexts = group(translations.findAllLanguages(TranslationTypes.MATURITY_ANSWER, answerIds));
            for (Map<Long, Map<String, String>> perAnswer : answerTexts.values()) {
                for (MaturityAnswer answer : answers) {
                    String text = perAnswer.getOrDefault(answer.getId(), Map.of()).get(TranslationTypes.FIELD_ANSWER);
                    if (text != null) index.answers.putIfAbsent(normalise(text), answer);
                }
            }
        }
        return index;
    }

    /** language -> entity id -> field -> translated text (usable translations only). */
    private static Map<String, Map<Long, Map<String, String>>> group(List<ContentTranslation> rows) {
        Map<String, Map<Long, Map<String, String>>> result = new HashMap<>();
        for (ContentTranslation row : rows) {
            if (row.getText() == null || row.getText().isBlank() || row.getStatus() == TranslationStatus.FAILED) continue;
            result.computeIfAbsent(row.getLanguage(), l -> new HashMap<>())
                    .computeIfAbsent(row.getEntityId(), id -> new HashMap<>()).put(row.getFieldName(), row.getText());
        }
        return result;
    }

    private static String normalise(String s) {
        if (s == null) return "";
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC);
        n = n.replace('\u00A0', ' ');
        n = n.replaceAll("\\s+", " ").trim();
        return n.toLowerCase(Locale.ROOT);
    }
}
