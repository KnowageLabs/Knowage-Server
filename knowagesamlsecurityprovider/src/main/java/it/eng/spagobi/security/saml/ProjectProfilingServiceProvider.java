package it.eng.spagobi.security.saml;

public interface ProjectProfilingServiceProvider {
	String mode();

	ProjectProfilingService create(SamlConfiguration configuration);
}
