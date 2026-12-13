package in.rupeeraid.mobile;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import org.json.JSONObject;

final class AppUpdate {
    private static final String ORIGIN="https://rupeeraid-updates-staging.rupeeraid-api.workers.dev";
    private static final long MAX_APK_BYTES=25L*1024*1024;
    static final String MIME="application/vnd.android.package-archive";

    static final class Release {
        final String name,checksum;
        final int code;
        final long size;

        Release(JSONObject json) throws Exception {
            if(!BuildConfig.APPLICATION_ID.equals(json.getString("packageName")))throw new IOException("Wrong package");
            name=json.getString("versionName");
            code=json.getInt("versionCode");
            size=json.getLong("size");
            checksum=json.getString("sha256");
            if(code<1 || size<1 || size>MAX_APK_BYTES || !checksum.matches("[0-9a-f]{64}")
                    || !name.matches("[0-9]{1,9}(?:\\.[0-9]{1,9}){0,3}"))throw new IOException("Invalid update manifest");
        }

        boolean isNewerThan(int installed){return code>installed;}
        String description(){return name+" (build "+code+")";}
    }

    static Release latest() throws Exception {
        HttpURLConnection connection=open("/latest.json");
        try {
            if(connection.getResponseCode()!=200)throw new IOException("Update server unavailable");
            try(InputStream in=connection.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] chunk=new byte[1024];
                int count;
                while((count=in.read(chunk))!=-1){
                    if(out.size()+count>8192)throw new IOException("Invalid update manifest");
                    out.write(chunk,0,count);
                }
                return new Release(new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8)));
            }
        }finally{connection.disconnect();}
    }

    static File download(Context context,Release release) throws Exception {
        if(!release.isNewerThan(BuildConfig.VERSION_CODE))throw new IOException("Update is already installed");
        File folder=new File(context.getCacheDir(),"app-updates");
        if(!folder.isDirectory() && !folder.mkdirs())throw new IOException("Cannot create update directory");
        File staging=new File(folder,"pending.apk");
        File apk=new File(folder,"update.apk");
        HttpURLConnection connection=open("/rupeeraid-"+release.code+".apk");
        try {
            if(connection.getResponseCode()!=200)throw new IOException("APK download unavailable");
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            try(InputStream in=connection.getInputStream();FileOutputStream out=new FileOutputStream(staging)){
                byte[] chunk=new byte[32768];
                long size=0;
                int count;
                while((count=in.read(chunk))!=-1){
                    size+=count;
                    if(size>release.size)throw new IOException("APK exceeds expected size");
                    hash.update(chunk,0,count);
                    out.write(chunk,0,count);
                }
                if(size!=release.size || !release.checksum.equals(hex(hash.digest())))throw new IOException("APK checksum mismatch");
            }
            verifyPackage(context,staging,release);
            if(apk.exists() && !apk.delete())throw new IOException("Could not replace previous download");
            if(!staging.renameTo(apk))throw new IOException("Could not save update");
            return apk;
        }finally {
            connection.disconnect();
            if(staging.exists())staging.delete();
        }
    }

    private static HttpURLConnection open(String path) throws IOException {
        HttpURLConnection connection=(HttpURLConnection)new URL(ORIGIN+path).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static void verifyPackage(Context context,File apk,Release release) throws Exception {
        PackageManager packages=context.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo installed=packages.getPackageInfo(context.getPackageName(),flags);
        PackageInfo downloaded=packages.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        if(downloaded==null || !installed.packageName.equals(downloaded.packageName)
                || (Build.VERSION.SDK_INT>=28?downloaded.getLongVersionCode():downloaded.versionCode)!=release.code
                || !release.name.equals(downloaded.versionName))throw new IOException("APK identity mismatch");
        Signature[] expected=signers(installed),actual=signers(downloaded);
        if(expected==null || expected.length==0 || actual==null
                || !new HashSet<>(Arrays.asList(expected)).equals(new HashSet<>(Arrays.asList(actual)))){
            throw new IOException("APK signing certificate mismatch");
        }
    }

    private static Signature[] signers(PackageInfo info) {
        return Build.VERSION.SDK_INT>=28?(info.signingInfo==null?null:info.signingInfo.getApkContentsSigners()):info.signatures;
    }

    private static String hex(byte[] value){
        StringBuilder hex=new StringBuilder(value.length*2);
        for(byte b:value)hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return hex.toString();
    }
}
