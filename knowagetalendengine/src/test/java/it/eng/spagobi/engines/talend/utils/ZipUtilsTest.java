package it.eng.spagobi.engines.talend.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import it.eng.spagobi.utilities.exceptions.SpagoBIRuntimeException;

public class ZipUtilsTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private int originalSize;

    @Before
    public void setLimit() {
        originalSize = ZipUtils.thresholdSize;
        ZipUtils.thresholdSize = 10;
    }

    @After
    public void restoreLimit() {
        ZipUtils.thresholdSize = originalSize;
    }

    @Test
    public void rejectsCumulativeSizeAcrossEntriesInBothExtractionModes() throws Exception {
        for (boolean skipFirstLevel : new boolean[] { false, true }) {
            File destination = temporaryFolder.newFolder();
            try {
                extract(archive(6), destination, skipFirstLevel);
                fail("Expected the combined entry size to exceed the archive limit");
            } catch (SpagoBIRuntimeException expected) {
                File first = new File(destination, skipFirstLevel ? "first" : "root/first");
                File second = new File(destination, skipFirstLevel ? "second" : "root/second");
                assertEquals(6, first.length());
                assertEquals(0, second.length());
            }
        }
    }

    @Test
    public void acceptsArchiveExactlyAtTheLimitInBothExtractionModes() throws Exception {
        for (boolean skipFirstLevel : new boolean[] { false, true }) {
            File destination = temporaryFolder.newFolder();
            extract(archive(5), destination, skipFirstLevel);
            for (String name : new String[] { "first", "second" }) {
                File extracted = new File(destination, skipFirstLevel ? name : "root/" + name);
                assertArrayEquals(new byte[5], Files.readAllBytes(extracted.toPath()));
            }
        }
    }

    @Test
    public void propagatesDestinationIoErrorsInBothExtractionModes() throws Exception {
        for (boolean skipFirstLevel : new boolean[] { false, true }) {
            try {
                extract(archive(5), temporaryFolder.newFile(), skipFirstLevel);
                fail("Expected extraction failure to propagate");
            } catch (SpagoBIRuntimeException expected) {
                assertTrue(expected.getCause() instanceof IOException);
            }
        }
    }

    @Test
    public void preservesCompressionRatioLimit() throws Exception {
        ZipEntry entry = new ZipEntry("entry");
        entry.setCompressedSize(1);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            ZipUtils.copyInputStream(new ByteArrayInputStream(new byte[5]), output, 0, 0, entry);
            fail("Expected the compression ratio limit to be enforced");
        } catch (SpagoBIRuntimeException expected) {
            assertEquals(0, output.size());
        }
    }

    private File archive(int entrySize) throws IOException {
        File file = temporaryFolder.newFile();
        byte[] content = new byte[entrySize];
        CRC32 crc = new CRC32();
        crc.update(content);
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (String name : new String[] { "root/first", "root/second" }) {
                ZipEntry entry = new ZipEntry(name);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(content.length);
                entry.setCompressedSize(content.length);
                entry.setCrc(crc.getValue());
                output.putNextEntry(entry);
                output.write(content);
                output.closeEntry();
            }
        }
        return file;
    }

    private void extract(File archive, File destination, boolean skipFirstLevel) throws IOException {
        if (skipFirstLevel) {
            ZipUtils.unzipSkipFirstLevel(new ZipFile(archive), destination);
        } else {
            ZipUtils.unzip(new ZipFile(archive), destination);
        }
    }
}
