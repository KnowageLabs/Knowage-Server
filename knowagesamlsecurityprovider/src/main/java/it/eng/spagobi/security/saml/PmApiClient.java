package it.eng.spagobi.security.saml;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import it.eng.spagobi.services.security.bo.SpagoBIUserProfile;

public final class PmApiClient {
	private static final ObjectMapper JSON = new ObjectMapper();
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
			.followRedirects(HttpClient.Redirect.NEVER).build();
	private final SamlConfiguration config;
	private final HttpClient http;
	private final String identityParameter;
	private final String identityField;

	public PmApiClient(SamlConfiguration config) {
		this(config, HTTP);
	}

	public PmApiClient(SamlConfiguration config, HttpClient http) {
		this.config = config;
		this.http = http;
		config.required("identity.attribute", "identity.fiscal-number-attribute");
		if (config.optional("identity.prefix", "identity.fiscal-number-prefix", "") == null) {
			throw new IllegalStateException("Missing SAML identity prefix configuration");
		}
		identityParameter = identityName("pm.identity-parameter");
		identityField = identityName("pm.identity-field");
		if ("codiceProcedura".equals(identityParameter)) {
			throw new IllegalStateException("PM identity parameter conflicts with codiceProcedura");
		}
	}

	private String identityName(String key) {
		String value = config.optional(key, "codiceFiscale");
		if (value == null || !value.matches("[A-Za-z_][A-Za-z0-9_.-]*") || value.contains("REPLACE_")) {
			throw new IllegalStateException("Invalid PM identity configuration: " + key);
		}
		return value;
	}

	public Profile resolveIdentity(SamlIdentity identity) throws Exception {
		String identifier = identity.identifier(config);
		String accessToken = token();
		String query = encode(identityParameter) + "=" + encode(identifier)
				+ "&codiceProcedura=" + encode(config.required("pm.procedure"));
		JsonNode profiles = get("pm.profile-url", query, accessToken).path("profili");
		if (!profiles.isArray() || profiles.size() != 1 || !profiles.get(0).path("procedura").isArray()
				|| profiles.get(0).path("procedura").size() != 1) {
			throw new IllegalArgumentException("Missing or ambiguous PM profile");
		}
		JsonNode profile = profiles.get(0);
		String account = text(profile, "account");
		JsonNode users = get("pm.user-url", "account=" + encode(account) + "&tipoUtente=" + encode(config.required("pm.user-type")),
				accessToken).path("utenti");
		if (!users.isArray() || users.size() != 1 || !account.equals(text(users.get(0), "account"))
				|| !identifier.equals(text(users.get(0), identityField))
				|| !users.get(0).path("flgBloccoUtente").isBoolean() || users.get(0).path("flgBloccoUtente").asBoolean()) {
			throw new IllegalArgumentException("PM identity is blocked or inconsistent");
		}
		return new Profile(identifier, account, accessToken, query, profile, users.get(0), identityField);
	}

	public JsonNode get(String key, String query, String token) throws Exception {
		URI endpoint = config.url(key);
		String url = endpoint + (endpoint.getQuery() == null ? "?" : "&") + query;
		return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
				.header("Accept", "application/json").header("Authorization", "Bearer " + token)
				.header("X-PM-User", config.required("pm.service-user"))
				.header("X-PM-PW", config.required("pm.service-password")).GET().build());
	}

	private String token() throws Exception {
		String credentials = config.required("pm.client-id") + ":" + config.required("pm.client-secret");
		HttpRequest request = HttpRequest.newBuilder(config.url("pm.token-url")).timeout(Duration.ofSeconds(10))
				.header("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")).build();
		JsonNode response = send(request);
		if (!"Bearer".equalsIgnoreCase(text(response, "token_type"))) {
			throw new IllegalArgumentException("Unsupported VAM token type");
		}
		return text(response, "access_token");
	}

	private JsonNode send(HttpRequest request) throws Exception {
		CompletableFuture<HttpResponse<byte[]>> pending = http.sendAsync(request, info -> boundedBody());
		try {
			HttpResponse<byte[]> response = pending.get(10, TimeUnit.SECONDS);
			if (response.statusCode() != 200) {
				throw new IllegalStateException("PM/VAM request failed (HTTP " + response.statusCode() + ")");
			}
			return JSON.readTree(response.body());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw e;
		} finally {
			pending.cancel(true);
		}
	}

	static HttpResponse.BodySubscriber<byte[]> boundedBody() {
		HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
		return new HttpResponse.BodySubscriber<byte[]>() {
			private Flow.Subscription subscription;
			private long size;
			private boolean rejected;

			@Override
			public CompletionStage<byte[]> getBody() {
				return delegate.getBody();
			}

			@Override
			public void onSubscribe(Flow.Subscription value) {
				subscription = value;
				delegate.onSubscribe(value);
			}

			@Override
			public void onNext(List<ByteBuffer> buffers) {
				if (rejected) {
					return;
				}
				for (ByteBuffer buffer : buffers) {
					size += buffer.remaining();
				}
				if (size > 1048576) {
					rejected = true;
					subscription.cancel();
					delegate.onError(new IllegalArgumentException("PM response too large"));
				} else {
					delegate.onNext(buffers);
				}
			}

			@Override
			public void onError(Throwable error) {
				if (!rejected) {
					delegate.onError(error);
				}
			}

			@Override
			public void onComplete() {
				if (!rejected) {
					delegate.onComplete();
				}
			}
		};
	}

	public static String text(JsonNode value, String name) {
		JsonNode field = value.path(name);
		if ((!field.isTextual() && !field.isIntegralNumber()) || field.asText().trim().isEmpty()) {
			throw new IllegalArgumentException("Missing PM field: " + name);
		}
		return field.asText().trim();
	}

	public static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	public static final class Profile {
		public final String identifier;
		public final String account;
		public final String token;
		public final String query;
		public final JsonNode profile;
		public final JsonNode user;
		private final String identityField;

		private Profile(String identifier, String account, String token, String query, JsonNode profile, JsonNode user, String identityField) {
			this.identifier = identifier;
			this.account = account;
			this.token = token;
			this.query = query;
			this.profile = profile;
			this.user = user;
			this.identityField = identityField;
		}

		public JsonNode functions() {
			return profile.path("procedura").get(0).path("funzioni");
		}

		public void complete(SpagoBIUserProfile result, String procedure) {
			result.setUserName((user.path("nome").asText("") + " " + user.path("cognome").asText("")).trim());
			if (result.getUserName().isEmpty()) {
				result.setUserName(account);
			}
			result.getAttributes().put("pm_account", account);
			result.getAttributes().put("pm_procedure", procedure);
			String email = profile.path("email").asText("");
			if (!email.isEmpty()) {
				result.getAttributes().put("email", email);
			}
			result.getAttributes().put("pm_identity", identifier);
			if ("codiceFiscale".equals(identityField)) {
				result.getAttributes().put("codiceFiscale", identifier);
			}
		}
	}
}
