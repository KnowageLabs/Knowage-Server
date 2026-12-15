package it.eng.spagobi.security.saml;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Date;
import java.util.Hashtable;

import javax.naming.Context;
import javax.naming.spi.InitialContextFactory;
import javax.sql.DataSource;

import org.hsqldb.jdbc.JDBCDataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.fasterxml.jackson.databind.ObjectMapper;

public class FederatedTokenGuardTest {
	private String originalFactory;
	private String originalDatasource;
	private FederatedSessionStore state;
	private Algorithm algorithm;
	private String sid;
	private DecodedJWT token;

	public static class TestNamingFactory implements InitialContextFactory {
		static DataSource source;

		@Override
		public Context getInitialContext(Hashtable<?, ?> environment) {
			return (Context) Proxy.newProxyInstance(Context.class.getClassLoader(), new Class<?>[] { Context.class },
					(proxy, method, args) -> "lookup".equals(method.getName()) ? source : null);
		}
	}

	@Before
	public void setup() throws Exception {
		originalFactory = System.getProperty(Context.INITIAL_CONTEXT_FACTORY);
		originalDatasource = System.getProperty("knowage.saml.datasource");
		System.setProperty(Context.INITIAL_CONTEXT_FACTORY, TestNamingFactory.class.getName());
		System.setProperty("knowage.saml.datasource", "synthetic-saml-state");
		JDBCDataSource source = new JDBCDataSource();
		source.setUrl("jdbc:hsqldb:mem:" + FederatedSessionStore.randomId());
		source.setUser("SA");
		TestNamingFactory.source = source;
		try (Connection c = source.getConnection(); Statement s = c.createStatement()) {
			s.execute("CREATE TABLE SBI_SAML_STATE (STATE_ID VARCHAR(128) PRIMARY KEY, STATE_KIND VARCHAR(16),"
					+ " SUBJECT_KEY VARCHAR(64), PAYLOAD CLOB, EXPIRES_AT BIGINT, TOKEN_HASH VARCHAR(64), ACTIVE INTEGER)");
		}
		state = new FederatedSessionStore(source);
		algorithm = Algorithm.HMAC256(FederatedSessionStore.randomId());
		sid = FederatedSessionStore.randomId();
		long now = System.currentTimeMillis();
		String encoded = JWT.create().withIssuer("knowage").withExpiresAt(new Date(now + 60000))
				.withClaim(FederatedTokenGuard.SESSION_CLAIM, sid).sign(algorithm);
		token = JWT.require(algorithm).build().verify(encoded);
		state.register(sid, "synthetic-subject", new ObjectMapper().createObjectNode().put("authnInstant", now)
				.put("tokenHash", FederatedSessionStore.digest(encoded)), now + 60000);
	}

	@After
	public void restoreNaming() {
		restore(Context.INITIAL_CONTEXT_FACTORY, originalFactory);
		restore("knowage.saml.datasource", originalDatasource);
		TestNamingFactory.source = null;
	}

