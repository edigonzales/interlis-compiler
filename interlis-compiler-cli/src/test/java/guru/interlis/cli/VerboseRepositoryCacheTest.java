package guru.interlis.cli;

import com.google.gson.JsonParser;
import guru.interlis.compiler.CompilerServices;
import guru.interlis.execution.*;
import guru.interlis.repository.*;
import guru.interlis.source.SourceId;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class VerboseRepositoryCacheTest {
    @TempDir Path directory;
    final DefaultRepositoryCacheTest fixture=new DefaultRepositoryCacheTest();
    @BeforeEach void setup() {fixture.directory=directory;}
    @AfterEach void stop() {fixture.stop();}
    long downloads(String text) {return text.lines().filter(s -> s.startsWith("Info: download  ")).count();}
    @Test void warmModelHitsNameOnlyTheFileActuallyRead() throws Exception {
        String base=fixture.repository();fixture.success(fixture.run("check","Projekt.ili","--repository",base));
        for(String command:List.of("check","compile","analyze","diagram")) {
            var compact=fixture.run(command,"Projekt.ili","--repository",base);fixture.success(compact);assertEquals("",compact.err());
            fixture.events.clear();var verbose=fixture.run(command,"Projekt.ili","--repository",base,"--verbose","--warnings","reject");fixture.success(verbose);
            assertTrue(verbose.err().contains("Info: selected  <Basis> (1) from <" + base + "Basis.ili>"), verbose.err());
            Path file = fixture.modelCacheFile(verbose);
            assertEquals(List.of("Info: cache hit <" + file + ">"),
                    verbose.err().lines().filter(line -> line.startsWith("Info: cache hit")).toList());
            assertTrue(Files.isRegularFile(file), file.toString());
            assertFalse(verbose.err().contains("ilimodels.xml"), verbose.err());
            assertEquals(0,downloads(verbose.err()));
            assertEquals(2,fixture.events.stream().filter(e -> e instanceof RunEvent.CacheLookup c && c.reason().equals("FRESH_HIT")).count());
            assertEquals(compact.result().diagnostics(),verbose.result().diagnostics());assertTrue(verbose.result().diagnostics().stream().noneMatch(d -> List.of("ILI-RES-0010","ILI-RES-0011","ILI-RES-0012","ILI-RES-0013").contains(d.code().value())));
            assertEquals(compact.result().artifacts(),verbose.result().artifacts());
            var de=fixture.run(command,"Projekt.ili","--repository",base,"--verbose","--diagnostic-language","de");fixture.success(de);assertTrue(de.err().contains("gewählt   <Basis> (1)"), de.err());
            assertTrue(de.err().contains("Info: aus Cache <" + file + ">"), de.err());
            if(!command.equals("diagram")) {
                var json=fixture.run(command,"Projekt.ili","--repository",base,"--json");
                var jsonVerbose=fixture.run(command,"Projekt.ili","--repository",base,"--json","--verbose");
                assertEquals(JsonParser.parseString(json.out()),JsonParser.parseString(jsonVerbose.out()));assertEquals(json.err(),jsonVerbose.err());assertEquals("",jsonVerbose.err());
            } else {
                var jsonArtifact=fixture.run("diagram","Projekt.ili","--repository",base,"--format","json","--verbose");
                assertTrue(JsonParser.parseString(jsonArtifact.out()).isJsonObject());assertTrue(jsonArtifact.err().contains("Info: selected  <Basis>"));
            }
        }
    }
    @Test void offlineBothPathsOptionalSiteAndRequiredIndexHaveTruthfulMessagesAndNoNetwork() throws Exception {
        String base=fixture.repository();fixture.success(fixture.run("check","Projekt.ili","--repository",base,"--write-lock","projekt.lock"));
        int requests=fixture.requests.get();fixture.stop();fixture.server=null;
        for(boolean lock:List.of(false,true)) {
            var args=new ArrayList<>(List.of("compile","Projekt.ili","--repository",base,"--offline","--verbose"));
            if(lock)args.addAll(List.of("--read-lock","projekt.lock"));
            var out=fixture.run(args.toArray(String[]::new));fixture.success(out);assertEquals(0,downloads(out.err()));
            assertTrue(out.err().contains("Info: cache hit <" + fixture.modelCacheFile(out) + ">"), out.err());
            assertEquals(lock, out.err().contains("      source:   <" + base + "Basis.ili>"), out.err());
            assertFalse(out.err().contains("ilimodels.xml"), out.err());
        }
        var optional=fixture.run("check","--root","Absent","--repository",base,"--offline","--verbose");
        assertEquals(CliTermination.INPUT_UNRESOLVED,optional.result().termination());assertTrue(optional.err().contains("could not be found"), optional.err());
        assertTrue(optional.result().repositorySteps().stream().anyMatch(step -> step.kind()==RepositorySearchStep.Kind.SITE_UNAVAILABLE));
        var lock=new ResolutionLockCodec().decode(Files.readString(directory.resolve("projekt.lock")));
        Files.delete(fixture.home().resolve(".interlis-cache").resolve(lock.indexes().get(new SourceId(base+"ilimodels.xml")).value()));
        var missing=fixture.run("check","Projekt.ili","--repository",base,"--offline","--verbose");
        assertEquals(CliTermination.OPERATIONAL_FAILURE,missing.result().termination());assertTrue(missing.err().contains("verified content is unavailable offline"), missing.err());
        assertTrue(missing.result().diagnostics().stream().anyMatch(d -> d.code().value().equals("ILI-RES-0003")));assertEquals(requests,fixture.requests.get());
    }
    @Test void disabledCacheDownloadsDoNotClaimHitsAndWriteWarningIsNotDuplicatedAsInfo() throws Exception {
        String base=fixture.repository();
        var disabled=fixture.run("check","Projekt.ili","--repository",base,"--no-cache","--verbose");fixture.success(disabled);
        assertEquals(2,downloads(disabled.err()));assertFalse(disabled.err().contains("Info: cache hit "), disabled.err());
        Files.writeString(directory.resolve("blocked"),"file");fixture.events.clear();
        var unavailable=fixture.run("check","Projekt.ili","--repository",base,"--cache","blocked","--verbose");fixture.success(unavailable);
        assertEquals(1,fixture.events.stream().filter(e->e instanceof RunEvent.CacheLookup c&&c.reason().equals("WRITE_UNAVAILABLE")).count());
        assertEquals(1,unavailable.err().lines().filter(s->s.startsWith("Warning: ") && s.contains("CACHE_WRITE_UNAVAILABLE")).count());assertEquals(2,downloads(unavailable.err()));
        assertFalse(unavailable.err().contains("Info: cache hit "), unavailable.err());
    }
    @Test void commonColorPolicyControlsInfoOutputWithAutoAlwaysAndNever() throws Exception {
        String base=fixture.repository();
        for(var row:List.of(List.of("auto","false"),List.of("auto","true"),List.of("never","true"),List.of("always","false"))) {
            var out=new ByteArrayOutputStream();var err=new ByteArrayOutputStream();
            var env=new CliEnvironment(directory,InputStream.nullInputStream(),new PrintStream(out,true,StandardCharsets.UTF_8),new PrintStream(err,true,StandardCharsets.UTF_8),Map.of(),CompilerServices.defaults(),new TerminalCapabilities(Boolean.parseBoolean(row.get(1))),fixture.home());
            var result=new DefaultCompilerCli().run(List.of("check","Projekt.ili","--repository",base,"--verbose","--color",row.get(0)),env,CancellationToken.none());
            assertEquals(0,result.exitCode());boolean colored=row.get(0).equals("always")||row.get(0).equals("auto")&&Boolean.parseBoolean(row.get(1));
            assertEquals(colored,err.toString(StandardCharsets.UTF_8).contains("\u001b[36mInfo:\u001b[0m"));
        }
    }
}
