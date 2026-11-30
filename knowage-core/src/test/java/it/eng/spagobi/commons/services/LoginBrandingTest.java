package it.eng.spagobi.commons.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.util.Collections;

import org.junit.Test;

public class LoginBrandingTest {

	@Test
	public void acceptsImageUrlsAndRootRelativePaths() throws Exception {
		for (String url : new String[] { "/images/logo.png", "https://example.test/logo.png" }) {
			assertEquals(url, LoginBranding.normalize(Collections.singletonMap("logoUrl", url)).get("logoUrl"));
		}
	}

	@Test
	public void rejectsForbiddenCharactersAnywhereInTheUrl() throws Exception {
		for (char forbidden : new char[] { '\0', '\n', '\r', '\t', ' ', '\\', '<', '>', '"', '\'' }) {
			try {
				LoginBranding.normalize(Collections.singletonMap("logoUrl", "/images/" + forbidden + "logo.png"));
				fail("Expected forbidden URL character to be rejected");
			} catch (IllegalArgumentException expected) {
				assertEquals("logoUrl must be an HTTP(S) URL or a root-relative path", expected.getMessage());
			}
		}
	}
}
