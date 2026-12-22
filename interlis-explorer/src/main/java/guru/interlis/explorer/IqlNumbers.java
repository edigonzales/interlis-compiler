package guru.interlis.explorer;

import java.math.BigDecimal;

/** Plain spelling shared by stored values and parameters. Covers the XTF exponent and digit limits. */
final class IqlNumbers {
    private IqlNumbers() {}

    static String plain(BigDecimal value) {
        var normalized = value.stripTrailingZeros();
        if (Math.abs((long) normalized.scale()) + normalized.precision() > 65_536) {
            throw new ArithmeticException("Numeric expansion exceeds the IQL limit");
        }
        return normalized.toPlainString();
    }

    // Start from DuckDB's shortest round-trip spelling. Casting DOUBLE straight to
    // DECIMAL can introduce spurious digits even for an exact integer like 1e15.
    static String measurement(String expression) {
        return canonical("(" + expression + ")::VARCHAR::DECIMAL(38,18)");
    }

    static String canonical(String decimal) {
        return "rtrim(rtrim((" + decimal + ")::VARCHAR, '0'), '.')";
    }

    // StoreCodec writes BigDecimal.toString(). Move the point with string operations
    // so exponents never pass through DOUBLE or the narrower arithmetic DECIMAL.
    static String ordinate(String exact) {
        return """
                SELECT CASE WHEN n IS NULL THEN NULL WHEN trim(d, '0') = '' THEN '0'
                    WHEN abs(p) > 65536 THEN error('Numeric expansion exceeds the IQL limit')
                    ELSE sign || coalesce(nullif(ltrim(split_part(v, '.', 1), '0'), ''), '0')
                    || rtrim(rtrim('.' || split_part(v, '.', 2), '0'), '.') END AS ordinate
                FROM (
                    SELECT *, CASE WHEN p <= 0 THEN '0.' || repeat('0', -p) || d
                        WHEN p >= length(d) THEN d || repeat('0', p - length(d))
                        ELSE left(d, p) || '.' || substr(d, p+1) END AS v
                    FROM (
                        SELECT n, IF(starts_with(n, '-'), '-', '') AS sign,
                            replace(m, '.', '') AS d,
                            length(split_part(m, '.', 1)) + coalesce(nullif(split_part(n, 'E', 2), '')::BIGINT, 0) AS p
                        FROM (SELECT n, ltrim(split_part(n, 'E', 1), '-') AS m FROM (SELECT %s AS n))
                    )
                )
                """.formatted(exact);
    }

    static String key(String expression) {
        return "iql_order_key(" + expression + ")";
    }
}
