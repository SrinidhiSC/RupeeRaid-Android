package in.rupeeraid.mobile;

import android.app.ActivityManager;
import android.app.Application;
import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;
import com.bumptech.glide.load.engine.cache.MemorySizeCalculator;
import com.bumptech.glide.request.RequestOptions;

public final class RaidApplication extends Application {
    private static final long MAX_DISK_CACHE_BYTES = 100L * 1024 * 1024;

    @Override public void onCreate() {
        super.onCreate();
        ActivityManager am = getSystemService(ActivityManager.class);
        boolean lowRam = am != null && am.isLowRamDevice();
        MemorySizeCalculator calc = new MemorySizeCalculator.Builder(this)
                .setMemoryCacheScreens(lowRam ? 1f : 1.5f)
                .setBitmapPoolScreens(lowRam ? 1f : 1.5f)
                .build();
        GlideBuilder builder = new GlideBuilder()
                .setDiskCache(new InternalCacheDiskCacheFactory(this, MAX_DISK_CACHE_BYTES))
                .setMemoryCache(new LruResourceCache(calc.getMemoryCacheSize()))
                .setBitmapPool(new LruBitmapPool(calc.getBitmapPoolSize()));
        if (lowRam) {
            builder.setDefaultRequestOptions(new RequestOptions().format(DecodeFormat.PREFER_RGB_565));
        }
        // Keep decoded and raw artwork cached within bounded memory and disk limits.
        Glide.init(this, builder);
    }
}
