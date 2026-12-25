package guru.interlis.csv;

/** Positive limits in UTF-16 units per field and record, columns and data records. */
public record CsvReadLimits(int fieldChars, int recordChars, int columns, long records) {
    public CsvReadLimits {
        if (fieldChars < 1 || recordChars < 1 || columns < 1 || records < 1)
            throw new IllegalArgumentException("Expected positive CSV limits");
    }
    public static CsvReadLimits defaults() { return new CsvReadLimits(1 << 20, 8 << 20, 8192, 10_000_000); }
}
