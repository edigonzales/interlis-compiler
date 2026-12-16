package guru.interlis.cli;

import java.nio.file.Path;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class Ili2cCacheCliTest {
    @TempDir Path directory;
    final DefaultRepositoryCacheTest fixture = new DefaultRepositoryCacheTest();
    @BeforeEach void setup() { fixture.directory=directory; }
    @AfterEach void stop() { fixture.stop(); }

    @Test void coldLoadsEachInputOnceAndWarmRunUsesNoNetwork() throws Exception {
        String base=fixture.repository();
        var cold=fixture.run("check","Projekt.ili","--repository",base,"--verbose");
        fixture.success(cold);
        assertEquals(2,fixture.requests.get(),cold.err());
        int before=fixture.requests.get();
        var warm=fixture.run("check","Projekt.ili","--repository",base,"--verbose");
        fixture.success(warm); assertEquals(before,fixture.requests.get(),warm.err());
        assertTrue(cold.err().contains("Info: download  <" + base + "Basis.ili>"), cold.err());
        assertTrue(warm.err().contains("Info: selected  <Basis> (1)"), warm.err());
        assertFalse(warm.err().contains("Info: download ") || warm.err().contains("Loaded from cache") || warm.err().contains("HTTP 304"),
                warm.err());
    }
}
