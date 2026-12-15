package it.eng.spagobi.security.saml;

import com.auth0.jwt.JWT;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import it.eng.knowage.commons.security.FederatedSessionVerifier;

import it.eng.spagobi.services.common.JWTSsoService;
import it.eng.spagobi.services.common.JWTSsoServiceAlgorithmFactory;

public final class FederatedTokenGuard {
	public static final String SESSION_CLAIM = "kn_saml_sid";
	public static final String TENANT_CLAIM = "kn_saml_tenant";
	public static final String PROFILE_CLAIM = "kn_saml_profile";
	public static final String POLICY_CLAIM = "kn_saml_policy";

	private FederatedTokenGuard() {
	}

	public static boolean isFederated(String token) {
		if (token == null || token.chars().filter(c -> c == '.').count() != 2) {
			return false;
		}
		try {
			return !JWT.decode(token).getClaim(SESSION_CLAIM).isNull();
		} catch (JWTVerificationException e) {
			return false;
		}
	}

	public static void check(String token) {
		if (isFederated(token)) {
			checkDecoded(JWT.require(JWTSsoServiceAlgorithmFactory.getInstance().getAlgorithm())
					.withIssuer(JWTSsoService.KNOWAGE_ISSUER).build().verify(token));
		}
	}

	public static boolean isLocalProfile(String token) {
		if (!isFederated(token)) {
			return false;
		}
		return policy(JWT.decode(token)) == FederatedProfilingPolicy.LOCAL;
	}

	public static boolean allowsSuperadmin(String token) {
		return isFederated(token) && policy(JWT.decode(token)) != FederatedProfilingPolicy.PM_MAPPED;
	}

	public static boolean requiresPmFunctionFilter(String token) {
		return isFederated(token) && policy(JWT.decode(token)) == FederatedProfilingPolicy.PM_MAPPED;
	}

	private static FederatedProfilingPolicy policy(DecodedJWT token) {
		String mode = token.getClaim(PROFILE_CLAIM).asString();
		String value = token.getClaim(POLICY_CLAIM).asString();
		if ((!token.getClaim(PROFILE_CLAIM).isNull() && mode == null) || (!token.getClaim(POLICY_CLAIM).isNull() && value == null)) {
			throw new JWTVerificationException("Invalid federated profiling policy");
		}
		if (mode == null || "pm".equals(mode)) {
			if (value == null || FederatedProfilingPolicy.PM_MAPPED.claim().equals(value)) {
				return FederatedProfilingPolicy.PM_MAPPED;
			}
		} else if ("local".equals(mode)) {
			if (value == null || FederatedProfilingPolicy.LOCAL.claim().equals(value)) {
				return FederatedProfilingPolicy.LOCAL;
			}
		} else if (mode.matches("[a-z][a-z0-9_]{0,63}")) {
			if (FederatedProfilingPolicy.EXTERNAL_ROLES.claim().equals(value)) {
				return FederatedProfilingPolicy.EXTERNAL_ROLES;
			}
			if (FederatedProfilingPolicy.PM_MAPPED.claim().equals(value)) {
				return FederatedProfilingPolicy.PM_MAPPED;
			}
		}
		throw new JWTVerificationException("Invalid federated profiling policy");
	}

	public static void checkDecoded(DecodedJWT token) {
		String sid = token.getClaim(SESSION_CLAIM).asString();
		if (sid == null) {
			if (!token.getClaim(SESSION_CLAIM).isNull()) {
				throw new JWTVerificationException("Invalid federated session claim");
			}
			return;
		}
		policy(token);
		try {
			FederatedSessionVerifier.verify(token.getToken(), sid, token.getIssuer(), token.getExpiresAt());
		} catch (IllegalStateException e) {
			throw new JWTVerificationException("Federated session state unavailable", e);
		}
	}
}
