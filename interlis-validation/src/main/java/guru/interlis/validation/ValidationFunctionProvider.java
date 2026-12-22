package guru.interlis.validation;

/**
 * Registers trusted implementations for one checked schema, before input is read.
 * A JVM host can supply providers directly or discover them using ServiceLoader.
 * No session state may be retained by a registered implementation.
 */
@FunctionalInterface
public interface ValidationFunctionProvider {
    /** Register functions synchronously. A conflict or incompatible declaration fails planning. */
    void register(FunctionRegistry registry);
}
