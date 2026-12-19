package guru.interlis.validation;

import guru.interlis.model.LanguageVersion;
import guru.interlis.model.TextKind;

import java.nio.charset.Charset;
import java.nio.charset.UnsupportedCharsetException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiConsumer;

import static guru.interlis.validation.ScalarRules.Coverage;

final class TextRules {
    // Non-ASCII entries in Annex B (2.3) and Annex D (2.4).
    private static final String REPERTOIRE_23 = "§«»ÄÆÇÈÉÑÖÜàáâäæçèéêëìíîïñòóôõöùúûü€";
    private static final String REPERTOIRE_24 = "£§«»ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãäåæçèéêëìíîïðñòóôõöøùúûüýþÿ€";

    private TextRules() { }

    static Coverage checkRepertoire(String value, TextKind kind, LanguageVersion language,
                                       Optional<String> charset, BiConsumer<ValidationCode, List<String>> report) {
        var characters = value.codePoints().iterator();
        var defaults = language == LanguageVersion.ILI24 ? REPERTOIRE_24 : REPERTOIRE_23;
        boolean standard = true;
        for (int position = 1; characters.hasNext(); position++) {
            int cp = characters.nextInt();
            if (Character.isISOControl(cp)) {
                if (kind != TextKind.MTEXT || cp != 9 && cp != 10 && cp != 13) {
                    report.accept(ValidationCode.TEXT_CHARACTER_NOT_ALLOWED,
                            List.of(String.format(Locale.ROOT, "U+%04X", cp), kind.name(), Integer.toString(position)));
                    return Coverage.CHECKED;
                }
            } else if (cp >= 0xD800 && cp <= 0xDFFF) {
                report.accept(ValidationCode.TEXT_CHARACTER_NOT_ALLOWED, List.of());
                return Coverage.CHECKED;
            } else if (!(cp >= 32 && cp <= 126) && defaults.indexOf(cp) < 0) {
                standard = false;
            }
        }
        if (charset.isEmpty()) {
            // An extension repertoire can be agreed externally; the neutral stream
            // carries no such agreement. Keep the Annex fallback's uncertainty visible.
            return standard ? Coverage.CHECKED : Coverage.UNCHECKED;
        }
        try {
            // The model declares a processing repertoire, not an exclusive transfer repertoire.
            return Charset.forName(charset.orElseThrow()).newEncoder().canEncode(value)
                    ? Coverage.CHECKED : Coverage.UNCHECKED;
        } catch (UnsupportedCharsetException | java.nio.charset.IllegalCharsetNameException unsupported) {
            return Coverage.UNCHECKED;
        }
    }
}
