package guru.interlis.xtf;

import javax.xml.stream.Location;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;

/**
 * Trusted host adapter for platforms without the JDK XML implementation.
 * The parser must consume only the supplied borrowed stream, return a fresh
 * namespace-aware cursor at START_DOCUMENT and never resolve DTDs or external
 * entities. It must enforce well-formed XML 1.0, strict UTF-8, the supplied
 * depth and name limits and at most 64 attributes and namespace bindings per
 * element. Name lengths count UTF-16 units. Implementations must
 * preserve nested input failures and report parser locations when available.
 */
@FunctionalInterface
public interface XtfXmlParser {
    /** Typed limit signal for adapters without JAXP diagnostics. */
    final class LimitExceeded extends XMLStreamException {
        /** Reports the parser position at which the configured limit was exceeded. */
        public LimitExceeded(Location location) {
            super("XML structure exceeds reader limits", location);
        }
    }

    /** Opens a nonnull cursor lazily at the first read. Never closes the caller's stream. */
    XMLStreamReader open(InputStream input, int maxDepth, int maxNameLength) throws XMLStreamException;
}
