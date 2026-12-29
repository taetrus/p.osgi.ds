package com.kk.pde.ds.fatjar;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Starts {@code java -jar} on a fat JAR with a small product, and examines what the framework did. */
class MainTest {

    @TempDir
    Path box;

    @Test
    void bundlesStartInTheSequenceOfTheProduct() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals(Arrays.asList("z.first", "probe", "a.last"), run.sequence(), run.output);
    }

    @Test
    void eachBundleHasTheStartLevelOfTheProduct() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals("active@1", run.bundle("z.first"));
        assertEquals("active@3", run.bundle("probe"));
        assertEquals("active@4", run.bundle("a.last"));
    }

    @Test
    void bundleWithoutAutomaticStartStaysResolved() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals("resolved@4", run.bundle("library"));
    }

    @Test
    void relativePathsOfTheConfigurationWorkFromADifferentWorkingFolder() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals("<configuration/>", run.fileAt("logback.configurationFile"));
        assertEquals("check.config", run.fileAt("felix.fileinstall.dir"));
    }

    @Test
    void valuesThatAreNotPathsDoNotChange() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals("admin", run.property("felix.webconsole.username"));
        assertEquals("", run.property("osgi.framework.extensions"));
    }

    @Test
    void systemPropertyOfTheCallerHasPriority() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.options.addAll(Arrays.asList("-Dfelix.webconsole.username=caller", "-Dlogback.configurationFile=own.xml"));

        SmallFatJar.Run run = jar.start();

        assertEquals("caller", run.property("felix.webconsole.username"));
        assertEquals("own.xml", run.property("logback.configurationFile"));
    }

    @Test
    void consoleUsesStandardInputAndOutput() throws Exception {
        SmallFatJar.Run run = new SmallFatJar(box).start();

        assertEquals("", run.property("osgi.console"));
    }

    @Test
    void consolePortSelectsTelnet() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.options.add("-Dosgi.console.port=5555");

        assertEquals("5555", jar.start().property("osgi.console"));
    }

    @Test
    void environmentGivesTheModelAndTheBaseUrl() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.environment.put("OPENROUTER_MODEL", "vendor/from-environment");
        jar.environment.put("OPENROUTER_BASE_URL", "http://127.0.0.1:1/v1");

        SmallFatJar.Run run = jar.start();

        assertEquals("vendor/from-environment", run.property("openrouter.model"));
        assertEquals("http://127.0.0.1:1/v1", run.property("openrouter.base.url"));
    }

    @Test
    void systemPropertyHasPriorityOverTheEnvironment() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.environment.put("OPENROUTER_MODEL", "vendor/from-environment");
        jar.options.add("-Dopenrouter.model=vendor/from-property");

        assertEquals("vendor/from-property", jar.start().property("openrouter.model"));
    }

    @Test
    void emptyVariableHasNoEffect() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.environment.put("OPENROUTER_MODEL", "");

        assertNull(jar.start().property("openrouter.model"));
    }

    /** As {@code run.sh}: a parser of the document search must not load an external DTD, schema or stylesheet. */
    @Test
    void xmlParsersHaveNoExternalAccess() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.options.add("-Djavax.xml.accessExternalDTD=file");

        SmallFatJar.Run run = jar.start();

        assertEquals("", run.property("javax.xml.accessExternalSchema"));
        assertEquals("", run.property("javax.xml.accessExternalStylesheet"));
        assertEquals("file", run.property("javax.xml.accessExternalDTD"));
    }

    @Test
    void noFilesStayAfterTheStop() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);

        SmallFatJar.Run run = jar.start();

        assertEquals(0, run.exitCode, run.output);
        assertArrayEquals(new String[0], jar.temp.toFile().list());
        assertArrayEquals(new String[0], jar.work.toFile().list());
    }

    /** On Windows, {@code Process.destroy()} ends the JVM without its shutdown hooks. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void noFilesStayAfterAnInterruptedStart() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);

        SmallFatJar.Run run = jar.startAndInterrupt();

        assertEquals("z.first", run.sequence().get(0));
        assertArrayEquals(new String[0], jar.temp.toFile().list(), run.output);
        assertFalse(run.output.contains("NoClassDefFoundError"), run.output);
    }

    @Test
    void twoStartsAtTheSameTimeDoNotShareTheirFiles() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.write();
        ExecutorService threads = Executors.newFixedThreadPool(2);
        Future<SmallFatJar.Run> first = threads.submit(jar::startAgain);
        Future<SmallFatJar.Run> second = threads.submit(jar::startAgain);
        threads.shutdown();

        assertEquals("active@4", first.get().bundle("a.last"));
        assertEquals("active@4", second.get().bundle("a.last"));
        assertNotEquals(first.get().property("osgi.configuration.area"), second.get().property("osgi.configuration.area"));
    }

    /** A JAR from a different person can contain an entry such as {@code ../../.profile}. */
    @Test
    void entryOutsideOfTheProductStopsTheStart() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.add("product/../../outside.txt", "outside");

        SmallFatJar.Run run = jar.start();

        assertNotEquals(0, run.exitCode, run.output);
        assertTrue(run.output.contains("product/../../outside.txt"), run.output);
        assertFalse(Files.exists(box.resolve("outside.txt")));
        assertFalse(Files.exists(jar.temp.resolve("outside.txt")));
        assertArrayEquals(new String[0], jar.temp.toFile().list());
    }

    @Test
    void jarWithoutAProductTellsWhatToDo() throws Exception {
        SmallFatJar jar = new SmallFatJar(box);
        jar.removeProduct();

        SmallFatJar.Run run = jar.start();

        assertNotEquals(0, run.exitCode, run.output);
        assertTrue(run.output.contains("Build the main product"), run.output);
    }
}
