package it.eng.spagobi.security.saml;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Properties;

import org.junit.Test;

import it.eng.spagobi.services.security.bo.SpagoBIUserProfile;

public class ProjectProfilingServiceFactoryTest {
	@Test
	public void selectsTheInstalledProviderWithoutConstructingAnotherProvider() {
		ProjectProfilingService service = service(FederatedProfilingPolicy.EXTERNAL_ROLES);
		ProjectProfilingServiceProvider selected = provider("external_test", service);
		ProjectProfilingServiceProvider other = new ProjectProfilingServiceProvider() {
			@Override
			public String mode() {
				return "another_test";
			}

			@Override
			public ProjectProfilingService create(SamlConfiguration configuration) {
				throw new AssertionError("Unselected providers must not be constructed");
			}
		};
		assertSame(service, ProjectProfilingServiceFactory.create("external_test", config(), List.of(other, selected)));
	}

	@Test
	public void missingDuplicateOrReservedProvidersNeverFallBack() {
		ProjectProfilingService service = service(FederatedProfilingPolicy.EXTERNAL_ROLES);
		assertThrows(IllegalStateException.class, () -> ProjectProfilingServiceFactory.create("missing", config(), List.of()));
		assertThrows(IllegalStateException.class, () -> ProjectProfilingServiceFactory.create("external_test", config(),
				List.of(provider("external_test", service), provider("external_test", service))));
		assertThrows(IllegalStateException.class, () -> ProjectProfilingServiceFactory.create("external_test", config(),
				List.of(provider("external_test", service), provider("local", service))));
		assertThrows(IllegalStateException.class, () -> ProjectProfilingServiceFactory.create("external_test", config(),
				List.of(provider("external_test", service), provider("pm", service))));
	}

	@Test
	public void externalProvidersCannotImpersonateLocalDatabaseProfiles() {
		for (ProjectProfilingService invalid : new ProjectProfilingService[] { null, service(FederatedProfilingPolicy.LOCAL), service(null) }) {
			assertThrows(IllegalStateException.class, () -> ProjectProfilingServiceFactory.create("external_test", config(),
					List.of(provider("external_test", invalid))));
		}
	}

	private SamlConfiguration config() {
		return new SamlConfiguration(new Properties());
	}

	private ProjectProfilingService service(FederatedProfilingPolicy policy) {
		return new ProjectProfilingService() {
			@Override
			public SpagoBIUserProfile resolve(SamlIdentity identity) {
				throw new AssertionError("Factory must not resolve an identity");
			}

			@Override
			public FederatedProfilingPolicy policy() {
				return policy;
			}
		};
	}

	private ProjectProfilingServiceProvider provider(String mode, ProjectProfilingService service) {
		return new ProjectProfilingServiceProvider() {
			@Override
			public String mode() {
				return mode;
			}

			@Override
			public ProjectProfilingService create(SamlConfiguration configuration) {
				return service;
			}
		};
	}
}
