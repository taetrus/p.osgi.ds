import java.io.File;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.Properties;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.startlevel.BundleStartLevel;

/**
 * The activator of each bundle in the small product of the tests. SmallFatJar compiles it.
 * It writes the start sequence. The bundle "probe" also writes what it sees, when the start of
 * the framework is complete, and then stops the framework.
 * With {@code -Dprobe.slow=true} it only takes some time to start.
 */
public class Probe implements BundleActivator {

    @Override
    public void start(BundleContext context) throws Exception {
        Path report = Paths.get(System.getProperty("probe.report"));
        String name = context.getBundle().getSymbolicName();
        Files.write(report.resolve("sequence.txt"), Collections.singleton(name),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        if (name.equals("probe") && Boolean.getBoolean("probe.slow")) {
            Thread.sleep(500);
        } else if (name.equals("probe")) {
            new Thread(() -> {
                try {
                    writeReport(context, report);
                    context.getBundle(0).stop();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }, "probe").start();
        }
    }

    private static void writeReport(BundleContext context, Path report) throws Exception {
        Class<?> starter = context.getBundle(0).loadClass("org.eclipse.core.runtime.adaptor.EclipseStarter");
        while (!(Boolean) starter.getMethod("isRunning").invoke(null)) {
            Thread.sleep(20);
        }
        Properties bundles = new Properties();
        for (Bundle bundle : context.getBundles()) {
            bundles.setProperty(bundle.getSymbolicName(), state(bundle) + "@"
                    + bundle.adapt(BundleStartLevel.class).getStartLevel());
        }
        store(bundles, report.resolve("bundles.properties"));

        // The unpacked product is gone after the stop, so the probe reads its files now.
        Properties files = new Properties();
        for (String key : System.getProperties().stringPropertyNames()) {
            File file = new File(System.getProperty(key));
            if (file.getPath().startsWith(System.getProperty("java.io.tmpdir")) && file.exists()) {
                files.setProperty(key, file.isDirectory() ? String.join(",", file.list())
                        : new String(Files.readAllBytes(file.toPath()), "UTF-8"));
            }
        }
        store(files, report.resolve("files.properties"));
        store(System.getProperties(), report.resolve("system.properties"));
    }

    private static String state(Bundle bundle) {
        return bundle.getState() == Bundle.ACTIVE ? "active"
                : bundle.getState() == Bundle.RESOLVED ? "resolved" : "state " + bundle.getState();
    }

    private static void store(Properties properties, Path file) throws Exception {
        try (PrintWriter writer = new PrintWriter(file.toFile(), "UTF-8")) {
            properties.store(writer, null);
        }
    }

    @Override
    public void stop(BundleContext context) {
    }
}
