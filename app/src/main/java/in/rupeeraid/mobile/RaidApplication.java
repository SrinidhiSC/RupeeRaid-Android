package in.rupeeraid.mobile;

import android.app.Application;
import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;

public final class RaidApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // Reuse downloaded originals across screen sizes and price refreshes.
        Glide.init(this,new GlideBuilder().setDiskCache(
                new InternalCacheDiskCacheFactory(this,Long.MAX_VALUE)));
    }
}
