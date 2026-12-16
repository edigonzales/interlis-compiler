package guru.interlis.packaging;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;

final class GuiImageChecks {
    private static final String MODULE = "guru.interlis.compiler.gui";
    private static final String ENTRY = MODULE + "/guru.interlis.gui.GuiMain";
    private static final String APP_NAME = "INTERLIS Compiler";
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
    private static final Path JDK = Path.of(System.getProperty("java.home"));

    @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path output;

    @Test
    @Tag("gui-shell")
    void modularAndLinkedGuiOpenRealWindows() throws Exception {
        checkShell(JDK, "module-path", List.of("--module-path", System.getProperty("gui.libs")));
        checkShell(Path.of(System.getProperty("gui.runtime")), "linked-image", List.of());
    }

    @Test
    @Tag("gui-image")
    void linkedGuiRetainsFlatLafResources() throws Exception {
        var image = Path.of(System.getProperty("gui.runtime"));
        process(output, "modules", List.of(tool(image, "java"), "--list-modules"));
        if (!Files.readString(output.resolve("modules.stdout")).contains(MODULE)) {
            throw new IllegalStateException("Linked GUI module missing");
        }
        process(output, "resources", List.of(tool(JDK, "jimage"), "list", image.resolve("lib/modules").toString()));
        var resources = Files.readString(output.resolve("resources.stdout"));
        var libraries = Path.of(System.getProperty("gui.libs"));
        var flatlafLocation = java.lang.module.ModuleFinder.of(libraries).find("com.formdev.flatlaf")
                .orElseThrow().location().orElseThrow();
        try (var flatlaf = new JarFile(Path.of(flatlafLocation).toFile())) {
            var natives = flatlaf.stream().map(java.util.zip.ZipEntry::getName)
                    .filter(name -> name.startsWith("com/formdev/flatlaf/natives/") && !name.endsWith("/")).toList();
            String nativeLibrary = MAC ? "libflatlaf-macos-arm64.dylib"
                    : WINDOWS ? "flatlaf-windows-x86_64.dll" : "libflatlaf-linux-x86_64.so";
            if (!natives.contains("com/formdev/flatlaf/natives/" + nativeLibrary)
                    || !resources.contains("com/formdev/flatlaf/FlatLightLaf.properties")
                    || !natives.stream().allMatch(resources::contains)) {
                throw new IllegalStateException("FlatLaf resources are incomplete in the linked image");
            }
        }
    }

    @Test
    @Tag("gui-bindist")
    void bindistStartsFromExtractedModulesWithAnExternalJdk() throws Exception {
        Path outside = unpack("gui.bindist.zip");
        Path gui = outside.resolve("gui");
        checkLicenses(outside);
        if (!Files.isRegularFile(gui.resolve("bin/interlis-compiler-gui.bat"))
                || !Files.isRegularFile(gui.resolve("bin/interlis-compiler-gui"))) {
            throw new IllegalStateException("Missing GUI launchers");
        }
        var script = DistributionChecks.launcher(gui, "interlis-compiler-gui");
        DistributionChecks.run(outside, List.of(script.toString()), Map.of("JAVA_OPTS", "--dry-run"),
                Duration.ofSeconds(30)).requireExit(0);
        checkShell(JDK, "bindist", List.of("--module-path", gui.resolve("lib").toString()));
    }

    private Path unpack(String property) throws Exception {
        Path outside = Files.createDirectory(output.resolve("INTERLIS GUI Smoke")).toRealPath();
        if (outside.startsWith(Path.of(System.getProperty("repo.root")).toRealPath())) {
            throw new IllegalStateException("The packaged smoke needs a temporary directory outside the checkout");
        }
        DistributionChecks.extractArchive(Path.of(System.getProperty(property)), outside);
        return outside;
    }

    private static void checkLicenses(Path root) throws Exception {
        Path licenses;
        try (var paths = Files.walk(root)) {
            licenses = paths.filter(p -> p.endsWith("Licenses")).findFirst().orElseThrow();
        }
        for (var name : List.of("INTERLIS.txt", "ANTLR.txt", "ANTLR-NOTICE.txt", "FlatLaf.txt", "UNICODE-LICENSE.txt")) {
            if (Files.size(licenses.resolve(name)) == 0) throw new IllegalStateException("Empty license: " + name);
        }
        if (!Files.readString(licenses.resolve("JetBrainsMono-OFL.txt")).contains("SIL OPEN FONT LICENSE")) {
            throw new IllegalStateException("Missing font licence");
        }
    }

