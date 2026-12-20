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
                                    Optional<String> charset, boolean strictCharset,
                                    BiConsumer<ValidationCode, List<String>> report) {
        var characters = value.codePoints().iterator();
        var defaults = language == LanguageVersion.ILI24 ? REPERTOIRE_24 : REPERTOIRE_23;
        int outside = -1;
        int firstPosition = 0;
        for (int position = 1; characters.hasNext(); position++) {
            int cp = characters.nextInt();
            if (Character.isISOControl(cp)) {
                if (kind != TextKind.MTEXT || cp != 9 && cp != 10 && cp != 13) {
                    report.accept(ValidationCode.TEXT_CHARACTER_NOT_ALLOWED,
                            List.of(codePoint(cp), kind.name(), Integer.toString(position)));
                    return Coverage.CHECKED;
                }
            } else if (cp >= 0xD800 && cp <= 0xDFFF) {
                report.accept(ValidationCode.TEXT_CHARACTER_NOT_ALLOWED, List.of());
                return Coverage.CHECKED;
            } else if (strictCharset && charset.isEmpty() && outside < 0
                    && !(cp >= 32 && cp <= 126) && defaults.indexOf(cp) < 0) {
                // Keep scanning for forbidden controls even after a repertoire mismatch.
                outside = cp;
                firstPosition = position;
            }
        }
        if (!strictCharset) return Coverage.CHECKED;
        if (charset.isPresent()) return checkDeclared(value, charset.get(), report);
        if (outside >= 0) {
            outsideRepertoire(outside, firstPosition, language == LanguageVersion.ILI24
                    ? "the INTERLIS 2.4 processing repertoire (Annex D)"
                    : "the INTERLIS 2.3 default transfer repertoire (Annex B)", report);
        }
        return Coverage.CHECKED;
    }

    private static Coverage checkDeclared(String value, String name, BiConsumer<ValidationCode, List<String>> report) {
        Charset charset;
        try {
            charset = Charset.forName(name);
        } catch (UnsupportedCharsetException | java.nio.charset.IllegalCharsetNameException unsupported) {
            return Coverage.UNCHECKED;
        }
        if (!charset.canEncode()) return Coverage.UNCHECKED;
        var encoder = charset.newEncoder();
        if (encoder.canEncode(value)) return Coverage.CHECKED;
        var characters = value.codePoints().iterator();
        for (int position = 1; characters.hasNext(); position++) {
            int cp = characters.nextInt();
            if (!encoder.canEncode(Character.toString(cp))) {
                outsideRepertoire(cp, position, "the INTERLIS 2.4 processing repertoire (CHARSET "
                        + name + ", section 3.5 and Annex D)", report);
                return Coverage.CHECKED;
            }
        }
        return Coverage.UNCHECKED;
    }

    private static void outsideRepertoire(int cp, int position, String repertoire,
                                          BiConsumer<ValidationCode, List<String>> report) {
        report.accept(ValidationCode.TEXT_CHARACTER_OUTSIDE_REPERTOIRE, List.of(codePoint(cp),
                Character.toString(cp), Integer.toString(position), repertoire));
    }

    private static String codePoint(int cp) {
        return String.format(Locale.ROOT, "U+%04X", cp);
    }
}
