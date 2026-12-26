package net.mfvpn46.chat2api;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Token/settings storage. Secrets are AES-GCM encrypted with an Android Keystore key. */
final class Store {
    private static final String PREFS = "chat2api";
    private static final String KEY_ALIAS = "chat2api_master";
    private static Context appCtx;

    static synchronized void init(Context ctx) { appCtx = ctx.getApplicationContext(); }

    private static SharedPreferences prefs() {
        return appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey masterKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return (SecretKey) ks.getKey(KEY_ALIAS, null);
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    static void putSecret(String name, String value) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey());
            byte[] iv = cipher.getIV();
            byte[] enc = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            String stored = Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(enc, Base64.NO_WRAP);
            prefs().edit().putString("sec_" + name, stored).apply();
        } catch (Exception e) {
            // Never fall back to plaintext silently for tokens.
            throw new RuntimeException("加密存储失败: " + e.getMessage());
        }
    }

    static String getSecret(String name) {
        String stored = prefs().getString("sec_" + name, null);
        if (stored == null) return null;
        try {
            int sep = stored.indexOf(':');
            byte[] iv = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP);
            byte[] enc = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(enc), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static void removeSecret(String name) { prefs().edit().remove("sec_" + name).apply(); }

    static boolean hasToken(String provider) {
        String t = getSecret("token_" + provider);
        return t != null && !t.isEmpty();
    }

    static String mask(String provider) {
        String t = getSecret("token_" + provider);
        if (t == null || t.isEmpty()) return "未登录";
        return "已登录 ····" + (t.length() > 4 ? t.substring(t.length() - 4) : "");
    }

    static void putBool(String name, boolean v) { prefs().edit().putBoolean(name, v).apply(); }
    static boolean getBool(String name, boolean def) { return prefs().getBoolean(name, def); }
    static void putInt(String name, int v) { prefs().edit().putInt(name, v).apply(); }
    static int getInt(String name, int def) { return prefs().getInt(name, def); }
    static void putStr(String name, String v) { prefs().edit().putString(name, v).apply(); }
    static String getStr(String name, String def) { return prefs().getString(name, def); }

    static synchronized void countRequest(boolean ok) {
        prefs().edit().putInt("req_total", getInt("req_total", 0) + 1)
                .putInt("req_ok", getInt("req_ok", 0) + (ok ? 1 : 0)).apply();
    }

    /** In-memory request log: time/model/status/duration only, never tokens or content. */
    static final List<String> LOG = new ArrayList<>();
    static synchronized void log(String line) {
        LOG.add(0, line);
        while (LOG.size() > 100) LOG.remove(LOG.size() - 1);
    }
    static synchronized List<String> logSnapshot() { return new ArrayList<>(LOG); }
}
