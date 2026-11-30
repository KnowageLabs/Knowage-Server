package it.eng.spagobi.utilities;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

public final class SecureTempFiles {

	private SecureTempFiles() {
	}

	public static Path createTempFile(String prefix, String suffix) throws IOException {
		Path directory = Paths.get(System.getProperty("java.io.tmpdir"));
		FileStore store = Files.getFileStore(directory);
		try {
			if (store.supportsFileAttributeView("posix")) {
				return Files.createTempFile(directory, prefix, suffix,
						PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
			}
			if (store.supportsFileAttributeView("acl")) {
				UserPrincipal user = directory.getFileSystem().getUserPrincipalLookupService()
						.lookupPrincipalByName(System.getProperty("user.name"));
				AclEntry entry = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(user)
						.setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
				FileAttribute<List<AclEntry>> permissions = new FileAttribute<List<AclEntry>>() {
					@Override
					public String name() {
						return "acl:acl";
					}

					@Override
					public List<AclEntry> value() {
						return Collections.singletonList(entry);
					}
				};
				return Files.createTempFile(directory, prefix, suffix, permissions);
			}
		} catch (UnsupportedOperationException e) {
			throw new IOException("Cannot atomically restrict temporary file permissions", e);
		}
		throw new IOException("Temporary filesystem does not support owner-only file permissions");
	}
}
