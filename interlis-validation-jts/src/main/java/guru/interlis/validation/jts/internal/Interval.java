package guru.interlis.validation.jts.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Closed decimal interval with outward rounding for operations involving algebraic roots. */
record Interval(BigDecimal low, BigDecimal high, int digits) {
    static final int INITIAL_DIGITS = 34;
    static final int MAX_DIGITS = 544;
    static final int OVERLAPS_ZERO = 2;

    private static final MathContext FLOOR = new MathContext(INITIAL_DIGITS, RoundingMode.FLOOR);
    private static final MathContext CEILING = new MathContext(INITIAL_DIGITS, RoundingMode.CEILING);

    private static MathContext floor(int digits) {
        return digits == INITIAL_DIGITS ? FLOOR : new MathContext(digits, RoundingMode.FLOOR);
    }

    private static MathContext ceiling(int digits) {
        return digits == INITIAL_DIGITS ? CEILING : new MathContext(digits, RoundingMode.CEILING);
    }

    static Interval exact(BigDecimal value, int digits) {
        return new Interval(value, value, digits);
    }

    static Interval rounded(BigDecimal low, BigDecimal high, int digits) {
        return new Interval(low.round(floor(digits)),
                high.round(ceiling(digits)), digits);
    }

    static Interval ratio(BigDecimal numerator, BigDecimal denominator, int digits) {
        return new Interval(numerator.divide(denominator, floor(digits)),
                numerator.divide(denominator, ceiling(digits)), digits);
    }

    Interval add(Interval other) {
        return rounded(low.add(other.low), high.add(other.high), digits);
    }

    Interval negate() {
        return new Interval(high.negate(), low.negate(), digits);
    }

    Interval subtract(Interval other) {
        return rounded(low.subtract(other.high), high.subtract(other.low), digits);
    }

    Interval multiply(Interval other) {
        // Exact operands and intervals of known sign dominate the curve predicates.
        // In these cases the extremal products are known before multiplication.
        if (low.signum() >= 0) {
            if (other.low.signum() >= 0) return rounded(low.multiply(other.low), high.multiply(other.high), digits);
            if (other.high.signum() <= 0) return rounded(high.multiply(other.low), low.multiply(other.high), digits);
            return rounded(high.multiply(other.low), high.multiply(other.high), digits);
        }
        if (high.signum() <= 0) {
            if (other.low.signum() >= 0) return rounded(low.multiply(other.high), high.multiply(other.low), digits);
            if (other.high.signum() <= 0) return rounded(high.multiply(other.high), low.multiply(other.low), digits);
            return rounded(low.multiply(other.high), low.multiply(other.low), digits);
        }
        if (other.low.signum() >= 0) return rounded(low.multiply(other.high), high.multiply(other.high), digits);
        if (other.high.signum() <= 0) return rounded(high.multiply(other.low), low.multiply(other.low), digits);
        var a = low.multiply(other.low);
        var b = low.multiply(other.high);
        var c = high.multiply(other.low);
        var d = high.multiply(other.high);
        return rounded(b.min(c), a.max(d), digits);
    }

    Interval divide(Interval divisor) {
        if (divisor.low.signum() <= 0 && divisor.high.signum() >= 0) {
            throw new ArithmeticException("Divisor interval contains zero");
        }
        var lower = BigDecimal.ONE.divide(divisor.high, floor(digits));
        var upper = BigDecimal.ONE.divide(divisor.low, ceiling(digits));
        return multiply(new Interval(lower, upper, digits));
    }

    Interval square() {
        var magnitude = abs();
        return rounded(magnitude.low.multiply(magnitude.low), magnitude.high.multiply(magnitude.high), digits);
    }

    Interval sqrt() {
        return new Interval(low.max(BigDecimal.ZERO).sqrt(floor(digits)),
                high.sqrt(ceiling(digits)), digits);
    }

    Interval abs() {
        if (low.signum() >= 0) {
            return this;
        }
        if (high.signum() <= 0) {
            return negate();
        }
        return new Interval(BigDecimal.ZERO, high.max(low.negate()), digits);
    }

    int sign() {
        if (low.signum() == high.signum()) {
            return low.signum();
        }
        return OVERLAPS_ZERO;
    }

    BigDecimal middle() {
        return low.add(high).multiply(new BigDecimal("0.5"));
    }
}
