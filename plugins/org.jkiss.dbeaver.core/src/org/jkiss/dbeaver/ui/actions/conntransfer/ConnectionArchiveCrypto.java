/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jkiss.dbeaver.ui.actions.conntransfer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import org.jkiss.code.NotNull;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * NaviEaver: passphrase-based encryption of the portable connection archive.
 * <p>
 * The archive is a JSON envelope: KDF/cipher parameters are stored in clear text (so the file is
 * self-describing), the actual {@code data-sources.json} payload is AES-256-GCM encrypted with a key
 * derived from the user passphrase via PBKDF2-HMAC-SHA256.
 * <p>
 * The compact JSON of the envelope header (everything except the payload) is used as GCM additional
 * authenticated data, so tampering with the KDF parameters makes decryption fail instead of silently
 * weakening the archive.
 * <p>
 * Deliberately does not reuse {@code DefaultValueEncryptor} (AES/CBC, and its
 * {@code makeSecretKeyFromPassword} merely truncates the password to 16 bytes instead of deriving a key)
 * nor the deprecated {@code SecuredPasswordEncrypter} (DES with a hard-coded key).
 */
public class ConnectionArchiveCrypto {

    private static final String KDF_ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final String KEY_ALGORITHM = "AES";

    private static final int KDF_ITERATIONS = 600_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_LENGTH = 16;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private static final Gson COMPACT_GSON = new Gson();
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();

    private ConnectionArchiveCrypto() {
        // Utility class
    }

