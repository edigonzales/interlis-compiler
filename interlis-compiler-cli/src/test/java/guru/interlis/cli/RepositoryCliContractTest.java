package guru.interlis.cli;

import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import guru.interlis.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RepositoryCliContractTest {
    private static final byte[] INVALID_UTF8 = {(byte) 0xC3, 0x28};
    @TempDir Path directory;
    record Run(CliExecutionResult result,String output,String stderr) { }
    Run run(String... args) {
        var out=new ByteArrayOutputStream();var err=new ByteArrayOutputStream();
        var env=new CliEnvironment(directory,new ByteArrayInputStream(new byte[0]),new PrintStream(out),new PrintStream(err),Map.of());
        return new Run(new DefaultCompilerCli().run(List.of(args),env,CancellationToken.none()),
                out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
    static String model(String version) { return "INTERLIS 2.4; MODEL Dep AT \"https://example.org\" VERSION \""+version+"\"=DOMAIN P=TEXT;END Dep."; }
    static String entry(String version,String file) { return "<ModelMetadata><Name>Dep</Name><SchemaLanguage>ili2_4</SchemaLanguage><File>"+file+"</File><Version>"+version+"</Version></ModelMetadata>"; }
    Path repository(boolean ambiguous) throws Exception {
        Path repo=Files.createDirectory(directory.resolve("repo"));
        Files.writeString(repo.resolve("ilimodels.xml"),"<TRANSFER>"+entry("1","one.ili")+(ambiguous?entry("2","two.ili"):"")+"</TRANSFER>");
        Files.writeString(repo.resolve("one.ili"),model("1"));if(ambiguous)Files.writeString(repo.resolve("two.ili"),model("2"));return repo;
    }
    @Test void checkDiscoversNamedRootWritesLockAndReplaysOfflineAcrossCliInstances() throws Exception {
        Path repo=repository(false);String base=repo.toString();
        var online=run("check","--repository",base,"--root","Dep","--cache","cache","--write-lock","closure.lock.xml","--json");
        assertEquals(CliTermination.SUCCESS,online.result().termination(),online.result().output());assertTrue(online.output().contains("\"status\":\"ok\""));
        var lock=new ResolutionLockCodec().decode(Files.readString(directory.resolve("closure.lock.xml")));assertEquals("1",lock.models().get("Dep").getFirst().modelVersion());
        Files.delete(repo.resolve("ilimodels.xml"));Files.delete(repo.resolve("one.ili"));
        var offline=run("compile","--repository",base,"--root","Dep","--offline","--cache","cache","--read-lock","closure.lock.xml","--json");
        assertEquals(CliTermination.SUCCESS,offline.result().termination(),offline.result().output());
        Files.writeString(directory.resolve("cache").resolve(lock.models().get("Dep").getFirst().digest().value()),"corrupt");
        var corrupt=run("check","--repository",base,"--root","Dep","--offline","--cache","cache","--read-lock","closure.lock.xml","--json");
        assertEquals(CliTermination.OPERATIONAL_FAILURE,corrupt.result().termination());assertTrue(corrupt.output().contains("OFFLINE"));
    }
    @Test void checkDoesNotPickLatestAndExactModelAndIndexPinsAreEnforced() throws Exception {
        Path repo=repository(true);String base=repo.toUri().toString();
        var ambiguous=run("check","--repository",base,"--root","Dep","--json");
        assertEquals(CliTermination.SUCCESS,ambiguous.result().termination());assertTrue(ambiguous.output().contains("ILI-RES-0008"));
        String uri=repo.resolve("one.ili").toUri().toString(),sha=ContentDigest.sha256(Files.readAllBytes(repo.resolve("one.ili"))).value();
        var exact=run("check","--repository",base,"--root","Dep","--model-pin","Dep","1",uri,sha,"--json");
        assertEquals(0,exact.result().exitCode(),exact.result().output());
        String indexUri = base + "ilimodels.xml";
        String indexSha = ContentDigest.sha256(Files.readAllBytes(repo.resolve("ilimodels.xml"))).value();
        for (String language : List.of("en", "de")) {
            var verbose = run("check", "--repository", base, "--root", "Dep", "--model-pin", "Dep", "1", uri, sha,
                    "--source-pin", indexUri, indexSha, "--verbose", "--diagnostic-language", language);
            assertEquals(0, verbose.result().exitCode(), verbose.stderr());
            boolean german = language.equals("de");
            assertEquals(List.of("",
                    german ? "Info: Modellpin <Dep> (1)" : "Info: pin model <Dep> (1)",
                    (german ? "Info: Quellpin  <" : "Info: pin URI   <") + RepositorySearchStep.safeUri(indexUri) + ">"),
                    verbose.stderr().lines().skip(1).limit(3).toList(), verbose.stderr());
            assertFalse(verbose.stderr().contains(sha) || verbose.stderr().contains(indexSha), verbose.stderr());
        }
        var wrong=run("check","--repository",base,"--root","Dep","--model-pin","Dep","1",uri,"0".repeat(64),"--json");
        assertEquals(CliTermination.INPUT_UNRESOLVED,wrong.result().termination());assertTrue(wrong.output().contains("PIN_MISMATCH"));
        var index=run("check","--repository",base,"--root","Dep","--source-pin",base+"ilimodels.xml","0".repeat(64),"--json");
        assertEquals(CliTermination.INPUT_UNRESOLVED,index.result().termination());
    }
    @Test void lockOutputCannotOverwriteExplicitOrResolvedModelSourcesOrIndices() throws Exception {
        var repo=repository(false);String original=Files.readString(repo.resolve("one.ili"));
        var collision=run("check","--repository",repo.toString(),"--root","Dep","--write-lock",repo.resolve("one.ili").toString());
        assertEquals(CliTermination.USAGE_ERROR,collision.result().termination());assertEquals(original,Files.readString(repo.resolve("one.ili")));
        String index=Files.readString(repo.resolve("ilimodels.xml"));
        assertEquals(CliTermination.USAGE_ERROR,run("check","--repository",repo.toString(),"--root","Dep","--write-lock",repo.resolve("ilimodels.xml").toString()).result().termination());
        assertEquals(index,Files.readString(repo.resolve("ilimodels.xml")));
    }

    @Test void lockIoFailuresExplainTheOperationOnStderr() throws Exception {
        var repo = repository(false).toString();
        var read = run("check", "--repository", repo, "--root", "Dep", "--read-lock", "missing.lock");
        assertEquals(CliTermination.OPERATIONAL_FAILURE, read.result().termination());
        assertEquals(List.of("Error: Could not read resolution lock <missing.lock>."), read.stderr().lines().toList());
        assertEquals("", read.output());
        var write = run("check", "--repository", repo, "--root", "Dep", "--write-lock", "absent/closure.lock", "--verbose");
        assertEquals(CliTermination.OPERATIONAL_FAILURE, write.result().termination());
        assertTrue(write.stderr().contains("Error: Could not write resolution lock <absent/closure.lock>."), write.stderr());
        assertFalse(write.stderr().contains("Info: save lock"), write.stderr());
        assertTrue(write.result().artifacts().isEmpty());
    }
    @Test void listSearchesDistinctIndexesInTheSameDirectoryAndReplaysTheSelectedIndex() throws Exception {
        Files.writeString(directory.resolve("first.xml"), "<TRANSFER>" + entry("1", "one.ili") + "</TRANSFER>");
        Files.writeString(directory.resolve("second [index].xml"), "<TRANSFER>" + entry("2", "two.ili") + "</TRANSFER>");
        Files.writeString(directory.resolve("one.ili"), model("1"));
        Files.writeString(directory.resolve("two.ili"), model("2"));
        Files.writeString(directory.resolve("root.ili"),
                "INTERLIS 2.4; MODEL Root AT \"x\" VERSION \"1\" = IMPORTS Dep; END Root.");
        Files.writeString(directory.resolve("settings.properties"), "repository=absent\n");
        var result = run("check", "--config", "settings.properties", "--repositories", "first.xml;second [index].xml",
                "root.ili", "--model-pin", "Dep", "2", directory.resolve("two.ili").toUri().toString(),
                ContentDigest.sha256(Files.readAllBytes(directory.resolve("two.ili"))).value(),
                "--cache", "cache", "--write-lock", "closure.xml");
        assertEquals(CliTermination.SUCCESS, result.result().termination(), result.result().output());
        var lock = new ResolutionLockCodec().decode(Files.readString(directory.resolve("closure.xml")));
        assertEquals("2", lock.models().get("Dep").getFirst().modelVersion());
        var indexId = new guru.interlis.source.SourceId(directory.resolve("second [index].xml").toUri().toString());
        assertTrue(lock.indexes().containsKey(indexId));
        assertEquals(CliTermination.SUCCESS, run("check", "--repositories", "second [index].xml",
                "root.ili", "--cache", "cache", "--offline", "--read-lock", "closure.xml").result().termination());

        var mixed = run("check", "--repository", "second [index].xml", "--repositories", "first.xml", "--root", "Dep");
        assertEquals("2", mixed.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().modelVersion());
        assertEquals(CliTermination.USAGE_ERROR, run("check", "--repositories", "first.xml;;second [index].xml",
                "--root", "Dep").result().termination());
    }

    @Test void defaultLookupPrefersNeighboursThenUsesTheVerifiedHttpsCache() throws Exception {
        Files.writeString(directory.resolve("root.ili"),
                "INTERLIS 2.4; MODEL Root AT \"x\" VERSION \"1\" = IMPORTS Dep; END Root.");
        Path neighbour = directory.resolve("different-filename.ili");
        Files.writeString(neighbour, model("1"));
        Path cache = directory.resolve("cache");
        cache(cache, "https://models.interlis.ch/ilimodels.xml", "<TRANSFER>" + entry("2", "remote.ili") + "</TRANSFER>");
        cache(cache, "https://models.interlis.ch/remote.ili", model("2"));

        var local = run("check", "root.ili", "--offline", "--cache", "cache", "--write-lock", "local.xml", "--verbose");
        assertEquals(CliTermination.SUCCESS, local.result().termination(), local.result().output());
        assertTrue(local.result().repositorySteps().isEmpty());
        String scan = "Info: scan      <" + directory.toAbsolutePath().normalize() + ">";
        var localLogs = local.stderr().lines().toList();
        assertEquals(List.of("", scan, "Info: save lock <local.xml>", ""),
                localLogs.subList(1, localLogs.size() - 1), local.stderr());
        assertFalse(local.stderr().contains("Info: pin URI"), local.stderr());
        assertTrue(local.result().diagnostics().isEmpty());
        assertFalse(Files.readString(directory.resolve("local.xml")).contains("ILI-RES-0015"));
        assertEquals(neighbour.toUri().toString(),
                local.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().source().value());
        assertEquals(CliTermination.SUCCESS, run("check", "root.ili", "--offline", "--no-cache",
                "--read-lock", "local.xml").result().termination());

        Path nested = Files.createDirectory(directory.resolve("nested"));
        Files.move(neighbour, nested.resolve(neighbour.getFileName()));
        var remote = run("check", "root.ili", "--offline", "--cache", "cache", "--verbose");
        assertEquals(CliTermination.SUCCESS, remote.result().termination(), remote.result().output());
        assertEquals("https://models.interlis.ch/remote.ili",
                remote.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().source().value());
        assertEquals("https://models.interlis.ch/", remote.result().repositorySteps().getFirst().repository().toString());
        var remoteLogs = remote.stderr().lines().toList();
        assertEquals(List.of("", scan, "", "Info: lookup    <Dep> in <https://models.interlis.ch/>"),
                remoteLogs.subList(1, 5), remote.stderr());
        assertTrue(remote.stderr().contains("Info: selected  <Dep> (2) from <https://models.interlis.ch/remote.ili>"));
        var explicit = run("check", "root.ili", "--repository", repository(false).toString(), "--verbose");
        assertEquals(0, explicit.result().exitCode(), explicit.stderr());
        assertFalse(explicit.stderr().contains("Info: scan "), explicit.stderr());
        var complete = run("check", "root.ili", "nested/different-filename.ili", "--verbose");
        assertEquals(0, complete.result().exitCode(), complete.stderr());
        assertEquals(2, complete.stderr().lines().count());
        assertFalse(complete.stderr().contains("ILI-RES-"));
        var json = run("check", "root.ili", "--offline", "--cache", "cache", "--json", "--verbose");
        assertEquals(0, json.result().exitCode(), json.output());
        assertTrue(json.stderr().isEmpty());
        assertFalse(json.output().contains("ILI-RES-0015"));
    }

    @Test void invalidUtf8NeighbourDoesNotPreventLocalOrRepositoryResolution() throws Exception {
        writeRootImportingDep();
        Path invalid = Files.write(directory.resolve("a-invalid.ili"), INVALID_UTF8);
        Path neighbour = Files.writeString(directory.resolve("z-local-dependency.ili"), model("1"));

        var local = run("check", "root.ili", "--offline", "--no-cache", "--warnings", "reject",
                "--write-lock", "local.xml", "--verbose");
        assertEquals(CliTermination.SUCCESS, local.result().termination(), local.stderr());
        assertTrue(local.result().diagnostics().isEmpty());
        assertTrue(local.stderr().lines().anyMatch("Info: skipping  <a-invalid.ili> (invalid UTF-8)"::equals), local.stderr());
        assertFalse(local.stderr().lines().anyMatch(line -> line.startsWith("Error: ")), local.stderr());
        var localLock = local.result().resolutionLock().orElseThrow();
        assertEquals(neighbour.toUri().toString(), localLock.models().get("Dep").getFirst().source().value());
        String savedLock = Files.readString(directory.resolve("local.xml"));
        assertFalse(savedLock.contains(invalid.getFileName().toString()), savedLock);
        var quiet = run("check", "root.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.SUCCESS, quiet.result().termination(), quiet.stderr());
        assertTrue(quiet.stderr().isEmpty(), quiet.stderr());
        assertTrue(quiet.output().isEmpty(), quiet.output());

        Files.delete(neighbour);
        Path cache = directory.resolve("cache");
        cache(cache, "https://models.interlis.ch/ilimodels.xml", "<TRANSFER>" + entry("2", "remote.ili") + "</TRANSFER>");
        cache(cache, "https://models.interlis.ch/remote.ili", model("2"));
        var remote = run("check", "root.ili", "--offline", "--cache", "cache", "--json", "--verbose");
        assertEquals(CliTermination.SUCCESS, remote.result().termination(), remote.output());
        assertTrue(remote.stderr().isEmpty(), remote.stderr());
        var payload = JsonParser.parseString(remote.output()).getAsJsonObject();
        assertEquals("ok", payload.get("status").getAsString());
        assertTrue(payload.getAsJsonArray("diagnostics").isEmpty(), remote.output());
        assertEquals("https://models.interlis.ch/remote.ili",
                remote.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().source().value());
    }

    @Test void verboseLookupSeparatesLocalScanFromAllRepositoriesAndKeepsCachePath() throws Exception {
        writeRootImportingDep();
        Files.write(directory.resolve("broken.ili"), INVALID_UTF8);
        Path cache = directory.resolve("cache");
        String primary = "https://models.interlis.ch/";
        String secondary = "https://example.org/";
        String leaf = model("1").replace("Dep", "Leaf");
        String remote = model("2").replace("DOMAIN P", "IMPORTS Leaf; DOMAIN P");
        cache(cache, primary + "ilimodels.xml", "<TRANSFER>" + entry("1", "leaf.ili").replace("Dep", "Leaf") + "</TRANSFER>");
        cache(cache, primary + "leaf.ili", leaf);
        cache(cache, primary + "ilisite.xml", """
                <TRANSFER><IliSite09.SiteMetadata.Site><subsidiarySite>
                <RepositoryLocation_><value>https://example.org/</value></RepositoryLocation_>
                </subsidiarySite></IliSite09.SiteMetadata.Site></TRANSFER>
                """);
        cache(cache, secondary + "ilimodels.xml", "<TRANSFER>" + entry("2", "remote.ili") + "</TRANSFER>");
        cache(cache, secondary + "remote.ili", remote);
        Path file = cache.resolve(ContentDigest.sha256(remote.getBytes(StandardCharsets.UTF_8)).value());
        Path leafFile = cache.resolve(ContentDigest.sha256(leaf.getBytes(StandardCharsets.UTF_8)).value());

        var run = run("check", "root.ili", "--offline", "--cache", "cache", "--verbose");
        assertEquals(CliTermination.SUCCESS, run.result().termination(), run.stderr());
        var lines = run.stderr().lines().toList();
        assertEquals(List.of("",
                "Info: scan      <" + directory + ">",
                "Info: skipping  <broken.ili> (invalid UTF-8)", "",
                "Info: lookup    <Dep> in <" + primary + ">",
                "Info: lookup    <Dep> in <" + secondary + ">",
                "Info: selected  <Dep> (2) from <" + secondary + "remote.ili>",
                "Info: cache hit <" + file + ">",
                "Info: lookup    <Leaf> in <" + primary + ">",
                "Info: selected  <Leaf> (1) from <" + primary + "leaf.ili>",
                "Info: cache hit <" + leafFile + ">", ""),
                lines.subList(1, lines.size() - 1), run.stderr());
    }

    @Test void skippedNeighboursInDifferentDirectoriesKeepTheirFullPaths() throws Exception {
        writeRootImportingDep();
        Path other = Files.createDirectory(directory.resolve("other"));
        Files.writeString(other.resolve("second.ili"), "INTERLIS 2.4; MODEL Second AT \"x\" VERSION \"1\" = END Second.");
        Files.writeString(other.resolve("dep.ili"), model("1"));
        Path first = Files.write(directory.resolve("broken.ili"), INVALID_UTF8);
        Path second = Files.write(other.resolve("broken.ili"), INVALID_UTF8);

        var run = run("check", "root.ili", "other/second.ili", "--offline", "--no-cache", "--verbose",
                "--diagnostic-language", "de", "--write-lock", "local.xml");
        assertEquals(CliTermination.SUCCESS, run.result().termination(), run.stderr());
        var lines = run.stderr().lines().toList();
        assertEquals(List.of("",
                "Info: scanne    <" + directory + ">",
                "Info: scanne    <" + other + ">",
                "Info: übergehe  <" + first + "> (ungültiges UTF-8)",
                "Info: übergehe  <" + second + "> (ungültiges UTF-8)",
                "Info: erstellt  <local.xml> (Lock)", ""),
                lines.subList(1, lines.size() - 1), run.stderr());
    }

    @Test void unneededNeighboursDoNotSpendTheCompilationDiagnosticBudget() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("dep.ili"), model("1").replace("DOMAIN P", "IMPORTS Leaf; DOMAIN P"));
        Files.writeString(directory.resolve("leaf-and-sibling.ili"), """
                INTERLIS 2.4;
                /* MODEL Dep AT "x" VERSION "1" = */
                MODEL Sibling AT "x" VERSION "1" = END Sibling.
                MODEL Leaf AT "x" VERSION "1" = END Leaf.
                """);
        var isolated = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "isolated.xml");
        assertEquals(CliTermination.SUCCESS, isolated.result().termination(), isolated.stderr());
        Files.writeString(directory.resolve("trailing-text.ili"), """
                INTERLIS 2.4;
                unexpected
                MODEL Dep AT "x" VERSION "1" = END Dep.
                """);

        var neighbour = new StringBuilder("""
                INTERLIS 2.4;
                MODEL Unrelated AT "x" VERSION "1" =
                  TOPIC T = CLASS C =
                """);
        for (int i = 0; i < 1_100; i++) neighbour.append("field").append(i).append(" : Unknown;\n");
        Files.writeString(directory.resolve("unrelated.ili"), neighbour.append("END C; END T; END Unrelated."));

        var withNeighbours = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "full.xml");
        assertEquals(CliTermination.SUCCESS, withNeighbours.result().termination(), withNeighbours.stderr());
        assertEquals(isolated.result().diagnostics(), withNeighbours.result().diagnostics());
        assertEquals(Files.readString(directory.resolve("isolated.xml")), Files.readString(directory.resolve("full.xml")));
        assertEquals(Set.of("Dep", "Leaf"), withNeighbours.result().resolutionLock().orElseThrow().models().keySet());
    }

    @Test void unneededNeighboursDoNotSpendTheCompilationTokenBudget() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("dep.ili"), model("1"));
        Files.writeString(directory.resolve("not-a-model.ili"), "INTERLIS 2.4;\n" + " ;".repeat(500_000));

        var checked = run("check", "root.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.SUCCESS, checked.result().termination(), checked.stderr());
        assertTrue(checked.result().diagnostics().isEmpty());
    }

    @Test void aDownloadedModelCanImportALocalCandidate() throws Exception {
        writeRootImportingDep();
        Path local = Files.writeString(directory.resolve("local.ili"), """
                INTERLIS 2.4;
                TYPE MODEL Local (en) AT "https://example.org" VERSION "MODEL Dep VERSION \\"ignored\\"" =
                END Local.
                """);
        var cache = directory.resolve("cache");
        cache(cache, "https://models.interlis.ch/ilimodels.xml",
                "<TRANSFER>" + entry("1", "dep.ili") + "</TRANSFER>");
        cache(cache, "https://models.interlis.ch/dep.ili", model("1").replace("DOMAIN P", "IMPORTS Local; DOMAIN P"));

        var check = run("check", "root.ili", "--offline", "--cache", "cache", "--write-lock", "closure.xml");
        assertEquals(CliTermination.SUCCESS, check.result().termination(), check.stderr());
        var lock = check.result().resolutionLock().orElseThrow();
        assertEquals(Set.of("Dep", "Local"), lock.models().keySet());
        assertEquals(local.toUri().toString(), lock.models().get("Local").getFirst().source().value());
        assertEquals(CliTermination.SUCCESS, run("check", "root.ili", "--offline", "--cache", "cache",
                "--read-lock", "closure.xml").result().termination());
    }

    @Test void aLocalCandidateCanConflictWithAnAlreadyLoadedModel() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("explicit.ili"), model("1"));
        Path candidate = Files.writeString(directory.resolve("candidate.ili"), model("2"));
        var complete = run("check", "root.ili", "explicit.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.SUCCESS, complete.result().termination(), complete.stderr());

        Files.writeString(directory.resolve("root.ili"), Files.readString(directory.resolve("root.ili"))
                .replace("IMPORTS Dep;", "IMPORTS Dep, Other;"));
        Files.writeString(directory.resolve("other.ili"), model("1").replace(" Dep", " Other"));

        var check = run("check", "root.ili", "explicit.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.INPUT_UNRESOLVED, check.result().termination(), check.stderr());
        assertTrue(check.stderr().contains("The model 'Dep' is ambiguous"), check.stderr());
        assertTrue(check.result().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0002")));

        var pinned = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "pinned.xml",
                "--model-pin", "Dep", "2", candidate.toUri().toString(),
                ContentDigest.sha256(Files.readAllBytes(candidate)).value());
        assertEquals(CliTermination.SUCCESS, pinned.result().termination(), pinned.stderr());
        assertEquals(candidate.toUri().toString(),
                pinned.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().source().value());
        var replay = run("check", "root.ili", "--offline", "--no-cache", "--read-lock", "pinned.xml");
        assertEquals(CliTermination.SUCCESS, replay.result().termination(), replay.stderr());
    }

    @Test void onlySelectedCandidatesSpendTheSourceLengthBudget() throws Exception {
        writeRootImportingDep();
        Path large = Files.writeString(directory.resolve("large.ili"),
                model("1").replace(" Dep", " Large") + "\n!!" + "x".repeat(2_097_152));
        Path small = Files.writeString(directory.resolve("dep.ili"), model("1"));
        var complete = run("check", "root.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.SUCCESS, complete.result().termination(), complete.stderr());

        Files.delete(small);
        Files.writeString(large, Files.readString(large).replace(" Large", " Dep"));
        var bounded = run("check", "root.ili", "--offline", "--no-cache");
        assertEquals(CliTermination.CANCELLED, bounded.result().termination(), bounded.stderr());
        assertTrue(bounded.result().output().contains("RESOURCE_LIMIT"), bounded.result().output());
    }

    @Test void selectedLocalSyntaxErrorsStillReachTheCompilerGate() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("dep.ili"), model("1").replace("DOMAIN P=TEXT;", "DOMAIN P=;"));
        var check = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "invalid.xml");
        assertEquals(CliTermination.SOURCE_REJECTED, check.result().termination(), check.stderr());
        assertTrue(check.stderr().contains("dep.ili:1:"), check.stderr());
        assertEquals(List.of("ILI-SYN-0002"), check.result().diagnostics().stream().map(d -> d.code().value()).toList());
        assertFalse(Files.exists(directory.resolve("invalid.xml")));
    }

    @Test void lockOutputCannotOverwriteAnUnselectedNeighbour() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("dep.ili"), model("1"));
        var unrelatedText = model("1").replace(" Dep", " Unrelated");
        var unrelated = Files.writeString(directory.resolve("unrelated.ili"), unrelatedText);

        var check = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "unrelated.ili");
        assertEquals(CliTermination.USAGE_ERROR, check.result().termination(), check.stderr());
        assertEquals(unrelatedText, Files.readString(unrelated));
    }

    @Test void recoverableExplicitRootStillResolvesItsLocalImport() throws Exception {
        writeRootImportingDep();
        Path root = directory.resolve("root.ili");
        Files.writeString(root, Files.readString(root).replace("END Root.", "DOMAIN D=; END Root."));
        Files.writeString(directory.resolve("dep.ili"), model("1"));
        var implicit = run("check", "root.ili", "--offline", "--no-cache");
        var explicit = run("check", "root.ili", "dep.ili", "--offline", "--no-cache");

        assertEquals(CliTermination.SOURCE_REJECTED, implicit.result().termination(), implicit.stderr());
        assertEquals(explicit.result().diagnostics(), implicit.result().diagnostics());
        assertTrue(implicit.stderr().contains("root.ili:1:"), implicit.stderr());
        assertEquals(List.of("ILI-SYN-0002"), implicit.result().diagnostics().stream().map(d -> d.code().value()).toList());
        assertFalse(implicit.result().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0001")));
    }

    @Test void localTranslationSelectsTheExactOriginalVersion() throws Exception {
        writeRootImportingDep();
        Files.writeString(directory.resolve("dep-fr.ili"), """
                INTERLIS 2.4;
                MODEL Dep (fr) AT "x" VERSION "1" TRANSLATION OF Original ["2"] =
                END Dep.
                """);
        Path original = Files.writeString(directory.resolve("original-new.ili"), """
                INTERLIS 2.4;
                MODEL Original (de) AT "x" VERSION "2" =
                END Original.
                """);
        Files.writeString(directory.resolve("original-old.ili"), Files.readString(original).replace("VERSION \"2\"", "VERSION \"1\""));

        var check = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "closure.xml");
        assertEquals(CliTermination.SUCCESS, check.result().termination(), check.stderr());
        var originalPin = check.result().resolutionLock().orElseThrow().models().get("Original").getFirst();
        assertEquals("2", originalPin.modelVersion());
        assertEquals(original.toUri().toString(), originalPin.source().value());
    }

    @Test void missingImportRemainsUnresolvedAfterSkippingInvalidUtf8() throws Exception {
        writeRootImportingDep();
        Files.write(directory.resolve("Dep.ili"), INVALID_UTF8);
        cache(directory.resolve("cache"), "https://models.interlis.ch/ilimodels.xml", "<TRANSFER>"
                + entry("1", "other.ili").replace("<Name>Dep</Name>", "<Name>Other</Name>") + "</TRANSFER>");

        var missing = run("check", "root.ili", "--offline", "--cache", "cache");
        assertEquals(CliTermination.INPUT_UNRESOLVED, missing.result().termination(), missing.stderr());
        assertEquals(1, missing.result().exitCode());
        assertTrue(missing.stderr().lines().anyMatch(line -> line.startsWith("Error: ")
                && line.contains("Dep") && line.contains("could not be found")), missing.stderr());
        var codes = missing.result().diagnostics().stream().map(d -> d.code().value()).toList();
        assertTrue(codes.contains("ILI-RES-0001"), missing.stderr());
        assertFalse(codes.contains("ILI-RES-0003"), missing.stderr());
    }

    @Test void explicitlyPinnedNeighboursWithInvalidUtf8StillFail() throws Exception {
        writeRootImportingDep();
        Path dependency = Files.write(directory.resolve("Dep.ili"), INVALID_UTF8);
        String alternateUri = "file:" + dependency.toUri().getRawPath();
        String digest = ContentDigest.sha256(INVALID_UTF8).value();
        assertInvalidUtf8Load(run("check", "root.ili", "--offline", "--no-cache",
                "--source-pin", alternateUri, digest), dependency);
        assertInvalidUtf8Load(run("check", "root.ili", "--offline", "--no-cache",
                "--model-pin", "Dep", "1", dependency.toUri().toString(), digest), dependency);
    }

    @Test void lockedNeighbourWithInvalidUtf8StillFailsDuringReplay() throws Exception {
        writeRootImportingDep();
        Path dependency = Files.writeString(directory.resolve("Dep.ili"), model("1"));
        var initial = run("check", "root.ili", "--offline", "--no-cache", "--write-lock", "closure.xml");
        assertEquals(CliTermination.SUCCESS, initial.result().termination(), initial.stderr());
        assertEquals(dependency.toUri().toString(),
                initial.result().resolutionLock().orElseThrow().models().get("Dep").getFirst().source().value());

        Files.write(dependency, INVALID_UTF8);
        assertInvalidUtf8Load(run("check", "root.ili", "--offline", "--no-cache", "--read-lock", "closure.xml"),
                dependency);
    }

    private void writeRootImportingDep() throws IOException {
        Files.writeString(directory.resolve("root.ili"),
                "INTERLIS 2.4; MODEL Root AT \"x\" VERSION \"1\" = IMPORTS Dep; END Root.");
    }

    private static void assertInvalidUtf8Load(Run failed, Path source) {
        assertEquals(CliTermination.OPERATIONAL_FAILURE, failed.result().termination(), failed.stderr());
        assertEquals(1, failed.result().exitCode());
        assertTrue(failed.stderr().lines().anyMatch(line -> line.startsWith("Error: ")
                && line.contains(source.getFileName().toString()) && line.contains("invalid UTF-8")), failed.stderr());
        assertTrue(failed.result().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0003")));
    }

    static void cache(Path root, String uri, String content) throws IOException {
        var bytes = content.getBytes(StandardCharsets.UTF_8);
        var digest = ContentDigest.sha256(bytes);
        var source = new guru.interlis.source.SourceId(uri);
        new DirectoryContentStore(root).put(new VerifiedContent(source, digest, bytes));
        var url = java.net.URI.create(uri);
        String key = url.getScheme() + "/" + url.getHost() + url.getRawPath();
        var directory = Files.createDirectories(root.resolve("by-url").resolve(key));
        Files.writeString(directory.resolve(".current.xml"), """
                <interlis-cache version="3" source-key="%s" sha256="%s" downloaded-at="2026-01-01T00:00:00Z"/>
                """.formatted(key, digest.value()));
    }

    @Test void malformedRepositoryOptionsAndLockAreUsageErrors() throws Exception {
        assertEquals(CliTermination.USAGE_ERROR,run("check","--model-pin","Dep").result().termination());
        assertEquals(CliTermination.OPERATIONAL_FAILURE,
                run("check","--offline","--no-cache","--root","Dep").result().termination());
        assertEquals(CliTermination.USAGE_ERROR,run("format","--repository",directory.toString()).result().termination());
        var repo=repository(false);Files.writeString(directory.resolve("invalid.xml"),"<invalid/>");
        assertEquals(CliTermination.USAGE_ERROR,run("check","--repository",repo.toString(),"--root","Dep","--read-lock","invalid.xml").result().termination());
    }
}
