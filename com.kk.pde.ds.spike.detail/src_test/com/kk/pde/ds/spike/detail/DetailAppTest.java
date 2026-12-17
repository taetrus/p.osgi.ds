package com.kk.pde.ds.spike.detail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import com.kk.pde.ds.spike.api.ICatalogService;

/**
 * Tutorial: a test double with no library. {@link Proxy} implements an interface at run
 * time, and one handler answers all its methods. Here only {@code getDockState} matters.
 */
class DetailAppTest {

	private static void flushEdt() throws Exception {
		SwingUtilities.invokeAndWait(() -> { });
	}

	private static void blockEdt(CountDownLatch release) {
		SwingUtilities.invokeLater(() -> {
			try {
				release.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
	}

	/** Before the change, the timer started after stop() and polled the host for ever. */
	@Test
	void stopBeforeTheEdtRunsStartsNoTimer() throws Exception {
		DetailApp app = new DetailApp();
		CountDownLatch release = new CountDownLatch(1);
		blockEdt(release);

		app.start();
		app.stop();
		release.countDown();
		flushEdt();

		AtomicBoolean polling = new AtomicBoolean();
		SwingUtilities.invokeAndWait(() -> polling.set(app.polling()));
		assertFalse(polling.get(), "the poll timer runs after stop()");
	}

	/**
	 * The timer ticks each 120 ms. A remote call can take seconds. Before the change, each
	 * tick queued one more call, and the queue grew while the host was slow.
	 */
	@Test
	void aSlowRemoteCallIsNotQueuedAgain() throws Exception {
		final CountDownLatch release = new CountDownLatch(1);
		final AtomicInteger calls = new AtomicInteger();
		ICatalogService slow = (ICatalogService) Proxy.newProxyInstance(getClass().getClassLoader(),
			new Class<?>[] { ICatalogService.class }, (proxy, method, args) -> {
				if (method.getName().equals("getDockState")) {
					calls.incrementAndGet();
					release.await(5, TimeUnit.SECONDS);
				}
				return null;
			});
		DetailApp app = new DetailApp();
		app.setCatalog(slow);

		app.tick();
		app.tick();
		app.tick();
		release.countDown();
		Thread.sleep(300);
		app.stop();

		assertEquals(1, calls.get(), "remote calls");
	}
}
