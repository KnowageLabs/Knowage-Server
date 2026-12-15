package it.eng.spagobi.security.saml;

import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import it.eng.spagobi.services.security.bo.SpagoBIUserProfile;

/**
 * Read-only PM-API v1.2 adapter; never provisions PM or Knowage accounts.
 */
public class PmApiProfilingService implements ProjectProfilingService {
	private static final ObjectMapper JSON = new ObjectMapper();
	private final SamlConfiguration config;
	private final PmApiClient client;

	public PmApiProfilingService(SamlConfiguration config) {
		this.config = config;
		client = new PmApiClient(config);
	}

	PmApiProfilingService(SamlConfiguration config, HttpClient http) {
		this.config = config;
		client = new PmApiClient(config, http);
	}

	@Override
	public SpagoBIUserProfile resolve(SamlIdentity identity) throws Exception {
		PmApiClient.Profile profile = client.resolveIdentity(identity);
		JsonNode authorization = client.get("pm.authorization-url", profile.query, profile.token);
		LocalDate today = LocalDate.now(ZoneId.of("Europe/Rome"));
		SpagoBIUserProfile result = mapAuthorization(authorization, profile.account, config.required("pm.procedure"),
				config.mapping("pm.role-map."), config.mapping("pm.tenant-map."), today);
		Set<String> functions = mapFunctions(profile.functions(),
				result.getAttributes().get("pm_organization").toString(), config.mapping("pm.function-map."),
				config.mapping("pm.access-type-map."));
		result.getAttributes().put("pm_functions", JSON.writeValueAsString(functions));
		profile.complete(result, config.required("pm.procedure"));
		return result;
	}

	public static Set<String> mapFunctions(JsonNode functions, String organization, Map<String, String> functionMapping,
			Map<String, String> accessTypeMapping) {
		if (!functions.isArray()) {
			throw new IllegalArgumentException("Missing PM functions");
		}
		Set<String> allowed = new LinkedHashSet<>();
		for (JsonNode function : functions) {
			String mapped = functionMapping.get(text(function, "codice"));
			if (mapped == null || !function.path("accesso").isArray()) {
				throw new IllegalArgumentException("Unmapped PM function");
			}
			for (JsonNode access : function.path("accesso")) {
				String accessFunctions = accessTypeMapping.get(text(access, "tipoAccesso"));
				if (accessFunctions == null || !access.path("organizzazione").isArray()) {
					throw new IllegalArgumentException("Unmapped PM data access restriction");
				}
				boolean matching = "*".equals(organization) && access.path("organizzazione").isEmpty();
				for (JsonNode org : access.path("organizzazione")) {
					matching |= organization.equals(text(org, "idOrganizzazione"));
				}
				if (matching) {
					Set<String> accessAllowed = Set.of(accessFunctions.split(","));
					for (String name : mapped.split(",")) {
						if (accessAllowed.contains(name)) {
							allowed.add(name);
						}
					}
				}
			}
		}
		if (allowed.isEmpty()) {
			throw new IllegalArgumentException("No mapped PM functionality is enabled");
		}
		return allowed;
	}

	public static SpagoBIUserProfile mapAuthorization(JsonNode response, String account, String procedure,
			Map<String, String> roleMapping, Map<String, String> tenantMapping, LocalDate today) {
		if (!response.path("autorizzato").isBoolean() || !response.path("autorizzato").asBoolean()
				|| !account.equals(text(response, "accountUtente")) || !procedure.equals(text(response, "codiceProcedura"))
				|| !response.path("autorizzazioni").isArray()) {
			throw new IllegalArgumentException("PM access denied");
		}
		Set<String> roles = new LinkedHashSet<>();
		Set<String> organizations = new LinkedHashSet<>();
		String tenant = null;
		if (new java.util.HashSet<>(tenantMapping.values()).size() != tenantMapping.size()) {
			throw new IllegalArgumentException("PM organizations require distinct dedicated tenants");
		}
		for (JsonNode grant : response.path("autorizzazioni")) {
			LocalDate start = LocalDate.parse(text(grant, "dataInizioValidita"));
			LocalDate end = grant.path("dataFineValidita").isNull() ? null : LocalDate.parse(text(grant, "dataFineValidita"));
			if (today.isBefore(start) || (end != null && today.isAfter(end))) {
				continue;
			}
			String role = roleMapping.get(text(grant, "codiceRuolo"));
			String organization = grant.path("idOrganizzazione").isNull() ? "*" : text(grant, "idOrganizzazione");
			String mappedTenant = tenantMapping.get(organization);
			if (role == null || mappedTenant == null || (tenant != null && !tenant.equals(mappedTenant))) {
				throw new IllegalArgumentException("Unmapped or ambiguous PM authorization");
			}
			roles.add(role);
			organizations.add(organization);
			tenant = mappedTenant;
		}
		// Distinct data restrictions cannot silently be flattened into one tenant.
		if (roles.isEmpty() || organizations.size() != 1) {
			throw new IllegalArgumentException("No unambiguous active PM authorization");
		}
		SpagoBIUserProfile result = new SpagoBIUserProfile();
		result.setUserId(account);
		result.setOrganization(tenant);
		result.setRoles(roles.toArray(new String[0]));
		result.setIsSuperadmin(false);
		result.getAttributes().put("pm_organization", organizations.iterator().next());
		return result;
	}

	static HttpResponse.BodySubscriber<byte[]> boundedBody() {
		return PmApiClient.boundedBody();
	}

	private static String text(JsonNode value, String name) {
		JsonNode field = value.path(name);
		if ((!field.isTextual() && !field.isIntegralNumber()) || field.asText().trim().isEmpty()) {
			throw new IllegalArgumentException("Missing PM field: " + name);
		}
		return field.asText().trim();
	}

}