    @Test
    @Tag("gui-app")
    void extractedAppRetainsTheEmbeddedImageAndOpensRealWindows() throws Exception {
        Path outside = unpack("gui.app.zip");
        Path app = outside.resolve(MAC ? APP_NAME + ".app" : APP_NAME);
        Path image = Path.of(System.getProperty("gui.runtime"));
        Path launcher = app.resolve(MAC ? "Contents/MacOS/" + APP_NAME
                : WINDOWS ? APP_NAME + ".exe" : "bin/" + APP_NAME);
        Path javaHome = app.resolve(MAC ? "Contents/runtime/Contents/Home" : WINDOWS ? "runtime" : "lib/runtime").toRealPath();
        Path configuration = app.resolve(MAC ? "Contents/app" : WINDOWS ? "app" : "lib/app").resolve(APP_NAME + ".cfg");
        checkLicenses(app);
        Path iconSource = Path.of(System.getProperty("repo.root"), "interlis-compiler-gui/src/main/icons");
        if (MAC && Files.mismatch(iconSource.resolve("interlis-compiler.icns"),
                app.resolve("Contents/Resources/" + APP_NAME + ".icns")) != -1) {
            throw new IllegalStateException("Unexpected macOS bundle icon");
        }
        if (!MAC && !WINDOWS && Files.mismatch(iconSource.resolve("interlis-compiler.png"),
                app.resolve("lib/" + APP_NAME + ".png")) != -1) {
            throw new IllegalStateException("Unexpected Linux application icon");
        }
        process(output, "modules", List.of(tool(image, "java"), "--list-modules"));
        process(output, "bundled-modules", List.of(tool(javaHome, "java"), "--list-modules"));
        Path original = Path.of(System.getProperty("gui.app")).resolve(outside.relativize(launcher));
        if (!Files.isRegularFile(javaHome.resolve("legal/java.base/LICENSE"))
                || Files.mismatch(original, launcher) != -1
                || Files.mismatch(image.resolve("lib/modules"), javaHome.resolve("lib/modules")) != -1
                || Files.mismatch(output.resolve("modules.stdout"), output.resolve("bundled-modules.stdout")) != -1) {
            throw new IllegalStateException("The app does not contain the expected launcher and runtime");
        }
        if (MAC) {
            process(output, "mac-launcher", List.of("/usr/bin/file", launcher.toString()));
            process(output, "mac-signature", List.of("/usr/bin/codesign", "--verify", "--deep", "--strict", app.toString()));
            if (!Files.readString(output.resolve("mac-launcher.stdout")).strip().endsWith(": Mach-O 64-bit executable arm64")) {
                throw new IllegalStateException("Missing ARM64 launcher");
            }
            checkNativeWindow(output, JDK, outside, launcher, javaHome);
        }

        // Only the extracted test copy gets the interaction driver. Keep the native launcher and image intact.
        String production = Files.readString(configuration).replace("\r\n", "\n");
        String entry = "app.mainmodule=" + ENTRY + "\n";
        if (!production.contains(entry) || !production.contains("java-options=--enable-native-access=com.formdev.flatlaf")) {
            throw new IllegalStateException("Missing GUI entry point or FlatLaf native access");
        }
        String driver = production.replace(entry, "app.mainmodule=" + MODULE + "/guru.interlis.gui.GuiPackagedProbe\n")
                + "\njava-options=--patch-module=" + MODULE + "=" + System.getProperty("gui.test.classes") + "\n"
                + "java-options=-Dinterlis.smoke.directory=" + outside + "\n"
                + "java-options=-Dinterlis.smoke.home=" + javaHome + "\n"
                + "java-options=-Dinterlis.gui.settingsDir=" + outside.resolve("Test Settings") + "\n";
        Files.writeString(configuration, driver);
        String path = WINDOWS ? Path.of(System.getenv("SystemRoot"), "System32").toString() : "/usr/bin:/bin";
        process(output, "interactive-packaged", outside, List.of(launcher.toString()), Map.of("PATH", path));
        // The Windows GUI launcher has no console.
        String report = Files.readString(outside.resolve("about.txt"));
        process(output, "revision", Path.of(System.getProperty("repo.root")),
                List.of("git", "rev-parse", "--verify", "HEAD"), Map.of());
        String revision = Files.readString(output.resolve("revision.stdout")).strip();
        if (report.lines().noneMatch(line -> line.equals("Git SHA " + revision))) {
            throw new IllegalStateException("The About dialog does not identify the built commit");
        }
        for (String area : List.of("check", "success")) {
            Files.copy(outside.resolve(area + ".png"), output.resolve("packaged-" + area + ".png"));
        }
    }

