package it.eng.spagobi.utilities;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.Test;

public class SecureTempFilesTest {

	@Test
	public void createsUsableOwnerOnlyFilesWithUniqueNames() throws Exception {
		Path first = SecureTempFiles.createTempFile("secure-temp-test-", ".tmp");
		try {
			Path second = SecureTempFiles.createTempFile("secure-temp-test-", ".tmp");
			try {
				assertFalse(first.equals(second));
				assertTrue(Files.isRegularFile(first));
				assertTrue(first.getFileName().toString().startsWith("secure-temp-test-"));
				Files.write(first, "test".getBytes(StandardCharsets.UTF_8));
				assertEquals("test", new String(Files.readAllBytes(first), StandardCharsets.UTF_8));
				if (Files.getFileStore(first).supportsFileAttributeView("posix")) {
					assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(first));
				} else {
					List<AclEntry> acl = Files.getFileAttributeView(first, AclFileAttributeView.class).getAcl();
					assertEquals(1, acl.size());
					assertEquals(AclEntryType.ALLOW, acl.get(0).type());
					assertEquals(Files.getOwner(first), acl.get(0).principal());
					assertTrue(acl.get(0).flags().isEmpty());
				}
			} finally {
				Files.deleteIfExists(second);
			}
		} finally {
			Files.deleteIfExists(first);
		}
	}
}
