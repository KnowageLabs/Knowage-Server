package it.eng.spagobi.tools.dataset.utils;

import static it.eng.spagobi.tools.dataset.utils.OracleClobHashSupport.IdentifierQuoting.BACKTICK;
import static it.eng.spagobi.tools.dataset.utils.OracleClobHashSupport.IdentifierQuoting.DOUBLE_QUOTE;
import static it.eng.spagobi.tools.dataset.utils.OracleClobHashSupport.IdentifierQuoting.NONE;
import static it.eng.spagobi.tools.dataset.utils.OracleClobHashSupport.IdentifierQuoting.ORACLE;
import static it.eng.spagobi.tools.dataset.utils.OracleClobHashSupport.IdentifierQuoting.SQL_SERVER;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.sql.Clob;
import java.sql.Connection;

import org.junit.Test;

import it.eng.spagobi.tools.dataset.common.metadata.FieldMetadata;
import it.eng.spagobi.tools.dataset.common.metadata.MetaData;
import it.eng.spagobi.tools.datasource.bo.DataSource;

public class OracleClobHashSupportTest {

	@Test
	public void preservesQualificationAndQuotedCase() {
		assertEquals("reporting.\"Daily.Export\"", ORACLE.table("reporting.\"Daily.Export\""));
		assertEquals("reporting.daily#archive", ORACLE.table("reporting.daily#archive"));
		assertEquals("`daily reports`.`Sales Totals`", BACKTICK.table("`daily reports`.`Sales Totals`"));
		assertEquals("reporting.[Daily.Export]", SQL_SERVER.table("reporting.[Daily.Export]"));
		assertEquals("reporting.daily", NONE.table("reporting.daily"));
		assertEquals("\"Notes.Detail\"", DOUBLE_QUOTE.column("Notes.Detail"));
		assertEquals("\"Notes Detail\"", DOUBLE_QUOTE.column("\"Notes Detail\""));
		assertEquals("`Notes Detail`", BACKTICK.column("Notes Detail"));
	}

	@Test
	public void rejectsInvalidTableReferences() {
		for (String name : new String[] { "reporting..daily", "daily d", "daily.", "\"\"", "\"Daily\" text" }) {
			assertInvalid(() -> DOUBLE_QUOTE.table(name));
		}
		assertInvalid(() -> BACKTICK.table("reporting.daily#archive"));
		assertInvalid(() -> DOUBLE_QUOTE.table("reporting.[Daily.Export]"));
	}

	@Test
	public void rejectsInvalidColumnDelimitersAndEscapeCharacters() {
		assertInvalid(() -> DOUBLE_QUOTE.column("Notes\"Detail"));
		assertInvalid(() -> BACKTICK.column("Notes`Detail"));
		assertInvalid(() -> BACKTICK.column("Notes\\Detail"));
		assertInvalid(() -> DOUBLE_QUOTE.column("Notes\nDetail"));
		assertInvalid(() -> NONE.column("Notes Detail"));
	}

	@Test
	public void rejectsInvalidTableBeforeOpeningProbeConnection() {
		DataSource dataSource = new DataSource() {
			@Override
			public Connection getConnection() {
				throw new AssertionError("Invalid table must be rejected before the probe connects");
			}
		};
		dataSource.setHibDialectClass("org.hibernate.dialect.OracleDialect");
		FieldMetadata clobField = new FieldMetadata();
		clobField.setName("Notes");
		clobField.setType(Clob.class);
		MetaData metadata = new MetaData();
		metadata.addFiedMeta(clobField);

		assertInvalid(() -> OracleClobHashSupport.hasAllHashColumns(dataSource, "reporting..daily", metadata));
	}

	private static void assertInvalid(Runnable renderIdentifier) {
		try {
			renderIdentifier.run();
			fail("Expected invalid identifier to be rejected");
		} catch (IllegalArgumentException expected) {
			// Expected.
		}
	}
}
