package it.eng.spagobi.commons.utilities;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import java.util.Map;

import org.junit.Test;

import it.eng.spagobi.commons.bo.Role;
import it.eng.spagobi.commons.dao.IRoleDAO;
import it.eng.spagobi.services.security.bo.SpagoBIUserProfile;
import it.eng.spagobi.services.security.exceptions.SecurityException;

public class UserUtilitiesFederatedAuthorizationTest {
	@Test
	public void trustedExternalAdministrationStillRequiresEveryRoleInItsTenant() throws Exception {
		SpagoBIUserProfile user = profile("external-admin", "/test/reader");
		user.setIsSuperadmin(true);
		UserUtilities.validateFederatedAuthorization(user, true,
				dao(Map.of("external-admin", role("external-admin", "tenant"), "/test/reader", role("/test/reader", "tenant"))));
		assertThrows(SecurityException.class, () -> UserUtilities.validateFederatedAuthorization(user, true,
				dao(Map.of("external-admin", role("external-admin", "tenant")))));
		assertThrows(SecurityException.class, () -> UserUtilities.validateFederatedAuthorization(user, true,
				dao(Map.of("external-admin", role("external-admin", "other"), "/test/reader", role("/test/reader", "tenant")))));
	}

	@Test
	public void mappedPmProfilesCannotGainSuperadminAndExternalProfilesHaveNoFallbackRole() {
		SpagoBIUserProfile user = profile("external-admin");
		user.setIsSuperadmin(true);
		assertThrows(SecurityException.class, () -> UserUtilities.validateFederatedAuthorization(user, false, dao(Map.of())));
		assertThrows(SecurityException.class, () -> UserUtilities.validateFederatedAuthorization(profile(), true, dao(Map.of())));
	}

	private SpagoBIUserProfile profile(String... roles) {
		SpagoBIUserProfile user = new SpagoBIUserProfile();
		user.setOrganization("tenant");
		user.setRoles(roles);
		return user;
	}

	private Role role(String name, String tenant) {
		Role role = new Role();
		role.setName(name);
		role.setOrganization(tenant);
		return role;
	}

	private IRoleDAO dao(Map<String, Role> roles) {
		boolean[] selected = { false };
		return (IRoleDAO) Proxy.newProxyInstance(IRoleDAO.class.getClassLoader(), new Class<?>[] { IRoleDAO.class }, (proxy, method, args) -> {
			if ("setTenant".equals(method.getName())) {
				assertEquals("tenant", args[0]);
				selected[0] = true;
				return null;
			}
			if ("loadByName".equals(method.getName())) {
				assertTrue(selected[0]);
				return roles.get(args[0]);
			}
			throw new AssertionError("Unexpected role DAO operation: " + method.getName());
		});
	}
}
