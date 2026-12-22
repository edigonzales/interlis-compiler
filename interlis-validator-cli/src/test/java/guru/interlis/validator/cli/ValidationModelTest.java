package guru.interlis.validator.cli;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.spi.ToolProvider;

import static org.junit.jupiter.api.Assertions.*;

class ValidationModelTest {
    private static final Path EXAMPLE = Path.of(System.getProperty("repo.root"), "examples/sdk/validation/functions");

    @Test
    void includesTheGenericObjectPoolWithoutInstallingPlugins(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("ObjectPool_V1_0.ili"), """
                INTERLIS 2.4;
                TYPE MODEL ObjectPool_V1_0 (en) AT "http://www.interlis.ch/models" VERSION "2025-06-25" =
                  FUNCTION allObjects(ObjectClass: CLASS): BAG OF ANYSTRUCTURE;
                  FUNCTION filter(Objects: BAG OF ANYSTRUCTURE; Filter: TEXT): BAG OF ANYSTRUCTURE;
                END ObjectPool_V1_0.
                """);
        Files.writeString(temp.resolve("Counts.ili"), """
                INTERLIS 2.4;
                MODEL Counts AT "https://example.org" VERSION "1" =
                  IMPORTS Points, ObjectPool_V1_0;
                  VIEW TOPIC Review =
                    DEPENDS ON Points.Survey;
                    VIEW Measurements PROJECTION OF p~Points.Survey.Point; =
                      ALL OF p;
                      MANDATORY CONSTRAINT Measured:
                        INTERLIS.elementCount(ObjectPool_V1_0.filter(
                          ObjectPool_V1_0.allObjects(>Points.Survey.Point), "DEFINED(height)")) == 2;
                    END Measurements;
                  END Review;
                END Counts.
                """);
        var result = run(EXAMPLE, 0, "--repository", temp.toString(), "--repository", EXAMPLE.toString(),
                "--validation-model", "Counts", "points.xtf");
        assertTrue(result.getAsJsonArray("unchecked").isEmpty());
        assertEquals(3, result.getAsJsonArray("viewConstraints").get(0)
                .getAsJsonObject().get("occurrences").getAsInt());
    }

    @Test
    void evaluatesOnlySelectedValidationModelsAndReportsSourceRows(@TempDir Path temp) throws Exception {
        var plain = run(EXAMPLE, 0, "points.xtf");
        assertEquals(0, plain.get("violations").getAsLong());
        var views = run(EXAMPLE, 1, "--validation-model", "HeightChecks", "points.xtf");
        assertViolation(views, "NonZero", "b");
        var duplicate = Files.readString(EXAMPLE.resolve("points.xtf"))
                .replace("<number>002</number><height>0.00", "<number>001</number><height>1.00");
        Files.writeString(temp.resolve("duplicate.xtf"), duplicate);
        var unique = run(temp, 1, "--repository", EXAMPLE.toString(), "--validation-model", "HeightChecks", "duplicate.xtf");
        assertEquals("DATASET_UNIQUE_DUPLICATE", unique.getAsJsonArray("diagnostics").get(0)
                .getAsJsonObject().get("code").getAsString());
    }

    @Test
    void followsCopiedRolesOnAnEmbeddedAssociation(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("Survey.ili"), """
                INTERLIS 2.4;
                MODEL Survey AT "https://example.org" VERSION "1" =
                  TOPIC Data =
                    CLASS Parent = amount: 0..100; END Parent;
                    CLASS Item = amount: 0..100; END Item;
                    ASSOCIATION Link =
                      parent -- {1} Parent;
                      items -- {0..*} Item;
                    END Link;
                  END Data;
                END Survey.
                """);
        Files.writeString(temp.resolve("Checks.ili"), """
                INTERLIS 2.4;
                MODEL Checks AT "https://example.org" VERSION "1" =
                  IMPORTS Survey;
                  VIEW TOPIC Review =
                    DEPENDS ON Survey.Data;
                    VIEW Links PROJECTION OF rel~Survey.Data.Link; =
                      ALL OF rel;
                      MANDATORY CONSTRAINT SameValue: parent->amount == items->amount;
                    END Links;
                  END Review;
                END Checks.
                """);
        Files.writeString(temp.resolve("links.xtf"), """
                <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS" xmlns="http://www.interlis.ch/xtf/2.4/Survey">
                  <i:headersection><i:models><i:model>Survey</i:model></i:models><i:sender>test</i:sender></i:headersection>
                  <i:datasection><Data i:bid="data">
                    <Item i:tid="item"><amount>7</amount><parent i:ref="target"/></Item>
                    <Parent i:tid="target"><amount>5</amount></Parent>
                  </Data></i:datasection>
                </i:transfer>
                """);
        var result = run(temp, 1, "--validation-model", "Checks", "links.xtf");
        assertViolation(result, "SameValue", "item");
    }

    @Test
    void evaluatesASeparateUnionViewIn23(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("Survey.ili"), """
                INTERLIS 2.3;
                MODEL Survey AT "https://example.org" VERSION "1" =
                  TOPIC Data =
                    CLASS First = label: TEXT; END First;
                    CLASS Second = label: TEXT; END Second;
                  END Data;
                END Survey.
                """);
        Files.writeString(temp.resolve("Checks.ili"), """
                INTERLIS 2.3;
                MODEL Checks AT "https://example.org" VERSION "1" =
                  IMPORTS Survey;
                  VIEW TOPIC Review =
                    DEPENDS ON Survey.Data;
                    VIEW Combined UNION OF a~Survey.Data.First, b~Survey.Data.Second; =
                      label: TEXT := a->label,b->label;
                      MANDATORY CONSTRAINT label == "ok";
                    END Combined;
                  END Review;
                END Checks.
                """);
        Files.writeString(temp.resolve("both.xtf"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                  <HEADERSECTION VERSION="2.3" SENDER="test"><MODELS>
                    <MODEL NAME="Survey" VERSION="1" URI="https://example.org"/>
                  </MODELS></HEADERSECTION>
                  <DATASECTION><Survey.Data BID="data">
                    <Survey.Data.First TID="a"><label>ok</label></Survey.Data.First>
                    <Survey.Data.Second TID="b"><label>wrong</label></Survey.Data.Second>
                  </Survey.Data></DATASECTION>
                </TRANSFER>
                """);
        var result = run(temp, 1, "--validation-model", "Checks", "both.xtf");
        assertEquals(1, result.get("violations").getAsInt(), result::toString);
        var error = result.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("MANDATORY_CONSTRAINT_FALSE", error.get("code").getAsString());
        assertEquals("b", error.getAsJsonObject("location").get("tid").getAsString());
    }

    private static Path pluginDirectory() throws java.io.IOException {
        var root = Files.createDirectories(Path.of(System.getProperty("plugin.fixtures")));
        return Files.createTempDirectory(root, "layer-");
    }

    @Test
    void runsTheExampleModuleWithNoProcessWideRegistration() throws Exception {
        var temp = pluginDirectory();
        var classes = Files.createDirectory(temp.resolve("classes"));
        var jar = temp.resolve("heights.jar").toString();
        var javac = ToolProvider.findFirst("javac").orElseThrow();
        assertEquals(0, javac.run(System.out, System.err, "--module-path", System.getProperty("jdk.module.path"),
                "-proc:none", "-d", classes.toString(), EXAMPLE.resolve("module-info.java").toString(),
                EXAMPLE.resolve("HeightFunctions.java").toString()));
        assertEquals(0, ToolProvider.findFirst("jar").orElseThrow().run(System.out, System.err,
                "--create", "--file", jar, "-C", classes.toString(), "."));
        var result = run(EXAMPLE, 1, "--plugin", jar, "--validation-model", "JavaHeightChecks", "points.xtf");
        assertViolation(result, "ValidHeight", "b");
        assertTrue(result.getAsJsonArray("unchecked").isEmpty());
        var declaration = "HeightFunctions_V1.ili";
        Files.writeString(temp.resolve(declaration), Files.readString(EXAMPLE.resolve(declaration))
                .replace("VERSION \"1\"", "VERSION \"2\""));
        var mismatch = run(EXAMPLE, 3, "--repository", temp.toString(), "--repository", EXAMPLE.toString(),
                "--plugin", jar, "--validation-model", "JavaHeightChecks", "points.xtf");
        assertTrue(mismatch.toString().contains("Incompatible function signature or model version"), mismatch::toString);
        var combined = run(EXAMPLE, 1, "--plugin", jar, "--validation-model", "JavaHeightChecks",
                "--validation-model", "HeightChecks", "points.xtf");
        assertEquals(2, combined.get("violations").getAsInt());
        var conflict = run(EXAMPLE, 3, "--plugin", jar, "--plugin", jar,
                "--validation-model", "JavaHeightChecks", "points.xtf");
        assertTrue(conflict.toString().contains("Duplicate implementation"), conflict::toString);
        var missing = run(EXAMPLE, 5, "--validation-model", "JavaHeightChecks", "points.xtf");
        assertTrue(missing.getAsJsonArray("unchecked").get(0).getAsString()
                .contains("HeightFunctions_V1.isValidHeight"));
    }

    @Test
    void resolvesPluginDependenciesOnlyFromItsLocalLibraryDirectory() throws Exception {
        var temp = pluginDirectory();
        var module = temp.resolve("module-info.java");
        var math = Files.writeString(temp.resolve("Heights.java"), """
                package example.math;
                public class Heights {
                    public static boolean valid(java.math.BigDecimal value) { return value.signum() != 0; }
                }
                """);
        Files.writeString(module, "module example.math { exports example.math; }");
        var javac = ToolProvider.findFirst("javac").orElseThrow();
        var jar = ToolProvider.findFirst("jar").orElseThrow();
        var dependency = temp.resolve("math.jar");
        var library = temp.resolve("math");
        assertEquals(0, javac.run(System.out, System.err, "-d", library.toString(), module.toString(), math.toString()));
        assertEquals(0, jar.run(System.out, System.err, "--create", "--file", dependency.toString(),
                "-C", library.toString(), "."));

        Files.writeString(module, Files.readString(EXAMPLE.resolve("module-info.java"))
                .replace("requires guru", "requires example.math; requires guru"));
        var source = Files.writeString(temp.resolve("HeightFunctions.java"), Files.readString(EXAMPLE.resolve("HeightFunctions.java"))
                .replace("height.exactValue().signum() != 0", "example.math.Heights.valid(height.exactValue())"));
        var classes = temp.resolve("classes");
        var plugin = temp.resolve("heights.jar").toString();
        var path = System.getProperty("jdk.module.path") + java.io.File.pathSeparator + dependency;
        assertEquals(0, javac.run(System.out, System.err, "--module-path", path, "-proc:none",
                "-d", classes.toString(), module.toString(), source.toString()));
        assertEquals(0, jar.run(System.out, System.err, "--create", "--file", plugin, "-C", classes.toString(), "."));

        var missing = run(EXAMPLE, 3, "--plugin", plugin, "--validation-model", "JavaHeightChecks", "points.xtf");
        assertTrue(missing.toString().contains("example.math"), missing::toString);
        Files.move(dependency, Files.createDirectory(temp.resolve("lib")).resolve("math.jar"));
        var loaded = run(EXAMPLE, 1, "--plugin", plugin, "--validation-model", "JavaHeightChecks", "points.xtf");
        assertViolation(loaded, "ValidHeight", "b");
    }

    @Test
    void bindsModelParametersInTheSelectedSchemaAndRejectsInvalidValues(@TempDir Path temp) throws Exception {
        Files.writeString(temp.resolve("Limits.ili"), """
                INTERLIS 2.4;
                MODEL Limits (en) AT "https://example.org/limits" VERSION "1" =
                  IMPORTS Points;
                  PARAMETER minimum: 0 .. 100;
                            label: TEXT*4;
                            enabled: BOOLEAN;
                  VIEW TOPIC Checks =
                    DEPENDS ON Points.Survey;
                    VIEW Measured PROJECTION OF p~Points.Survey.Point;
                      WHERE DEFINED(p->height);
                    =
                      ALL OF p;
                      MANDATORY CONSTRAINT Limit:
                        (PARAMETER enabled AND PARAMETER label == "a=b") => height >= PARAMETER minimum;
                    END Measured;
                  END Checks;
                END Limits.
                """);
        var args = List.of("--repository", temp.toString(), "--repository", EXAMPLE.toString(), "--validation-model", "Limits", "points.xtf");
        var missing = run(EXAMPLE, 5, args.toArray(String[]::new));
        assertTrue(missing.getAsJsonArray("unchecked").get(0).getAsString().contains("MISSING_RUNTIME_CONTEXT"));
        var bound = new java.util.ArrayList<>(args);
        bound.addAll(List.of("--parameter", "Limits.minimum=1", "--parameter", "Limits.label=a=b",
                "--parameter", "Limits.enabled=true"));
        assertViolation(run(EXAMPLE, 1, bound.toArray(String[]::new)), "Limit", "b");
        for (var invalid : List.of("Limits.minimum=101", "Limits.minimum=1.5", "Limits.minimum=x",
                "Limits.unknown=x", "Limits.label=abcdef", "Limits.enabled=1", "Limits.label", "Points.Survey=x")) {
            var bad = new java.util.ArrayList<>(args);
            bad.addAll(List.of("--parameter", invalid));
            assertEquals("options", run(EXAMPLE, 2, bad.toArray(String[]::new)).get("phase").getAsString());
        }
        bound.addAll(List.of("--parameter", "Limits.minimum=2"));
        assertEquals("options", run(EXAMPLE, 2, bound.toArray(String[]::new)).get("phase").getAsString());
    }

    private static void assertViolation(JsonObject result, String declaration, String tid) {
        assertEquals(1, result.get("violations").getAsInt(), result::toString);
        var error = result.getAsJsonArray("diagnostics").get(0).getAsJsonObject();
        assertEquals("MANDATORY_CONSTRAINT_FALSE", error.get("code").getAsString());
        assertEquals(tid, error.getAsJsonObject("location").get("tid").getAsString());
        assertEquals(declaration, error.getAsJsonObject("ruleLocation").get("declaration").getAsString());
    }

    static JsonObject run(Path cwd, int expected, String... args) {
        var output = new StringWriter();
        var errors = new StringWriter();
        var options = new java.util.ArrayList<>(List.of("--offline", "--json"));
        options.addAll(List.of(args));
        var exit = ValidatorCommand.run(options, cwd, new PrintWriter(output), new PrintWriter(errors), CancellationToken.none());
        assertEquals(expected, exit, () -> output + " " + errors);
        return JsonParser.parseString(output.toString()).getAsJsonObject();
    }
}
