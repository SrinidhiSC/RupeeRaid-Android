package in.rupeeraid.mobile;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Private atomic files encrypted with a non-exportable Android Keystore key. */
final class Vault implements MobileApi.Storage {
    private final Context context;
    private static final String ALIAS = "RupeeRaid.mobile.v1";
    private final PricingRegion region;
    private static volatile SecretKey cachedKey;
    Vault(Context context) {
        this.context = context;
        region = PricingRegion.load(context);
    }
    private String regionalName(String name) {
        switch (name) {
            case "lists": case "discoveryCache": case "snapshot": case "quotes": case "waitPrices": case "collectionPrices":
            case "cacheGeneration": case "priceAlerts": case "searchCache": return region.prefix() + name;
            default: return name.startsWith("guide-") ? region.prefix() + name : name;
        }
    }
    private AtomicFile file(String name) { return new AtomicFile(new File(context.getNoBackupFilesDir(), regionalName(name))); }
    private SecretKey key(boolean create) throws Exception {
        if (cachedKey != null) return cachedKey;
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            if(!create)throw new java.security.KeyStoreException("Encryption key unavailable");
            KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            cachedKey = gen.generateKey();
            return cachedKey;
        }
        cachedKey = (SecretKey)store.getKey(ALIAS, null);
        return cachedKey;
    }
    static final class CredentialUnavailable extends IllegalStateException {
        CredentialUnavailable(Exception cause){super("Cannot read encrypted credentials.",cause);}
    }
    public String read(String name) {
        synchronized(Vault.class){return readFile(name);}
    }
    private String readFile(String name) {
        AtomicFile target=file(name);
        try {
            byte[] data = target.readFully();
            if (data.length < 28) throw new java.security.GeneralSecurityException("Encrypted payload too short.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, data, 0, 12));
            return new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
        } catch (Exception unavailable) {
            if (unavailable instanceof java.security.GeneralSecurityException
                    || unavailable instanceof java.security.ProviderException) cachedKey = null;
            if ("oauth".equals(name) || "personalKey".equals(name)) {
                if (!(unavailable instanceof java.io.FileNotFoundException) || target.getBaseFile().exists())
                    throw new CredentialUnavailable(unavailable);
            }
            return "";
        }
    }
    public void write(String name, String value) throws Exception {
        synchronized(Vault.class){writeFile(name,value);}
    }
    private void writeFile(String name,String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        AtomicFile target = file(name);
        FileOutputStream stream = target.startWrite();
        try {
            stream.write(cipher.getIV());
            stream.write(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
            target.finishWrite(stream);
        } catch (Exception ex) {
            if (ex instanceof java.security.GeneralSecurityException
                    || ex instanceof java.security.ProviderException) cachedKey = null;
            target.failWrite(stream);
            throw ex;
        }
    }
    public void remove(String name) { synchronized(Vault.class){file(name).delete();} }
    void clearRegionalData(){
        File[] files=context.getNoBackupFilesDir().listFiles((dir,name)->name.startsWith("region-") || name.startsWith("guide-") || Arrays.asList("lists","discoveryCache","snapshot","quotes","waitPrices","collectionPrices","priceAlerts","searchCache","cacheGeneration").contains(name));
        if(files!=null)for(File item:files)new AtomicFile(item).delete();
    }
}
