package guru.interlis.csv;

/** CSV format, resource or binding failure. Positions are one-based, zero if unavailable. */
public final class CsvException extends RuntimeException {
    public enum Reason { CONFIGURATION, SYNTAX, LIMIT, IO }
    private final Reason reason;
    private final int line, column;
    CsvException(Reason reason, String message, int line, int column, Throwable cause) {
        super("CSV " + reason + (line > 0 ? " at " + line + ":" + column : "") + " - " + message, cause);
        this.reason = reason;
        this.line = line;
        this.column = column;
    }
    static CsvException config(String message) {
        return new CsvException(Reason.CONFIGURATION, message, 0, 0, null);
    }
    public Reason reason() { return reason; }
    public int line() { return line; }
    public int column() { return column; }
}
