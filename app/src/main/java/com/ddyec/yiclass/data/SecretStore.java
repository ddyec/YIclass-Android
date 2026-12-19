package com.ddyec.yiclass.data;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

public final class SecretStore {
  interface KeyLoader {
    SecretKey load() throws GeneralSecurityException, java.io.IOException;
  }

  private static final Object KEY_LOCK = new Object();
  private static final KeyLoader DEFAULT_LOADER = SecretStore::loadAndroidKeyStoreKey;
  private static volatile KeyLoader keyLoader = DEFAULT_LOADER;
  private static volatile SecretKey cachedKey;

  private final Context context;

  public SecretStore(Context c) {
    context = c.getApplicationContext();
  }

  static void setKeyLoaderForTest(KeyLoader loader) {
    synchronized (KEY_LOCK) {
      keyLoader = loader == null ? DEFAULT_LOADER : loader;
      cachedKey = null;
    }
  }

  static void resetCacheForTest() {
    synchronized (KEY_LOCK) {
      cachedKey = null;
    }
  }

  private static SecretKey loadAndroidKeyStoreKey()
      throws GeneralSecurityException, java.io.IOException {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (!ks.containsAlias("yiclass-api")) {
      KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
      g.init(
          new KeyGenParameterSpec.Builder(
                  "yiclass-api", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .build());
      g.generateKey();
    }
    return (SecretKey) ks.getKey("yiclass-api", null);
  }

  private SecretKey key(boolean forceReload) throws GeneralSecurityException, java.io.IOException {
    SecretKey current = cachedKey;
    if (!forceReload && current != null) {
      return current;
    }
    synchronized (KEY_LOCK) {
      if (!forceReload && cachedKey != null) {
        return cachedKey;
      }
      SecretKey loaded = keyLoader.load();
      cachedKey = loaded;
      return loaded;
    }
  }

  private void saveWithKey(String value, SecretKey secretKey) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, secretKey);
    context
        .getSharedPreferences("secrets", 0)
        .edit()
        .putString(
            "key",
            Base64.encodeToString(
                c.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)), Base64.NO_WRAP))
        .putString("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP))
        .apply();
  }

  private String readWithKey(String encodedValue, String encodedIv, SecretKey secretKey)
      throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(
        Cipher.DECRYPT_MODE,
        secretKey,
        new GCMParameterSpec(128, Base64.decode(encodedIv, Base64.NO_WRAP)));
    return new String(
        c.doFinal(Base64.decode(encodedValue, Base64.NO_WRAP)),
        java.nio.charset.StandardCharsets.UTF_8);
  }

  public void save(String value) throws Exception {
    try {
      saveWithKey(value, key(false));
    } catch (InvalidKeyException | ProviderException e) {
      saveWithKey(value, key(true));
    }
  }

  public String read() throws Exception {
    var p = context.getSharedPreferences("secrets", 0);
    String value = p.getString("key", "");
    if (value.isEmpty()) return "";
    String iv = p.getString("iv", "");
    try {
      return readWithKey(value, iv, key(false));
    } catch (InvalidKeyException | ProviderException e) {
      return readWithKey(value, iv, key(true));
    }
  }
}
