package com.kk.pde.ds.fatjar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import javax.tools.ToolProvider;

/**
 * A fat JAR with a small product, and one start of it in a separate JVM. The product has the
 * framework of the built product and a few empty bundles, so it opens no port and no window.
 */
final class SmallFatJar {

    /** The configuration has the form that the build writes to {@code configuration/config.ini}. */
    private static String configIni(Path framework) {
        return String.join("\n",
                "eclipse.ignoreApp=true",
                "felix.fileinstall.dir=configuration/configs",
                "felix.webconsole.username=admin",
                "logback.configurationFile=configuration/logback.xml",
                "osgi.noShutdown=true",
                "osgi.bundles=" + String.join(",",
                        "reference\\:file\\:../plugins/a.last_1.0.0.jar@4\\:start",
                        "reference\\:file\\:../plugins/library_1.0.0.jar@4",
                        "reference\\:file\\:../plugins/probe_1.0.0.jar@3\\:start",
                        "reference\\:file\\:../plugins/z.first_1.0.0.jar@1\\:start"),
                "osgi.bundles.defaultStartLevel=4",
                "osgi.framework=file\\:plugins/" + framework.getFileName(),
                "osgi.framework.extensions=",
                "");
    }

    private final Path box;
    private final Path jar;
    private final Map<String, byte[]> entries = new LinkedHashMap<>();

    /** The working folder of the JVM. It is not the folder of the JAR or of the product. */
    final Path work;

    /** The folder for temporary files of the JVM. */
    final Path temp;

    /** The command line options of the JVM, before {@code -jar}. */
    final List<String> options = new ArrayList<>();

    /** The {@code OPENROUTER_*} variables of the JVM. The variables of your shell do not get into the test. */
    final Map<String, String> environment = new LinkedHashMap<>();

    SmallFatJar(Path box) throws IOException {
        this.box = box;
        this.jar = Files.createDirectories(box.resolve("fat jar")).resolve("small.jar");
        this.work = Files.createDirectories(box.resolve("work"));
        this.temp = Files.createDirectories(box.resolve("temporary files"));
        Path framework = frameworkOfTheBuiltProduct();
        entries.put("product/plugins/" + framework.getFileName(), Files.readAllBytes(framework));
        byte[] probe = compileProbe(framework);
        for (String name : Arrays.asList("a.last", "library", "probe", "z.first")) {
            entries.put("product/plugins/" + name + "_1.0.0.jar", bundle(name, probe));
        }
        add("product/configuration/config.ini", configIni(framework));
        add("product/configuration/logback.xml", "<configuration/>");
        add("product/configuration/configs/check.config", "name=check");
    }

    /** Adds an entry to the JAR. */
    void add(String name, String content) {
        entries.put(name, content.getBytes(StandardCharsets.UTF_8));
    }

    /** Leaves only the launcher in the JAR. */
    void removeProduct() {
        entries.clear();
    }

    /** Writes the JAR, starts it from a different working folder and waits until the JVM ends. */
    Run start() throws Exception {
        write();
        return startAgain();
    }

    /** Starts the JAR that {@link #write()} made. */
    Run startAgain() throws Exception {
        return start(false);
    }

    /** Sends the stop signal of the system to the JVM when the first bundle is active and others are not. */
    Run startAndInterrupt() throws Exception {
        write();
        options.add("-Dprobe.slow=true");
        return start(true);
    }

