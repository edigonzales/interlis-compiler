package guru.interlis.gui.presentation;

import guru.interlis.source.SourceRange;
import guru.interlis.source.SourceText;
import guru.interlis.syntax.SyntaxSnapshot;
import guru.interlis.syntax.SyntaxToken;
import guru.interlis.syntax.TokenOrigin;
import guru.interlis.syntax.TriviaKind;
import guru.interlis.syntax.TriviaSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** An immutable excerpt. Source offsets are UTF-16, display offsets account for normalised line breaks. */
public record SourcePreviewModel(SourceText source, int startOffset, int endOffset, int firstLine,
                                 String displayText, Optional<SourceRange> selection,
                                 Optional<Highlight> highlight, List<Span> spans) {
    private static final int CONTEXT = 6_000;
    private static final int MAX_UNITS = 18_000;

    public enum Ink { KEYWORD, STRING, NUMBER, COMMENT }
    public record Span(int start, int end, Ink ink) {}
    public record Highlight(int start, int end, SourceRange original, boolean clipped) {}

    public SourcePreviewModel {
        spans = List.copyOf(spans);
    }

    public String originalText() {
        return source.text().substring(startOffset, endOffset);
    }

    public boolean clipped() {
        return startOffset > 0 || endOffset < source.length();
    }

    public static Optional<SourcePreviewModel> from(SourceText source, Optional<SourceRange> selected) {
        return from(source, Optional.empty(), selected);
    }

    /** A foreign range is rejected. Missing or stale syntax leaves the exact source uncoloured. */
    public static Optional<SourcePreviewModel> from(SourceText source, Optional<SyntaxSnapshot> syntax,
                                                    Optional<SourceRange> selected) {
        if (selected.filter(range -> !range.source().equals(source.id()) || !range.revision().equals(source.revision())
                || range.endOffset() > source.length()).isPresent()) return Optional.empty();
        int start = source.length() <= MAX_UNITS ? 0
                : selected.map(range -> Math.max(0, range.startOffset() - CONTEXT)).orElse(0);
        return Optional.of(excerpt(source, syntax, selected, start));
    }

    /** Move by one bounded section, keeping some context at the boundary. */
    public SourcePreviewModel adjacent(Optional<SyntaxSnapshot> syntax, boolean forward) {
        int next = forward ? Math.max(startOffset, endOffset - CONTEXT)
                : Math.max(0, startOffset - (MAX_UNITS - CONTEXT));
        return excerpt(source, syntax, selection, next);
    }

    private static SourcePreviewModel excerpt(SourceText source, Optional<SyntaxSnapshot> syntax,
                                               Optional<SourceRange> selected, int start) {
        var lines = source.lineMap();
        int lineStart = lines.lineStart(lines.positionAt(start).line());
        if (start - lineStart < CONTEXT) start = lineStart;
        int end = Math.min(source.length(), start + MAX_UNITS);
        String text = source.text();
        if (splitsPair(text, start)) start--;
        if (splitsPair(text, end)) end++;
        var display = new StringBuilder(end - start);
        int[] offsets = new int[end - start + 1];
        for (int raw = start; raw < end; raw++) {
            offsets[raw - start] = display.length();
            char ch = text.charAt(raw);
            if (ch == '\r') {
                if (raw + 1 < end && text.charAt(raw + 1) == '\n') offsets[++raw - start] = display.length();
                display.append('\n');
            } else {
                display.append(ch);
            }
        }
        offsets[end - start] = display.length();
        Optional<Highlight> mark = Optional.empty();
        if (selected.isPresent()) {
            SourceRange range = selected.orElseThrow();
            if (range.isEmpty() ? range.startOffset() >= start && range.startOffset() <= end
                    : range.startOffset() < end && range.endOffset() > start) {
                mark = Optional.of(new Highlight(offsets[Math.max(range.startOffset(), start) - start],
                        offsets[Math.min(range.endOffset(), end) - start], range,
                        range.startOffset() < start || range.endOffset() > end));
            }
        }
        var spans = new ArrayList<Span>();
        var matching = syntax.filter(value -> value.source().id().equals(source.id())
                && value.source().revision().equals(source.revision())
                && value.source().contentFingerprint().equals(source.contentFingerprint()));
        if (matching.isPresent()) {
            var snapshot = matching.orElseThrow();
            collect(snapshot.tokens(), SyntaxToken::range, token -> token.origin() != TokenOrigin.SOURCE ? null
                    : switch (token.kind()) {
                        case KEYWORD -> Ink.KEYWORD;
                        case STRING -> Ink.STRING;
                        case NUMBER -> Ink.NUMBER;
                        default -> null;
                    }, start, end, offsets, spans);
            collect(snapshot.trivia(), TriviaSpan::range, trivia ->
                    trivia.kind() == TriviaKind.WHITESPACE_GAP ? null : Ink.COMMENT, start, end, offsets, spans);
        }
        return new SourcePreviewModel(source, start, end, lines.positionAt(start).line() + 1,
                display.toString(), selected, mark, spans);
    }

    private static boolean splitsPair(String text, int offset) {
        return offset > 0 && offset < text.length() && (Character.isLowSurrogate(text.charAt(offset))
                || text.charAt(offset) == '\n' && text.charAt(offset - 1) == '\r');
    }

    private static <T> void collect(List<T> items, Function<T, SourceRange> range, Function<T, Ink> ink,
                                    int start, int end, int[] offsets, List<Span> spans) {
        int low = 0;
        int high = items.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (range.apply(items.get(mid)).endOffset() <= start) low = mid + 1;
            else high = mid;
        }
        for (int index = low; index < items.size(); index++) {
            T item = items.get(index);
            var r = range.apply(item);
            if (r.startOffset() >= end) break;
            Ink colour = ink.apply(item);
            if (colour != null && !r.isEmpty() && r.endOffset() > start) {
                spans.add(new Span(offsets[Math.max(start, r.startOffset()) - start],
                        offsets[Math.min(end, r.endOffset()) - start], colour));
            }
        }
    }
}
