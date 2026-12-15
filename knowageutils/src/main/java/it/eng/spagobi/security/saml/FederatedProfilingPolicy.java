package it.eng.spagobi.security.saml;

public enum FederatedProfilingPolicy {
	PM_MAPPED("pm"), LOCAL("local"), EXTERNAL_ROLES("external_roles");

	private final String claim;

	FederatedProfilingPolicy(String claim) {
		this.claim = claim;
	}

	public String claim() {
		return claim;
	}
}
