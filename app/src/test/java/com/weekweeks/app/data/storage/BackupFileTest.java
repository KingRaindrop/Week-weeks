package com.weekweeks.app.data.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.crypto.BadPaddingException;
import org.junit.Test;

import static org.junit.Assert.*;

public class BackupFileTest {
    private static final String JSON = "{\"title\":\"课程 📚\",\"room\":\"B-202\"}";
    private static final char[] NONE = new char[0];

    @Test public void plainBackupRoundTripsButRejectsDamage() throws Exception {
        byte[] file = BackupFile.encode(JSON, NONE);
        assertFalse(BackupFile.encrypted(file));
        assertEquals(JSON, BackupFile.decode(BackupFile.read(new ByteArrayInputStream(file)), NONE));
        file[file.length - 1] ^= 1;
        assertThrows(IOException.class, () -> BackupFile.decode(file, NONE));
    }

    @Test public void invalidVersionModeAndTruncationAreRejectedBeforeUnlock() throws Exception {
        byte[] file = BackupFile.encode(JSON, NONE);
        assertThrows(IOException.class, () -> BackupFile.encrypted(Arrays.copyOf(file, 5)));
        assertThrows(IOException.class, () -> BackupFile.encrypted(Arrays.copyOf(file, 38)));
        file[5] = 2;
        assertThrows(IOException.class, () -> BackupFile.encrypted(file));
        file[5] = 0;
        file[4]++;
        assertThrows(IOException.class, () -> BackupFile.encrypted(file));
    }

    @Test public void readEnforcesSizeLimitEvenWithoutKnownProviderLength() {
        byte[] tooLarge = new byte[8 * 1024 * 1024 + 1];
        assertThrows(IOException.class, () -> BackupFile.read(new ByteArrayInputStream(tooLarge)));
        assertThrows(IOException.class, () -> BackupFile.encode("", NONE));
    }

    @Test public void protectedBackupRequiresCorrectPasswordAndIntactContent() throws Exception {
        char[] secret = "跨设备密码-üñî-🌙".toCharArray();
        byte[] file = BackupFile.encode(JSON, secret);
        assertTrue(BackupFile.encrypted(file));
        assertEquals(JSON, BackupFile.decode(file, secret));
        assertThrows(BadPaddingException.class, () -> BackupFile.decode(file, "different".toCharArray()));
        file[file.length - 1] ^= 1;
        assertThrows(BadPaddingException.class, () -> BackupFile.decode(file, secret));
    }
}
