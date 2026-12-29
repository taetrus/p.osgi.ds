package com.kk.pde.ds.openrouter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.kk.pde.ds.openrouter.ModelEndpointException.Reason;

/**
 * Where the API key, the model and the base URL come from: saved setting, {@code -D} property,
 * environment variable, default.
 *
 * <p>Java cannot set an environment variable of its own process. So the module has a package-private
 * constructor that takes the variables as a map. The public constructor gives it {@code System.getenv()}.</p>
 */
class ModelEndpointSettingsTest {

	private static final String[] PROPERTIES = {
		"openrouter.api.key", "openrouter.model", "openrouter.base.url", "https.proxyHost", "https.proxyPort"
	};

	private final Map<String, String> environment = new HashMap<String, String>();
	private final Map<String, String> propertiesBefore = new HashMap<String, String>();

	@BeforeEach
	void clearProperties() {
		for (String name : PROPERTIES) {
			propertiesBefore.put(name, System.clearProperty(name));
		}
	}

	@AfterEach
	void restoreProperties() {
		for (String name : PROPERTIES) {
			String value = propertiesBefore.get(name);
			if (value == null) {
				System.clearProperty(name);
			} else {
				System.setProperty(name, value);
			}
		}
	}

	private ModelEndpoint endpoint(String apiKey, String model, String baseUrl) {
		return new ModelEndpoint(new SavedSettings(apiKey, model, baseUrl), environment);
	}

	private String model(String saved) {
		return endpoint("", saved, "").getModel();
	}

	private String baseUrl(String saved) {
		return endpoint("", "", saved).getBaseUrl();
	}

	@Test
	void theModelComesFromTheFirstSourceThatHasIt() {
		assertEquals(ModelEndpoint.DEFAULT_MODEL, model(""));
		environment.put("OPENROUTER_MODEL", "vendor/environment");
		assertEquals("vendor/environment", model(""));
		System.setProperty("openrouter.model", "vendor/property");
		assertEquals("vendor/property", model(""));
		assertEquals("vendor/saved", model("vendor/saved"));
	}

	@Test
	void theBaseUrlComesFromTheFirstSourceThatHasIt() {
		assertEquals("https://openrouter.ai/api/v1", baseUrl(""));
		environment.put("OPENROUTER_BASE_URL", "http://environment/v1");
		assertEquals("http://environment/v1", baseUrl(""));
		System.setProperty("openrouter.base.url", "http://property/v1");
		assertEquals("http://property/v1", baseUrl(""));
		assertEquals("http://saved/v1", baseUrl("http://saved/v1"));
	}

	/** The module does not give the key to a caller. Only the server sees it. */
	@Test
	void theKeyComesFromTheFirstSourceThatHasIt() throws Exception {
		try (LocalModelEndpoint server = new LocalModelEndpoint()) {
			assertNull(authorization(server, ""));
			environment.put("OPENROUTER_API_KEY", "sk-environment");
			assertEquals("Bearer sk-environment", authorization(server, ""));
			System.setProperty("openrouter.api.key", "sk-property");
			assertEquals("Bearer sk-property", authorization(server, ""));
			assertEquals("Bearer sk-saved", authorization(server, "sk-saved"));
		}
	}

	private String authorization(LocalModelEndpoint server, String savedKey) throws ModelEndpointException {
		server.answer("{}");
		endpoint(savedKey, "", server.url()).getModelList();
		return server.requests().get(server.requests().size() - 1).header("Authorization");
	}

	/** {@code set OPENROUTER_MODEL=} or a field with only a space is not a value. */
	@Test
	void anEmptyValueIsNotAValue() {
		environment.put("OPENROUTER_MODEL", " ");
		System.setProperty("openrouter.model", "");

		assertEquals(ModelEndpoint.DEFAULT_MODEL, model(" "));
		assertEquals(ModelEndpoint.DEFAULT_MODEL, model(null));
	}

	/** Before the change, a line break at the end of the key made each request fail. */
	@Test
	void spaceAroundAValueGoesAway() {
		environment.put("OPENROUTER_MODEL", "vendor/environment\r\n");

		assertEquals("vendor/environment", model(""));
		assertEquals("http://saved/v1", baseUrl(" http://saved/v1/ "));
	}

	@Test
	void theSourceOfTheKeyIsKnownWithoutTheKey() {
		assertEquals("", endpoint("", "", "").getApiKeySource());
		environment.put("OPENROUTER_API_KEY", "sk-environment");
		assertEquals("OPENROUTER_API_KEY", endpoint("", "", "").getApiKeySource());
		System.setProperty("openrouter.api.key", "sk-property");
		assertEquals("-Dopenrouter.api.key", endpoint("", "", "").getApiKeySource());
		assertEquals("saved setting", endpoint("sk-saved", "", "").getApiKeySource());
	}

	/**
	 * Only OpenRouter needs a key. The false proxy makes sure that no request leaves this computer
	 * if the module sends one.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "", "https://openrouter.ai/api/v1/" })
	void openRouterNeedsAKey(String savedBaseUrl) {
		System.setProperty("https.proxyHost", "127.0.0.1");
		System.setProperty("https.proxyPort", "1");

		ModelEndpointException failure = assertThrows(ModelEndpointException.class,
			() -> endpoint("", "", savedBaseUrl).getModelList());

		assertEquals("no API key. Set OPENROUTER_API_KEY or -Dopenrouter.api.key, or save a key in the Settings dialog",
			failure.getMessage());
		assertEquals(Reason.NO_KEY, failure.getReason());
		assertEquals(0, failure.getStatus());
	}

	@Test
	void theTextOfTheModuleDoesNotShowTheKey() {
		assertFalse(endpoint("sk-saved", "", "").toString().contains("sk-saved"));
		assertFalse(new SavedSettings("sk-saved", "", "").toString().contains("sk-saved"));
	}
}
