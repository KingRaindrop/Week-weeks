package com.weekweeks.app.data.storage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Portable container. The mode and version are authenticated along with the content. */
public final class BackupFile {
    private static final byte[] MAGIC = {'W','W','B','K',1};
    private static final int HEADER = MAGIC.length + 1;
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final int SALT = 16, IV = 12;
    private BackupFile() { }

    public static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) >= 0;) {
            if (bytes.size() + n > LIMIT) throw new IOException("Backup too large");
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }

    public static boolean encrypted(byte[] file) throws IOException {
        if (file.length < HEADER || file.length > LIMIT ||
                !Arrays.equals(MAGIC, Arrays.copyOf(file, MAGIC.length)))
            throw new IOException("Unknown backup version");
        int mode = file[MAGIC.length];
        if ((mode != 0 && mode != 1) || file.length <= HEADER + (mode == 1 ? SALT + IV + 16 : 32))
            throw new IOException("Incomplete backup");
        return mode == 1;
    }

    public static byte[] encode(String json, char[] password) throws GeneralSecurityException, IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        if (data.length == 0 || data.length > LIMIT - HEADER - SALT - IV - 16)
            throw new IOException("Invalid size");
        boolean protect = password.length > 0;
        byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).put((byte)(protect ? 1 : 0)).array();
        if (!protect) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(header);
            return ByteBuffer.allocate(HEADER + 32 + data.length).put(header).put(hash.digest(data)).put(data).array();
        }
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT], nonce = new byte[IV];
        random.nextBytes(salt);
        random.nextBytes(nonce);
        byte[] sealed = crypt(Cipher.ENCRYPT_MODE, password, salt, nonce, header, data);
        return ByteBuffer.allocate(HEADER + SALT + IV + sealed.length)
                .put(header).put(salt).put(nonce).put(sealed).array();
    }

    public static String decode(byte[] file, char[] password) throws GeneralSecurityException, IOException {
        boolean protectedFile = encrypted(file);
        ByteBuffer buffer = ByteBuffer.wrap(file);
        byte[] header = new byte[HEADER];
        buffer.get(header);
        byte[] data;
        if (protectedFile) {
            byte[] salt = new byte[SALT], nonce = new byte[IV];
            buffer.get(salt).get(nonce);
            data = crypt(Cipher.DECRYPT_MODE, password, salt, nonce, header,
                    Arrays.copyOfRange(file, buffer.position(), file.length));
        } else {
            byte[] expected = new byte[32];
            buffer.get(expected);
            data = Arrays.copyOfRange(file, buffer.position(), file.length);
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(header);
            if (!MessageDigest.isEqual(expected, hash.digest(data))) throw new IOException("Damaged backup");
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    }

    private static byte[] crypt(int mode, char[] password, byte[] salt, byte[] nonce, byte[] header,
                                byte[] data) throws GeneralSecurityException {
        // The same KDF must be available on every supported phone, including Android 6 and 7.
        PBEKeySpec spec = new PBEKeySpec(password, salt, 1_400_000, 256);
        byte[] key = null;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(header);
            return cipher.doFinal(data);
        } finally {
            spec.clearPassword();
            if (key != null) Arrays.fill(key, (byte)0);
        }
    }
}
