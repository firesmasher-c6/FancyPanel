package dev.codestuff.fancypanel.util;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

public class SecretKeyUtil {

    private static final String ALGO = "AES";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;

    private final SecureRandom random = new SecureRandom();
    private final SecretKey key;

    public SecretKeyUtil(File keyFile) {
        this.key = loadOrCreate(keyFile);
    }

    private SecretKey loadOrCreate(File keyFile) {
        try {
            if (keyFile.exists()) {
                byte[] raw = Base64.getDecoder().decode(Files.readString(keyFile.toPath()).trim());
                return new SecretKeySpec(raw, ALGO);
            }
            KeyGenerator generator = KeyGenerator.getInstance(ALGO);
            generator.init(256, random);
            SecretKey generated = generator.generateKey();
            if (!keyFile.getParentFile().exists()) keyFile.getParentFile().mkdirs();
            Files.writeString(keyFile.toPath(), Base64.getEncoder().encodeToString(generated.getEncoded()));
            return generated;
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not load or create fancypanel-secret.key: " + e.getMessage(), e);
        }
    }

    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer buf = ByteBuffer.allocate(iv.length + ciphertext.length);
            buf.put(iv).put(ciphertext);
            return Base64.getEncoder().encodeToString(buf.array());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt password: " + e.getMessage(), e);
        }
    }

    public String decrypt(String encoded) {
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            ByteBuffer buf = ByteBuffer.wrap(all);
            byte[] iv = new byte[IV_BYTES];
            buf.get(iv);
            byte[] ciphertext = new byte[buf.remaining()];
            buf.get(ciphertext);

            Cipher cipher = Cipher.getInstance(TRANSFORM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt password: " + e.getMessage(), e);
        }
    }
}
