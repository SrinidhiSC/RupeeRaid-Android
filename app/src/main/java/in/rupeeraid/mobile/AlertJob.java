package in.rupeeraid.mobile;

import android.Manifest;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public final class AlertJob extends JobService {
    // Account writes, token rotation and background checks share a single ordered queue.
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    // Read-only catalog, detail and search calls run in parallel so they never block list toggles.
    static final ExecutorService READ_IO=Executors.newFixedThreadPool(4);
    // Dedicated pool for parallel shop-ID lookups so READ_IO never blocks on its own subtasks.
    static final ExecutorService LOOKUP_IO=Executors.newFixedThreadPool(3);
    private static final int JOB=8141;
    private static final String CHANNEL="store-price-alerts";
    private volatile int generation;
    static void schedule(Context c,boolean enabled){
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if(!enabled){jobs.cancel(JOB);return;}
        if(jobs.getPendingJob(JOB)==null)jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(c,AlertJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(30*60*1000L,5*60*1000L).build());
    }
    static String label(String mode){
        if(PriceAlerts.LOW.equals(mode))return "Historical low";
        if(PriceAlerts.YEAR_LOW.equals(mode))return "One-year low";
        if(PriceAlerts.QUARTER_LOW.equals(mode))return "Three-month low";
        if(PriceAlerts.STORE_LOW.equals(mode))return "Store historical low";
        return PriceAlerts.TARGET.equals(mode)?"Target price reached":"Price drop";
    }
    static Market.LowPeriod eventPeriod(JSONObject event){
        String raw=event.optString("period");
        if(!raw.isEmpty()){
            try{return Market.LowPeriod.valueOf(raw);}catch(IllegalArgumentException ignored){}
        }
        if(event.optBoolean("nearLow"))return Market.LowPeriod.NEAR_ALL;
        String mode=event.optString("mode");
        if(PriceAlerts.LOW.equals(mode))return Market.LowPeriod.ALL_TIME;
        if(PriceAlerts.YEAR_LOW.equals(mode))return Market.LowPeriod.YEAR;
        if(PriceAlerts.QUARTER_LOW.equals(mode))return Market.LowPeriod.QUARTER;
        return Market.LowPeriod.NONE;
    }
    static String eventTag(JSONObject event){
        Market.LowPeriod period=eventPeriod(event);
        if(period==Market.LowPeriod.ALL_TIME)return "HL";
        if(period==Market.LowPeriod.NEAR_ALL)return "Near HL";
        if(period==Market.LowPeriod.YEAR)return "1Y low";
        if(period==Market.LowPeriod.QUARTER)return "3M low";
        String mode=event.optString("mode");
        if(PriceAlerts.STORE_LOW.equals(mode) || event.optBoolean("storeLow"))return "Store low";
        if(PriceAlerts.TARGET.equals(mode))return "Target";
        return "Price drop";
    }
    static int eventColor(JSONObject event){
        Market.LowPeriod period=eventPeriod(event);
        if(period==Market.LowPeriod.ALL_TIME || period==Market.LowPeriod.NEAR_ALL)return 0xfff43f5e;
        if(period==Market.LowPeriod.YEAR)return 0xff34d399;
        if(period==Market.LowPeriod.QUARTER)return 0xff06b6d4;
        return 0xff34d399;
    }
    private static int tierRank(JSONObject event){
        Market.LowPeriod period=eventPeriod(event);
        if(period==Market.LowPeriod.ALL_TIME)return 4;
        if(period==Market.LowPeriod.NEAR_ALL)return 3;
        if(period==Market.LowPeriod.YEAR)return 2;
        if(period==Market.LowPeriod.QUARTER)return 1;
        return 0;
    }
    static String eventLabel(JSONObject event){
        Market.LowPeriod period=eventPeriod(event);
        if(period==Market.LowPeriod.ALL_TIME)return "Historical low";
        if(period==Market.LowPeriod.NEAR_ALL)return "Near all-time low";
        if(period==Market.LowPeriod.YEAR)return "One-year low";
        if(period==Market.LowPeriod.QUARTER)return "Three-month low";
        if(event.optBoolean("storeLow"))return "Store historical low";
        return label(event.optString("mode"));
    }
    private static CharSequence coloredPrefix(String tag,String rest,int color){
        android.text.SpannableString text=new android.text.SpannableString(tag+rest);
        text.setSpan(new android.text.style.ForegroundColorSpan(color),0,tag.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,tag.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }
    static void deliver(Context c,PriceAlerts alerts) throws Exception{
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Game price alerts",NotificationManager.IMPORTANCE_DEFAULT));
        if(Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
        if(!manager.areNotificationsEnabled())return;
        java.util.List<JSONObject> fresh=new java.util.ArrayList<>();
        java.util.Map<String,String> games=new java.util.LinkedHashMap<>();
        Notification.InboxStyle lines=new Notification.InboxStyle();
        boolean hasNew=false;
        int bestRank=-1,accentColor=0xff10b981;
        for(int i=alerts.inbox.length()-1;i>=0;i--){
            JSONObject event=alerts.inbox.getJSONObject(i);
            if(event.optBoolean("read"))continue;
            hasNew |= !event.optBoolean("delivered");
            int rank=tierRank(event);
            if(rank>bestRank){bestRank=rank;accentColor=eventColor(event);}
            JSONObject game=event.getJSONObject("game");
            String title=Market.text(game,"title");
            boolean firstForGame=games.putIfAbsent(game.getString("id"),title)==null;
            if(firstForGame && games.size()<=6){
                String tag=eventTag(event);
                String storeSuffix=event.optBoolean("storeLow") && !"Store low".equals(tag)?" · S":"";
                lines.addLine(coloredPrefix(tag,storeSuffix+" · "+title+" · "+MarketWidgets.money(event.getLong("amount")),eventColor(event)));
            }
            fresh.add(event);
        }
        if(!hasNew)return;
        JSONObject first=fresh.get(0);
        java.util.List<String> titles=new java.util.ArrayList<>(games.values());
        String summary=String.join(", ",titles.subList(0,Math.min(2,titles.size())));
        if(titles.size()>2)summary+=" and "+(titles.size()-2)+" more";
        Intent view=new Intent(c,MainActivity.class).setAction("in.rupeeraid.mobile.PRICE_ALERT");
        CharSequence heading=titles.size()==1?titles.get(0)+" price alert":titles.get(0)+" and "+(titles.size()-1)
                +(titles.size()==2?" other game are on sale":" other games are on sale");
        if(fresh.size()==1){
            String tag=eventTag(first);
            heading=coloredPrefix(tag," · "+titles.get(0),eventColor(first));
            summary=MarketWidgets.money(first.getLong("amount"))+" at "+Market.text(first,"shop")
                    +(first.optBoolean("storeLow") && !"Store low".equals(tag)?" · Store low":"");
            view.putExtra("alertId",first.getString("id"));
        }
        String batch=java.util.UUID.randomUUID().toString();
        if(games.size()>1)view.putExtra("alertBatch",batch);
        PendingIntent pending=PendingIntent.getActivity(c,JOB,view,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        android.graphics.Bitmap badge=android.graphics.Bitmap.createBitmap(128,128,android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas=new android.graphics.Canvas(badge);
        canvas.drawColor(android.graphics.Color.BLACK);
        android.graphics.drawable.Drawable mark=c.getDrawable(R.drawable.logo_amoled_pitch);
        if(mark!=null){mark.setBounds(8,8,120,120);mark.draw(canvas);}
        if(bestRank>0){
            android.graphics.Paint dot=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            dot.setColor(android.graphics.Color.BLACK);
            canvas.drawCircle(104,104,18,dot);
            dot.setColor(accentColor);
            canvas.drawCircle(104,104,13,dot);
        }
        Notification note=new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.logo_amoled_pitch).setLargeIcon(badge)
            .setColor(accentColor).setContentTitle(heading).setContentText(summary)
            .setStyle(lines.setBigContentTitle(heading).setSummaryText(summary)).setTimeoutAfter(30L*24*60*60*1000)
            .setAutoCancel(true).setContentIntent(pending).build();
        manager.notify(JOB,note);
        for(JSONObject event:fresh)event.put("delivered",true).put("batch",batch);
        alerts.save();
    }
    @Override public boolean onStartJob(JobParameters params){
        final int run=++generation;
        IO.execute(()->{
            boolean retry=false;
            try{
                Vault vault=new Vault(this);PriceAlerts alerts=new PriceAlerts(vault);
                if(run!=generation || vault.read("oauth").isEmpty() || !alerts.monitoring()){if(run==generation)jobFinished(params,false);return;}
                String client=getSharedPreferences("MainActivity",MODE_PRIVATE).getString("clientId","").trim();
                if(client.isEmpty())client=BuildConfig.ITAD_CLIENT_ID;
                MobileApi api=new MobileApi(vault,client,MobileApi::send);
                try{JSONObject prices=api.monitoredPrices(alerts);if(run!=generation)return;
                    alerts.observe(prices,System.currentTimeMillis()/1000);deliver(this,alerts);
                }catch(Exception failure){
                    if(run!=generation)return;
                    alerts.document.put("error",failure instanceof MobileApi.Failure?failure.getMessage():"Price check deferred until a connection is available.");alerts.save();
                    retry=!(failure instanceof MobileApi.Failure) || ((MobileApi.Failure)failure).status>=500;
                }
            }catch(Exception e){retry=true;}
            if(run==generation)jobFinished(params,retry);
        });return true;
    }
    @Override public boolean onStopJob(JobParameters params){generation++;return true;}
}
