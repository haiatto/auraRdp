package dev.aurardp;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Ciphertext only. Key operations run on the RDP worker, never on the UI thread. */
final class PasswordStore {
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String ALIAS = "dev.aurardp.password.v1";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    interface Keys { SecretKey get(boolean create) throws GeneralSecurityException; }
    private final Keys keys;
    private final SharedPreferences records;

    PasswordStore(Context context) {
        this(context.getSharedPreferences("passwords_v1",Context.MODE_PRIVATE),PasswordStore::deviceKey);
    }
    PasswordStore(SharedPreferences records, Keys keys) {
        this.records = records;
        this.keys = keys;
    }
    static SecretKey deviceKey(boolean create) throws GeneralSecurityException {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        try { store.load(null); }
        catch (java.io.IOException e) { throw new GeneralSecurityException(e); }
        SecretKey key = (SecretKey)store.getKey(ALIAS,null);
        if (key != null) return key;
        if (!create) throw new GeneralSecurityException("No device key");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    static String id(String host, int port, String domain, String user) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String s : new String[]{host.trim().toLowerCase(Locale.ROOT),Integer.toString(port),domain,user}) {
                byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return Base64.getEncoder().encodeToString(hash.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    boolean has(String id) { return id != null && records.contains(id); }
    void remove(String id) { records.edit().remove(id).apply(); }
    boolean any() { return !records.getAll().isEmpty(); }
    void removeAll() { records.edit().clear().apply(); }

    // Prepare before NLA clears the password. Commit only after FreeRDP PostConnect.
    record Pending(String id, String sealed) {}
    Pending prepare(String id, char[] password) throws GeneralSecurityException {
        if (password.length == 0) throw new GeneralSecurityException("Empty password");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, keys.get(true));
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        byte[] iv = cipher.getIV();
        if (iv.length != IV_LENGTH) throw new GeneralSecurityException("Unexpected IV size");
        byte[] plain = new byte[password.length*2];
        try {
            ByteBuffer.wrap(plain).asCharBuffer().put(password);
            byte[] encrypted = cipher.doFinal(plain);
            byte[] data = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
            return new Pending(id,Base64.getEncoder().encodeToString(data));
        } finally { Arrays.fill(plain,(byte)0); }
    }
    void save(Pending pending) {
        records.edit().putString(pending.id(),pending.sealed()).apply();
    }
    char[] load(String id) throws GeneralSecurityException {
        byte[] data;
        try { data = Base64.getDecoder().decode(records.getString(id,"")); }
        catch (IllegalArgumentException e) { throw new GeneralSecurityException(e); }
        if (data.length < IV_LENGTH + 18) throw new GeneralSecurityException("Missing record");
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.DECRYPT_MODE,keys.get(false),new GCMParameterSpec(128,data,0,IV_LENGTH));
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        byte[] plain = cipher.doFinal(data,IV_LENGTH,data.length-IV_LENGTH);
        try {
            char[] result = new char[plain.length/2];
            ByteBuffer.wrap(plain).asCharBuffer().get(result);
            return result;
        } finally { Arrays.fill(plain,(byte)0); }
    }
}
