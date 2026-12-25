package guru.interlis.csv;

import guru.interlis.execution.CancellationToken;
import java.io.*;
import java.util.ArrayList;
import static guru.interlis.csv.CsvException.Reason.*;

/*
 * Adapted from ch.interlis.iom_j.csv.CsvReader.readValues, iox-ili 8e966a08.
 * Copyright (c) 2006 Eisenhut Informatik AG, see META-INF/iox-ili-MIT-X.txt.
 * Keep the character state machine but use EOF, not ready(), and a common
 * field boundary for quoted, unquoted and empty values.
 */
final class CsvRecords implements AutoCloseable {
    private enum State { START, UNQUOTED, QUOTED, END_QUOTE }
    private final Reader input;
    private final CsvReadOptions options;
    private final StringBuilder value = new StringBuilder();
    private final char[] buffer = new char[8192];
    private int pos, size, line = 1, column = 1;
    private boolean previousCR, first = true;
    final ArrayList<String> fields = new ArrayList<>();
    private int[] lines = new int[16], columns = new int[16];
    int start;

    CsvRecords(Reader input, CsvReadOptions options) {
        this.input = input;
        this.options = options;
    }
    int line(int i) { return lines[i]; }
    int column(int i) { return columns[i]; }
    private CsvException error(CsvException.Reason reason, String message) {
        return new CsvException(reason, message, line, column, null);
    }

    boolean next(boolean[] retain, CancellationToken token) {
        try {
            return readValues(retain, token);
        } catch (IOException ex) {
            throw new CsvException(IO, ex.getMessage(), line, column, ex);
        }
    }

    private boolean readValues(boolean[] retain, CancellationToken token) throws IOException {
        fields.clear();
        var limits = options.limits();
        int count = 0, length = 0;
        start = line;
        int fieldLine = line, fieldColumn = column;
        State state = State.START;
        while (true) {
            if (pos == size) {
                token.throwIfCancellationRequested();
                pos = 0;
                size = Math.max(0, input.read(buffer));
            }
            int c = size == 0 ? -1 : buffer[pos++];
            if (first) {
                first = false;
                if (c == 0xfeff) continue;
            }
            boolean crlf = previousCR && c == '\n';
            previousCR = c == '\r';
            if (crlf && state != State.QUOTED) continue;
            if (c < 0 && count == 0) return false;
            if (c >= 0 && ++count > limits.recordChars()) throw error(LIMIT, "Record too long");
            boolean newline = c == '\r' || c == '\n';
            if (state == State.QUOTED && c < 0) throw error(SYNTAX, "Unclosed quoted field");
            if (state != State.QUOTED && (c == options.separator() || newline || c < 0)) {
                int i = fields.size();
                if (i >= limits.columns()) throw error(LIMIT, "Too many columns");
                if (retain != null && i >= retain.length) throw error(SYNTAX, "Extra column");
                if (i == lines.length) {
                    lines = java.util.Arrays.copyOf(lines, i * 2);
                    columns = java.util.Arrays.copyOf(columns, i * 2);
                }
                lines[i] = fieldLine;
                columns[i] = fieldColumn;
                fields.add(retain == null || retain[i] ? value.toString() : null);
                value.setLength(0);
                length = 0;
                if (c != options.separator()) {
                    if (retain != null && fields.size() != retain.length) throw error(SYNTAX, "Missing column");
                    if (newline) { line++; column = 1; }
                    return true;
                }
                state = State.START;
                fieldLine = line;
                fieldColumn = ++column;
                continue;
            }
            if (c == options.quote()) {
                if (state == State.UNQUOTED) throw error(SYNTAX, "Quote inside unquoted field");
                if (state != State.END_QUOTE) {
                    state = state == State.QUOTED ? State.END_QUOTE : State.QUOTED;
                    column++;
                    continue;
                }
                state = State.QUOTED;
            } else if (state == State.END_QUOTE) {
                throw error(SYNTAX, "Unexpected character after closing quote");
            } else if (state == State.START) state = State.UNQUOTED;
            if (++length > limits.fieldChars()) throw error(LIMIT, "Field too long");
            boolean keep = retain == null || fields.size() < retain.length && retain[fields.size()];
            if (state == State.UNQUOTED) {
                // Copy a plain span at once, without crossing a refill or a syntax boundary.
                int from = pos - 1;
                int end = pos + Math.min(size - pos, Math.min(limits.fieldChars() - length, limits.recordChars() - count));
                while (pos < end) {
                    char next = buffer[pos];
                    if (next == options.separator() || next == options.quote() || next == '\r' || next == '\n') break;
                    pos++;
                }
                int span = pos - from;
                if (keep) value.append(buffer, from, span);
                count += span - 1;
                length += span - 1;
                column += span;
                continue;
            }
            if (keep) value.append((char)c);
            if (newline) {
                if (!crlf) line++;
                column = 1;
            } else column++;
        }
    }

    @Override public void close() {
        try { input.close(); }
        catch (IOException ex) { throw new CsvException(IO, ex.getMessage(), line, column, ex); }
    }
}