    /**
     * Encrypts the payload and returns the complete archive text ready to be written to disk.
     *
     * @param connectionCount number of connections in the payload, stored in clear text as a hint
     */
    @NotNull
    public static String encrypt(
        @NotNull byte[] payload,
        @NotNull char[] passphrase,
        @NotNull String createdAt,
        int connectionCount
    ) throws ConnectionArchiveException {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(salt);
        random.nextBytes(iv);

        JsonObject envelope = new JsonObject();
        envelope.addProperty(ConnectionTransferConstants.ATTR_FORMAT, ConnectionTransferConstants.FORMAT_NAME);
        envelope.addProperty(ConnectionTransferConstants.ATTR_VERSION, ConnectionTransferConstants.FORMAT_VERSION);
        envelope.addProperty(ConnectionTransferConstants.ATTR_CREATED_AT, createdAt);
        envelope.addProperty(ConnectionTransferConstants.ATTR_CONNECTION_COUNT, connectionCount);

        JsonObject kdf = new JsonObject();
        kdf.addProperty(ConnectionTransferConstants.ATTR_ALGORITHM, KDF_ALGORITHM);
        kdf.addProperty(ConnectionTransferConstants.ATTR_ITERATIONS, KDF_ITERATIONS);
        kdf.addProperty(ConnectionTransferConstants.ATTR_KEY_BITS, KEY_BITS);
        kdf.addProperty(ConnectionTransferConstants.ATTR_SALT, Base64.getEncoder().encodeToString(salt));
        envelope.add(ConnectionTransferConstants.ATTR_KDF, kdf);

        JsonObject cipherInfo = new JsonObject();
        cipherInfo.addProperty(ConnectionTransferConstants.ATTR_ALGORITHM, CIPHER_ALGORITHM);
        cipherInfo.addProperty(ConnectionTransferConstants.ATTR_TAG_BITS, TAG_BITS);
        cipherInfo.addProperty(ConnectionTransferConstants.ATTR_IV, Base64.getEncoder().encodeToString(iv));
        envelope.add(ConnectionTransferConstants.ATTR_CIPHER, cipherInfo);

        // AAD must be computed before the payload is added
        byte[] aad = COMPACT_GSON.toJson(envelope).getBytes(StandardCharsets.UTF_8);

        SecretKey key = deriveKey(passphrase, salt, KDF_ITERATIONS, KEY_BITS);
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aad);
            byte[] encrypted = cipher.doFinal(payload);
            envelope.addProperty(ConnectionTransferConstants.ATTR_PAYLOAD, Base64.getEncoder().encodeToString(encrypted));
        } catch (GeneralSecurityException e) {
            throw new ConnectionArchiveException("Cannot encrypt connection archive: " + e.getMessage(), e);
        } finally {
            destroyKey(key);
        }
        return PRETTY_GSON.toJson(envelope);
    }

    /**
     * Reads the clear-text part of the archive without decrypting it. Used to validate the file before
     * asking for a passphrase.
     */
    @NotNull
    public static JsonObject readEnvelope(@NotNull String archiveText) throws ConnectionArchiveException {
        JsonObject envelope;
        try {
            envelope = JsonParser.parseString(archiveText).getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException | IllegalArgumentException e) {
            throw new ConnectionArchiveException("This is not a NaviEaver connection archive (invalid file format).");
        }
        if (!envelope.has(ConnectionTransferConstants.ATTR_FORMAT)
            || !ConnectionTransferConstants.FORMAT_NAME.equals(
                envelope.get(ConnectionTransferConstants.ATTR_FORMAT).getAsString())
        ) {
            throw new ConnectionArchiveException("This is not a NaviEaver connection archive (unexpected format marker).");
        }
        int version = envelope.has(ConnectionTransferConstants.ATTR_VERSION)
            ? envelope.get(ConnectionTransferConstants.ATTR_VERSION).getAsInt()
            : 0;
        if (version > ConnectionTransferConstants.FORMAT_VERSION) {
            throw new ConnectionArchiveException(
                "This archive was created by a newer version of NaviEaver (format version " + version +
                    "). Please update NaviEaver to import it.");
        }
        return envelope;
    }

    /**
     * Decrypts the archive payload.
     *
     * @throws ConnectionArchiveException if the passphrase is wrong or the file was modified
     */
    @NotNull
    public static byte[] decrypt(@NotNull String archiveText, @NotNull char[] passphrase) throws ConnectionArchiveException {
        JsonObject envelope = readEnvelope(archiveText);
        if (!envelope.has(ConnectionTransferConstants.ATTR_PAYLOAD)) {
            throw new ConnectionArchiveException("Connection archive is empty (no payload).");
        }

        byte[] encrypted;
        byte[] salt;
        byte[] iv;
        int iterations;
        int keyBits;
        int tagBits;
        try {
            JsonObject kdf = envelope.getAsJsonObject(ConnectionTransferConstants.ATTR_KDF);
            JsonObject cipherInfo = envelope.getAsJsonObject(ConnectionTransferConstants.ATTR_CIPHER);
            salt = Base64.getDecoder().decode(kdf.get(ConnectionTransferConstants.ATTR_SALT).getAsString());
            iterations = kdf.get(ConnectionTransferConstants.ATTR_ITERATIONS).getAsInt();
            keyBits = kdf.get(ConnectionTransferConstants.ATTR_KEY_BITS).getAsInt();
            iv = Base64.getDecoder().decode(cipherInfo.get(ConnectionTransferConstants.ATTR_IV).getAsString());
            tagBits = cipherInfo.get(ConnectionTransferConstants.ATTR_TAG_BITS).getAsInt();
            encrypted = Base64.getDecoder().decode(
                envelope.get(ConnectionTransferConstants.ATTR_PAYLOAD).getAsString());
        } catch (RuntimeException e) {
            throw new ConnectionArchiveException("Connection archive is damaged (invalid header).");
        }

        // Rebuild the AAD exactly as it was computed during encryption
        JsonObject header = envelope.deepCopy();
        header.remove(ConnectionTransferConstants.ATTR_PAYLOAD);
        byte[] aad = COMPACT_GSON.toJson(header).getBytes(StandardCharsets.UTF_8);

        SecretKey key = deriveKey(passphrase, salt, iterations, keyBits);
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(tagBits, iv));
            cipher.updateAAD(aad);
            return cipher.doFinal(encrypted);
        } catch (AEADBadTagException e) {
            throw new ConnectionArchiveException("Wrong passphrase, or the archive file has been modified.");
        } catch (GeneralSecurityException e) {
            throw new ConnectionArchiveException("Cannot decrypt connection archive: " + e.getMessage(), e);
        } finally {
            destroyKey(key);
        }
    }

    @NotNull
    private static SecretKey deriveKey(
        @NotNull char[] passphrase,
        @NotNull byte[] salt,
        int iterations,
        int keyBits
    ) throws ConnectionArchiveException {
        if (iterations <= 0 || keyBits <= 0) {
            throw new ConnectionArchiveException("Connection archive is damaged (invalid key derivation parameters).");
        }
        PBEKeySpec keySpec = new PBEKeySpec(passphrase, salt, iterations, keyBits);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(KDF_ALGORITHM);
            byte[] keyBytes = factory.generateSecret(keySpec).getEncoded();
            try {
                return new SecretKeySpec(keyBytes, KEY_ALGORITHM);
            } finally {
                Arrays.fill(keyBytes, (byte) 0);
            }
        } catch (GeneralSecurityException e) {
            throw new ConnectionArchiveException("Cannot derive encryption key: " + e.getMessage(), e);
        } finally {
            keySpec.clearPassword();
        }
    }

    private static void destroyKey(@NotNull SecretKey key) {
        try {
            key.destroy();
        } catch (Exception e) {
            // SecretKeySpec does not support destroy() - nothing to do
        }
    }
}
