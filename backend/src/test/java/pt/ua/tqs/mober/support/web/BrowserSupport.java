package pt.ua.tqs.mober.support.web;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Geolocation;

/** Um Chromium por classe e sessões independentes por teste e por utilizador. */
public abstract class BrowserSupport {
	private static Playwright playwright;
	private static Browser browser;

	@LocalServerPort
	private int port;

	private final List<BrowserContext> sessions = new ArrayList<>();
	protected Page page;

	@BeforeAll
	static void startBrowser() {
		playwright = Playwright.create();
		browser = playwright.chromium().launch();
	}

	@BeforeEach
	void openPage() {
		page = newSession();
	}

	protected Page newSession() {
		String origin = "http://localhost:" + port;
		BrowserContext context = browser.newContext(new Browser.NewContextOptions().setBaseURL(origin));
		sessions.add(context);
		// O mapa continua utilizável sem Leaflet ou mosaicos externos.
		context.route(url -> !url.startsWith(origin + "/"), Route::abort);
		return context.newPage();
	}

	protected void locateAt(double latitude, double longitude) {
		page.context().setGeolocation(new Geolocation(latitude, longitude));
		page.context().grantPermissions(List.of("geolocation"));
	}

	@RegisterExtension
	final Screenshots screenshots = new Screenshots();

	/** Guarda as capturas quando falha o teste ou a sua preparação (@BeforeEach). */
	private class Screenshots implements AfterTestExecutionCallback, LifecycleMethodExecutionExceptionHandler {
		@Override
		public void afterTestExecution(ExtensionContext test) {
			test.getExecutionException().ifPresent(failure -> capture(test, failure));
		}

		@Override
		public void handleBeforeEachMethodExecutionException(ExtensionContext test, Throwable failure) throws Throwable {
			capture(test, failure);
			throw failure;
		}
	}

	private void capture(ExtensionContext test, Throwable failure) {
		String name = getClass().getSimpleName() + "-" + test.getRequiredTestMethod().getName();
		for (int i = 0; i < sessions.size(); i++) {
			for (Page current : sessions.get(i).pages()) {
				try {
					Path file = Path.of("target", "e2e", name + "-" + i + "-" + System.nanoTime() + ".png");
					current.screenshot(new Page.ScreenshotOptions().setPath(file).setTimeout(5000));
				} catch (RuntimeException error) {
					failure.addSuppressed(error);
				}
			}
		}
	}

	@AfterEach
	void closeSessions() {
		sessions.forEach(BrowserContext::close);
		sessions.clear();
	}

	@AfterAll
	static void stopBrowser() {
		try {
			if (browser != null) browser.close();
		} finally {
			if (playwright != null) playwright.close();
		}
	}
}
