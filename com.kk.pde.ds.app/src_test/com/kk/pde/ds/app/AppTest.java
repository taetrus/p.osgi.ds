package com.kk.pde.ds.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

/**
 * Tutorial: test the lifecycle of a Swing DS component with no screen.
 *
 * <p>SCR calls {@code @Activate} and {@code @Deactivate} on its own thread, but Swing work
 * runs later on the event dispatch thread (EDT). A subclass replaces the real windows with
 * counters. The test blocks the EDT with a latch to make the slow case happen every time:
 * SCR stops the component before the EDT has opened the windows.</p>
 */
class AppTest {

	/** Counts the windows that open and close. Not headless unless the test says so. */
	static final class CountingApp extends App {
		final AtomicInteger opened = new AtomicInteger();
		final AtomicInteger closed = new AtomicInteger();
		boolean headless;

		CountingApp() {
			setApi(() -> { });
		}

		@Override
		boolean headless() {
			return headless;
		}

		@Override
		List<Runnable> openWindows() {
			opened.incrementAndGet();
			return Collections.<Runnable>singletonList(closed::incrementAndGet);
		}
	}

	/** Wait until the EDT has run every task that is in its queue now. */
	private static void flushEdt() throws Exception {
		SwingUtilities.invokeAndWait(() -> { });
	}

	@Test
	void stopClosesTheWindowsThatStartOpened() throws Exception {
		CountingApp app = new CountingApp();

		app.start();
		flushEdt();
		app.stop();
		flushEdt();

		assertEquals(1, app.opened.get());
		assertEquals(1, app.closed.get());
	}

	/**
	 * Before the change, {@code stop()} read the windows on the SCR thread. The EDT had not
	 * opened them yet, so it closed nothing, and then the windows opened and stayed open.
	 */
	@Test
	void stopBeforeTheEdtRunsLeavesNoWindowOpen() throws Exception {
		CountingApp app = new CountingApp();
		CountDownLatch release = new CountDownLatch(1);
		SwingUtilities.invokeLater(() -> {
			try {
				release.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});

		app.start();
		app.stop();
		release.countDown();
		flushEdt();
		flushEdt();

		assertEquals(app.opened.get(), app.closed.get(),
			"opened " + app.opened.get() + ", closed " + app.closed.get());
	}

	/** A server run uses -Djava.awt.headless=true. Before the change, the EDT then threw HeadlessException. */
	@Test
	void headlessOpensNoWindow() throws Exception {
		CountingApp app = new CountingApp();
		app.headless = true;

		app.start();
		flushEdt();

		assertEquals(0, app.opened.get());
		app.stop();
		flushEdt();
		assertTrue(app.closed.get() == 0);
	}
}