    private static void checkNativeWindow(Path run, Path jdk, Path outside, Path launcher, Path javaHome)
            throws Exception {
        var command = List.of(launcher.toString());
        var builder = processBuilder(run, "native-app", outside, command, Map.of("PATH", "/usr/bin:/bin",
                "JAVA_TOOL_OPTIONS", "-Dinterlis.gui.settingsDir=\"" + outside.resolve("Launch Settings") + "\" -Xlog:library=info"));
        var child = builder.start();
        boolean finished = false;
        try {
            Path properties = outside.resolve("vm-properties.txt");
            var attach = new ProcessBuilder(tool(jdk, "jcmd"), Long.toString(child.pid()), "VM.system_properties")
                    .directory(outside.toFile()).redirectOutput(properties.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!attach.waitFor(20, TimeUnit.SECONDS)) {
                attach.destroyForcibly().waitFor();
                throw new IllegalStateException("Could not read the app's embedded runtime properties");
            }
            List<String> observed = Files.readAllLines(properties).stream().filter(line -> line.startsWith("java.home=")
                    || line.startsWith("os.arch=") || line.startsWith("user.dir=")).toList();
            Files.delete(properties);
            Files.write(run.resolve("native-app-runtime.txt"), observed);
            if (attach.exitValue() != 0 || !observed.contains("java.home=" + javaHome)
                    || !observed.contains("os.arch=aarch64") || !observed.contains("user.dir=" + outside)) {
                throw new IllegalStateException("Native app did not use the expected embedded runtime and working directory: " + observed);
            }
            process(run, "native-window", outside, List.of(System.getProperty("gui.window.probe"),
                    Long.toString(child.pid()), MODULE), Map.of());
            finished = child.waitFor(15, TimeUnit.SECONDS);
        } finally {
            if (child.isAlive()) {
                child.destroyForcibly().waitFor();
            }
        }
        if (!finished || child.exitValue() != 0 || !Files.readString(run.resolve("native-app.stdout")).lines()
                .anyMatch(line -> line.contains("Loaded library") && line.contains("libflatlaf-macos-arm64"))) {
            throw new IllegalStateException("Native app did not load the ARM64 FlatLaf library and quit normally");
        }
    }

    private void checkShell(Path home, String variant, List<String> modulePath) throws Exception {
        Path screenshot = output.resolve(variant + ".png");
        var args = new ArrayList<>(List.of(tool(home, "java"), "--enable-native-access=com.formdev.flatlaf",
                "-Djava.awt.headless=false", "-Dinterlis.gui.settingsDir=" + output.resolve("settings-" + variant),
                "-Xlog:library=info", "--patch-module", MODULE + "=" + System.getProperty("gui.test.classes")));
        args.addAll(modulePath);
        args.addAll(List.of("--module", MODULE + "/guru.interlis.gui.GuiShellProbe", screenshot.toString()));
        process(output, variant, args);
        String stdout = Files.readString(output.resolve(variant + ".stdout"));
        if (!stdout.contains("GUI_SHELL_PASS") || !Files.isRegularFile(screenshot)) {
            throw new IllegalStateException("Missing shell assertions or screenshot: " + variant);
        }
        if (MAC && System.getProperty("os.arch").equals("aarch64")
                && !stdout.lines().anyMatch(line -> line.contains("Loaded library") && line.contains("flatlaf"))) {
            throw new IllegalStateException("FlatLaf native load is missing: " + variant);
        }
    }

    private static String tool(Path jdk, String name) {
        return jdk.resolve("bin").resolve(System.getProperty("os.name").startsWith("Windows") ? name + ".exe" : name).toString();
    }

    private static void process(Path run, String role, List<String> command) throws Exception {
        process(run, role, run, command, Map.of());
    }

    private static ProcessBuilder processBuilder(Path run, String role, Path cwd, List<String> command,
                                                  Map<String, String> environment) {
        var builder = new ProcessBuilder(command).directory(cwd.toFile())
                .redirectOutput(run.resolve(role + ".stdout").toFile())
                .redirectError(run.resolve(role + ".stderr").toFile());
        for (String key : List.of("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH", "JAVA_HOME")) {
            builder.environment().remove(key);
        }
        builder.environment().putAll(environment);
        return builder;
    }

    private static void process(Path run, String role, Path cwd, List<String> command,
                                Map<String, String> environment) throws Exception {
        var child = processBuilder(run, role, cwd, command, environment).start();
        boolean finished = child.waitFor(90, TimeUnit.SECONDS);
        if (!finished) {
            child.descendants().forEach(ProcessHandle::destroyForcibly);
            child.destroyForcibly().waitFor();
        }
        if (!finished || child.exitValue() != 0) {
            throw new IllegalStateException(role + (finished ? " exited " + child.exitValue() : " timed out")
                    + ": " + Files.readString(run.resolve(role + ".stderr")) + "\nSee " + run);
        }
    }

}
