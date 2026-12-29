package in.rupeeraid.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UpdateJob extends JobService {
    static final String OPEN="in.rupeeraid.mobile.OPEN_UPDATE";
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final int JOB=37119;
    private static final String CHANNEL="app-updates";

    static void schedule(Context context) {
        if(!BuildConfig.ITAD_STAGING_PROXY || BuildConfig.BETA_BUILD)return;
        JobScheduler jobs=context.getSystemService(JobScheduler.class);
        if(jobs.getPendingJob(JOB)==null){
            jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(context,UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(6L*60*60*1000)
                    .setPersisted(true).build());
        }
    }

    static void checkOnOpen(Context context) {
        if(BuildConfig.ITAD_STAGING_PROXY && !BuildConfig.BETA_BUILD)IO.execute(()->check(context));
    }

    private static void check(Context context) {
        SharedPreferences prefs=context.getSharedPreferences(CHANNEL,MODE_PRIVATE);
        long now=System.currentTimeMillis();
        if(now-prefs.getLong("checkedAt",0)<60*60*1000)return;
        try {
            AppUpdate.Release release=AppUpdate.latest();
            prefs.edit().putLong("checkedAt",now).apply();
            NotificationManager manager=context.getSystemService(NotificationManager.class);
            if(!release.isNewerThan(BuildConfig.VERSION_CODE)){manager.cancel(JOB);return;}
            if(!manager.areNotificationsEnabled() || prefs.getInt("notifiedCode",0)==release.code)return;
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"App updates",NotificationManager.IMPORTANCE_DEFAULT));
            NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
            if(channel.getImportance()==NotificationManager.IMPORTANCE_NONE)return;
            Intent open=new Intent(context,MainActivity.class).setAction(OPEN);
            PendingIntent intent=PendingIntent.getActivity(context,JOB,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            manager.notify(JOB,new Notification.Builder(context,CHANNEL)
                    .setSmallIcon(R.drawable.logo_amoled_pitch)
                    .setContentTitle("RupeeRaid update available").setContentText(release.description()+" · Tap to download")
                    .setAutoCancel(true).setContentIntent(intent).build());
            prefs.edit().putInt("notifiedCode",release.code).apply();
        }catch(Exception unavailable){ /* The next scheduled or foreground check can retry. */ }
    }

    private volatile int generation;
    @Override public boolean onStartJob(JobParameters params) {
        int run=++generation;
        IO.execute(()->{
            if(run!=generation)return;
            if(BuildConfig.ITAD_STAGING_PROXY && !BuildConfig.BETA_BUILD)check(getApplicationContext());
            if(run==generation)jobFinished(params,false);
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {generation++;return false;}
}