    private Run start(boolean interrupt) throws Exception {
        Path report = Files.createTempDirectory(box, "report");

        List<String> command = new ArrayList<>();
        command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-Djava.io.tmpdir=" + temp);
        command.add("-Dprobe.report=" + report);
        command.addAll(options);
        command.addAll(Arrays.asList("-jar", jar.toString()));
        File output = report.resolve("output.txt").toFile();
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile())
                .redirectErrorStream(true).redirectOutput(output);
        builder.environment().keySet().removeIf(name -> name.startsWith("OPENROUTER_"));
        builder.environment().putAll(environment);
        Process process = builder.start();
        while (interrupt && process.isAlive() && !Files.exists(report.resolve("sequence.txt"))) {
            Thread.sleep(1);
        }
        if (interrupt) {
            process.destroy();
        }
        boolean ended = process.waitFor(60, TimeUnit.SECONDS);
        if (!ended) {
            process.destroyForcibly().waitFor();
        }
        String text = new String(Files.readAllBytes(output.toPath()), StandardCharsets.UTF_8);
        assertTrue(ended, () -> "The JVM did not end. Output:\n" + text);
        return new Run(process.exitValue(), text, report);
    }

    void write() throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, Main.class.getName());
        Path classes = Paths.get("target", "classes");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar), manifest);
                Stream<Path> files = Files.walk(classes)) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                put(out, classes.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                put(out, entry.getKey(), entry.getValue());
            }
        }
    }

    private static void put(JarOutputStream out, String name, byte[] content) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(content);
        out.closeEntry();
    }

    private static Path frameworkOfTheBuiltProduct() throws IOException {
        Path plugins = Paths.get(System.getProperty("product.dir"), "plugins");
        assertTrue(Files.isDirectory(plugins), "Build the main product first. Missing: " + plugins);
        try (Stream<Path> files = Files.list(plugins)) {
            return files.filter(file -> file.getFileName().toString().startsWith("org.eclipse.osgi_"))
                    .findFirst().get();
        }
    }

    /** Compiles {@code Probe.java} with the framework of the built product. */
    private byte[] compileProbe(Path framework) throws IOException {
        Path classes = Files.createDirectories(box.resolve("probe"));
        Path source = classes.resolve("Probe.java");
        try (InputStream in = SmallFatJar.class.getResourceAsStream("/Probe.java")) {
            Files.copy(in, source);
        }
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-nowarn",
                "-classpath", framework.toString(), "-d", classes.toString(), source.toString());
        assertEquals(0, result, "The compiler result of Probe.java");
        return Files.readAllBytes(classes.resolve("Probe.class"));
    }

    private static byte[] bundle(String name, byte[] probe) throws IOException {
        Manifest manifest = new Manifest();
        Attributes attributes = manifest.getMainAttributes();
        attributes.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        attributes.putValue("Bundle-ManifestVersion", "2");
        attributes.putValue("Bundle-SymbolicName", name);
        attributes.putValue("Bundle-Version", "1.0.0");
        attributes.putValue("Bundle-Activator", "Probe");
        attributes.putValue("Import-Package", "org.osgi.framework,org.osgi.framework.startlevel");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream out = new JarOutputStream(bytes, manifest)) {
            put(out, "Probe.class", probe);
        }
        return bytes.toByteArray();
    }

    /** What one start of the fat JAR did. */
    static final class Run {
        final int exitCode;
        final String output;
        private final Path report;

        Run(int exitCode, String output, Path report) {
            this.exitCode = exitCode;
            this.output = output;
            this.report = report;
        }

        /** The names of the bundles, in the sequence of their start. */
        List<String> sequence() throws IOException {
            return Files.readAllLines(report.resolve("sequence.txt"));
        }

        /** The state and the start level of a bundle, for example {@code active@4}. */
        String bundle(String name) throws IOException {
            return read("bundles.properties").getProperty(name);
        }

        /** A system property that the bundles see. */
        String property(String key) throws IOException {
            return read("system.properties").getProperty(key);
        }

        /**
         * What a bundle finds at the path in a system property: the text of the file, or the names
         * in the folder. {@code null} if the value is not an absolute path in the unpacked product.
         */
        String fileAt(String key) throws IOException {
            return read("files.properties").getProperty(key);
        }

        private Properties read(String name) throws IOException {
            Path file = report.resolve(name);
            assertTrue(Files.exists(file), () -> "The probe wrote no report. Output:\n" + output);
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            return properties;
        }
    }
}
