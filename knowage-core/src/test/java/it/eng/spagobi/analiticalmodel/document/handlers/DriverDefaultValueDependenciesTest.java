package it.eng.spagobi.analiticalmodel.document.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import org.junit.Test;
import org.junit.runner.RunWith;

import it.eng.spagobi.behaviouralmodel.analyticaldriver.bo.AbstractDriver;
import it.eng.spagobi.behaviouralmodel.analyticaldriver.bo.BIObjectParameter;
import it.eng.spagobi.behaviouralmodel.analyticaldriver.bo.Parameter;
import it.eng.spagobi.behaviouralmodel.lov.bo.ILovDetail;
import it.eng.spagobi.commons.bo.UserProfile;
import it.eng.spagobi.user.UserProfileManager;
import mockit.Mock;
import mockit.MockUp;
import mockit.integration.junit4.JMockit;

@RunWith(JMockit.class)
public class DriverDefaultValueDependenciesTest {

	@Test
	public void resolvesDefaultDependenciesWithoutChangingAdmissibleValueDependencies() {
		new MockUp<UserProfileManager>() {
			@Mock
			public UserProfile getProfile() {
				return new UserProfile("reader", "tenant");
			}
		};
		ILovDetail lov = (ILovDetail) Proxy.newProxyInstance(ILovDetail.class.getClassLoader(),
				new Class<?>[] { ILovDetail.class }, (proxy, method, args) -> {
					if ("getParameterNames".equals(method.getName())) {
						return Collections.singleton("YEAR");
					}
					throw new AssertionError("Unexpected LOV call: " + method.getName());
				});
		new MockUp<AbstractBIResourceRuntime>() {
			@Mock
			public ILovDetail getLovDetailForDefault(AbstractDriver driver) {
				return lov;
			}
		};
		BIObjectParameter year = driver("YEAR", "year");
		BIObjectParameter otherYear = driver("YEAR", "other_year");
		BIObjectParameter comparison = driver("COMPARISON_YEAR", "comparison_year");
		AbstractDriverRuntime<BIObjectParameter> runtime = runtime();

		runtime.initDefaultValueDependencies(comparison, Arrays.asList(year, otherYear, driver("COUNTRY", "country")));

		assertEquals(Arrays.asList("year", "other_year"), runtime.getDefaultValueDependencies());
		assertNull(runtime.getLovDependencies());

		AbstractDriverRuntime<BIObjectParameter> selfReference = runtime();
		selfReference.initDefaultValueDependencies(year, Arrays.asList(year, otherYear));
		assertEquals(Collections.singletonList("other_year"), selfReference.getDefaultValueDependencies());
	}

	@Test
	public void leavesDependenciesEmptyWhenNoDefaultLovIsConfigured() {
		BIObjectParameter comparison = driver("COMPARISON_YEAR", "comparison_year");
		AbstractDriverRuntime<BIObjectParameter> runtime = runtime();

		runtime.initDefaultValueDependencies(comparison, Collections.singletonList(driver("YEAR", "year")));

		assertTrue(runtime.getDefaultValueDependencies().isEmpty());
	}

	private AbstractDriverRuntime<BIObjectParameter> runtime() {
		AbstractDriverRuntime<BIObjectParameter> runtime = new AbstractDriverRuntime<BIObjectParameter>() {
			@Override
			public void initVisualDependencies(BIObjectParameter driver) {
			}

			@Override
			public void initDataDependencies(BIObjectParameter driver) {
			}
		};
		runtime.locale = Locale.ENGLISH;
		return runtime;
	}

	private BIObjectParameter driver(String label, String urlName) {
		Parameter parameter = new Parameter();
		parameter.setLabel(label);
		BIObjectParameter driver = new BIObjectParameter();
		driver.setParameter(parameter);
		driver.setParameterUrlName(urlName);
		return driver;
	}
}
