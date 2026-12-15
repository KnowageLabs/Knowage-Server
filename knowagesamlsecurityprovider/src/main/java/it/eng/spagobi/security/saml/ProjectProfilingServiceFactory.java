package it.eng.spagobi.security.saml;

import java.util.HashSet;
import java.util.ServiceLoader;
import java.util.Set;

public final class ProjectProfilingServiceFactory {
	private ProjectProfilingServiceFactory() {
	}

	public static boolean supports(String mode) {
		return "pm".equals(mode) || "local".equals(mode) || find(mode, providers()) != null;
	}

	public static ProjectProfilingService create(SamlConfiguration configuration) {
		return create(configuration.profilingMode(), configuration, providers());
	}

	static ProjectProfilingService create(String mode, SamlConfiguration configuration,
			Iterable<ProjectProfilingServiceProvider> providers) {
		if ("pm".equals(mode)) {
			return new PmApiProfilingService(configuration);
		}
		ProjectProfilingServiceProvider provider = find(mode, providers);
		if (provider == null) {
			throw new IllegalStateException("Profiling provider is not installed: " + mode);
		}
		ProjectProfilingService service = provider.create(configuration);
		if (service == null || service.policy() == null || service.policy() == FederatedProfilingPolicy.LOCAL) {
			throw new IllegalStateException("Invalid external profiling policy");
		}
		return service;
	}

	private static Iterable<ProjectProfilingServiceProvider> providers() {
		return ServiceLoader.load(ProjectProfilingServiceProvider.class);
	}

	private static ProjectProfilingServiceProvider find(String mode, Iterable<ProjectProfilingServiceProvider> providers) {
		Set<String> modes = new HashSet<>();
		ProjectProfilingServiceProvider selected = null;
		for (ProjectProfilingServiceProvider provider : providers) {
			String name = provider.mode();
			if (name == null || !name.matches("[a-z][a-z0-9_]{0,63}") || "pm".equals(name) || "local".equals(name)
					|| !modes.add(name)) {
				throw new IllegalStateException("Invalid or duplicate profiling provider");
			}
			if (name.equals(mode)) {
				selected = provider;
			}
		}
		return selected;
	}
}