	@Test
	public void revocationIsCheckedEvenForAnAlreadyVerifiedOrCachedToken() {
		FederatedTokenGuard.checkDecoded(token);
		FederatedTokenGuard.checkDecoded(token);
		state.revoke(sid);
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(token));
	}

	@Test
	public void anotherValidSignedCredentialCannotReuseTheRegisteredSessionId() {
		String encoded = JWT.create().withIssuer("knowage").withExpiresAt(token.getExpiresAt())
				.withClaim(FederatedTokenGuard.SESSION_CLAIM, sid).withClaim("user_id", "different-user").sign(algorithm);
		DecodedJWT different = JWT.require(algorithm).build().verify(encoded);
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(different));
	}

	@Test
	public void registryOutageFailsClosedButLegacyTokensDoNotRequireFederatedState() {
		TestNamingFactory.source = null;
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(token));
		DecodedJWT legacy = JWT.require(algorithm).build().verify(JWT.create().withClaim("user_id", "technical-user").sign(algorithm));
		FederatedTokenGuard.checkDecoded(legacy);
	}

	@Test
	public void legacyPmAndLocalPoliciesKeepTheirOriginalPermissions() {
		FederatedTokenGuard.checkDecoded(token);
		assertFalse(FederatedTokenGuard.allowsSuperadmin(token.getToken()));
		assertTrue(FederatedTokenGuard.requiresPmFunctionFilter(token.getToken()));
		DecodedJWT local = registeredProfile("local", null);
		FederatedTokenGuard.checkDecoded(local);
		assertTrue(FederatedTokenGuard.isLocalProfile(local.getToken()));
		assertTrue(FederatedTokenGuard.allowsSuperadmin(local.getToken()));
		assertFalse(FederatedTokenGuard.requiresPmFunctionFilter(local.getToken()));
	}

	@Test
	public void registeredExternalRolePolicyIsNotALocalAccountAndRemainsRevocable() {
		DecodedJWT external = registeredProfile("external_test", "external_roles");
		FederatedTokenGuard.checkDecoded(external);
		assertFalse(FederatedTokenGuard.isLocalProfile(external.getToken()));
		assertTrue(FederatedTokenGuard.allowsSuperadmin(external.getToken()));
		assertFalse(FederatedTokenGuard.requiresPmFunctionFilter(external.getToken()));
		state.revoke(sid);
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(external));
	}

	@Test
	public void profilingModesCannotChangeTheirPolicyOrBorrowAnotherSessionsDigest() {
		for (String[] values : new String[][] {
				{ "pm", "external_roles" }, { "local", "external_roles" }, { "external_test", "local" },
				{ "external_test", null }, { "external_test", "unknown" }, { "", "external_roles" } }) {
			DecodedJWT invalid = registeredProfile(values[0], values[1]);
			assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(invalid));
		}
		DecodedJWT pm = registeredProfile("pm", null);
		String altered = JWT.create().withIssuer("knowage").withExpiresAt(pm.getExpiresAt())
				.withClaim(FederatedTokenGuard.SESSION_CLAIM, sid)
				.withClaim(FederatedTokenGuard.PROFILE_CLAIM, "external_test")
				.withClaim(FederatedTokenGuard.POLICY_CLAIM, "external_roles").sign(algorithm);
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.checkDecoded(JWT.require(algorithm).build().verify(altered)));
	}

	private DecodedJWT registeredProfile(String mode, String policy) {
		state.revoke(sid);
		sid = FederatedSessionStore.randomId();
		long now = System.currentTimeMillis();
		com.auth0.jwt.JWTCreator.Builder builder = JWT.create().withIssuer("knowage").withExpiresAt(new Date(now + 60000))
				.withClaim(FederatedTokenGuard.SESSION_CLAIM, sid).withClaim(FederatedTokenGuard.PROFILE_CLAIM, mode);
		if (policy != null) {
			builder.withClaim(FederatedTokenGuard.POLICY_CLAIM, policy);
		}
		String encoded = builder.sign(algorithm);
		state.register(sid, "synthetic-subject", new ObjectMapper().createObjectNode().put("authnInstant", now)
				.put("tokenHash", FederatedSessionStore.digest(encoded)), now + 60000);
		return JWT.require(algorithm).build().verify(encoded);
	}

	@Test
	public void nonStringPolicyClaimsAreNotAcceptedAsProfileMetadata() {
		String mode = JWT.create().withClaim(FederatedTokenGuard.SESSION_CLAIM, sid)
				.withClaim(FederatedTokenGuard.PROFILE_CLAIM, true)
				.withClaim(FederatedTokenGuard.POLICY_CLAIM, "external_roles").sign(algorithm);
		String policy = JWT.create().withClaim(FederatedTokenGuard.SESSION_CLAIM, sid)
				.withClaim(FederatedTokenGuard.PROFILE_CLAIM, "external_test")
				.withClaim(FederatedTokenGuard.POLICY_CLAIM, true).sign(algorithm);
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.allowsSuperadmin(mode));
		assertThrows(JWTVerificationException.class, () -> FederatedTokenGuard.requiresPmFunctionFilter(policy));
	}

	private void restore(String key, String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}
}
