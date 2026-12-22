package guru.interlis.validation.jts.internal;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IntervalTest {
    @Test
    void signedProductsEncloseAllFourCornersWithOutwardRounding() {
        var values = List.of("-2.92", "-1.1", "0", "1.1", "2.92").stream().map(BigDecimal::new).toList();
        for (var a : values) for (var b : values) {
            if (a.compareTo(b) > 0) continue;
            for (var c : values) for (var d : values) {
                if (c.compareTo(d) > 0) continue;
                var ac = a.multiply(c);
                var ad = a.multiply(d);
                var bc = b.multiply(c);
                var bd = b.multiply(d);
                var product = new Interval(a, b, 2).multiply(new Interval(c, d, 2));
                var expected = Interval.rounded(ac.min(ad).min(bc).min(bd), ac.max(ad).max(bc).max(bd), 2);
                assertEquals(0, expected.low().compareTo(product.low()));
                assertEquals(0, expected.high().compareTo(product.high()));
            }
        }
        assertEquals(new Interval(BigDecimal.ZERO, new BigDecimal("8.6"), 2),
                new Interval(new BigDecimal("-2.92"), BigDecimal.ONE, 2).square());
    }
}
