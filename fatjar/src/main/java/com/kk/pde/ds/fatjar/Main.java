package com.kk.pde.ds.fatjar;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Starts the product that this JAR carries, in the same way as the run script starts the product folder.
 *
 * <ol>
 * <li>It unpacks the folder {@code product/} of the JAR to a new temporary folder.</li>
 * <li>It makes the relative paths of the configuration absolute.</li>
 * <li>It starts the main class of the framework JAR with this configuration, in the same JVM.</li>
 * </ol>
 *
 * The bundles, their start levels and the settings come from the {@code config.ini} of the product.
 * Do not add such a value here.
 *
 * <p>Each start uses its own folder. Thus two starts at the same time, a newer JAR or an interrupted
 * start cannot find files of a different start, and the framework can write in {@code configuration/}.
 *
 * <p>This class has no OSGi imports. The framework JAR is in its own class loader, because the resolver
 * must not find the {@code org.osgi} packages a second time on the class path of the application.
 */
public class Main {

    /** The folder of the JAR that contains the product. {@code src/assembly/fatjar.xml} makes it. */
    private static final String PRODUCT = "product/";

    /** The main class of the framework JAR. {@code java -jar} starts it when you use the run script. */
    private static final String STARTER = "org.eclipse.core.runtime.adaptor.EclipseStarter";

    private static final long STOP_TIMEOUT_MILLIS = 10_000;

    /** The class {@link #STARTER}, or {@code null} before the start of the framework. */
    private static volatile Class<?> starter;

    public static void main(String[] args) throws Exception {
        Path product = Files.createTempDirectory("osgi-fatjar-").toAbsolutePath().normalize();
        Thread main = Thread.currentThread();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> cleanUp(main, product), "Fat JAR cleanup"));
        unpack(product);
        File framework = findFramework(product);

        makePathsAbsolute(product);
        // As run.sh and run.bat: the XML parsers must not load external files.
        for (String type : new String[] { "DTD", "Schema", "Stylesheet" }) {
            setDefault("javax.xml.accessExternal" + type, "");
        }
        setFromEnvironment("openrouter.model", "OPENROUTER_MODEL");
        setFromEnvironment("openrouter.base.url", "OPENROUTER_BASE_URL");

        System.out.println("Starting OSGi framework: " + framework);
        URLClassLoader loader = new URLClassLoader(new URL[] { framework.toURI().toURL() },
                Main.class.getClassLoader());
        starter = loader.loadClass(STARTER);
        starter.getMethod("main", String[].class).invoke(null, (Object) frameworkArguments(product));
    }

    /** The arguments of the run script. {@code -Dosgi.console.port=5555} selects telnet for the console. */
    private static String[] frameworkArguments(Path product) {
        List<String> arguments = new ArrayList<>(Arrays.asList(
                "-configuration", product.resolve("configuration").toString(), "-consoleLog", "-console"));
        String consolePort = System.getProperty("osgi.console.port", "");
        if (!consolePort.isEmpty()) {
            arguments.add(consolePort);
        }
        return arguments.toArray(new String[0]);
    }

    private static void unpack(Path product) throws IOException, URISyntaxException {
        File jar = new File(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (JarFile jarFile = new JarFile(jar)) {
            for (Enumeration<JarEntry> entries = jarFile.entries(); entries.hasMoreElements();) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(PRODUCT)) {
                    continue;
                }
                Path file = product.resolve(entry.getName().substring(PRODUCT.length())).normalize();
                if (!file.startsWith(product)) {
                    throw new IOException("The entry is outside of the product folder: " + entry.getName());
                }
                Files.createDirectories(file.getParent());
                try (InputStream in = jarFile.getInputStream(entry)) {
                    Files.copy(in, file);
                }
            }
        }
    }

    private static File findFramework(Path product) throws IOException {
        File[] jars = product.resolve("plugins").toFile()
                .listFiles((dir, name) -> name.startsWith("org.eclipse.osgi_") && name.endsWith(".jar"));
        if (jars == null || jars.length == 0) {
            throw new IOException("This JAR contains no product. Build the main product, and then build the JAR again.");
        }
        return jars[0];
    }

    /**
     * The run script starts Java in the product folder, so a relative path in {@code config.ini} starts there.
     * A JVM cannot change its working folder, so this method gives the framework the absolute path as a system
     * property, which has priority over {@code config.ini}. A value is a path if the product has this file or folder.
     */
    private static void makePathsAbsolute(Path product) throws IOException {
        Properties config = new Properties();
        try (InputStream in = Files.newInputStream(product.resolve("configuration/config.ini"))) {
            config.load(in);
        }
        for (String key : config.stringPropertyNames()) {
            String value = config.getProperty(key);
            File file = new File(product.toFile(), value);
            if (!value.isEmpty() && file.exists()) {
                setDefault(key, file.getPath());
            }
        }
    }

    /** Sets a system property, but a {@code -D} option of the caller has priority. */
    private static void setDefault(String key, String value) {
        if (System.getProperty(key) == null) {
            System.setProperty(key, value);
        }
    }

    /** The chat reads these variables itself, but the embedding client reads the base URL only from the property. */
    private static void setFromEnvironment(String key, String variable) {
        String value = System.getenv(variable);
        if (value != null && !value.isEmpty() && System.getProperty(key, "").isEmpty()) {
            System.setProperty(key, value);
        }
    }

    /** Stops the framework and deletes its folder. The JVM calls this method when it ends. */
    private static void cleanUp(Thread main, Path product) {
        // A daemon thread with a time limit: a bundle that does not stop must not keep the JVM.
        Thread stop = new Thread(() -> stopFramework(main), "Fat JAR stop");
        stop.setDaemon(true);
        stop.start();
        try {
            stop.join(STOP_TIMEOUT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try (Stream<Path> files = Files.walk(product)) {
            files.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        } catch (IOException | UncheckedIOException e) {
            System.err.println("WARNING: cannot delete " + product + ": " + e);
        }
    }

    private static void stopFramework(Thread main) {
        try {
            // The user can stop the JVM during the start. The framework can stop only after its start.
            main.join();
            if (starter != null) {
                starter.getMethod("shutdown").invoke(null);
                // Windows does not delete an open file, and the class loader has the framework JAR open.
                ((URLClassLoader) starter.getClassLoader()).close();
            }
        } catch (IOException | InterruptedException | ReflectiveOperationException e) {
            System.err.println("WARNING: cannot stop the framework: " + e);
        }
    }
}
