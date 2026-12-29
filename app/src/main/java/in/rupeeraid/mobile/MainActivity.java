package in.rupeeraid.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private final ExecutorService io=AlertJob.IO;
    private final ExecutorService readIo=AlertJob.READ_IO;
    private final Object snapshotLock=new Object();
    private final java.util.Map<String,Long> listMutationSeq=new java.util.HashMap<>();
    private final java.util.Map<String,PendingListChange> pendingListChanges=new java.util.HashMap<>();
    private static final class PendingListChange {
        final String list;
        final JSONObject game;
        final boolean add;
        boolean basePresent;
        JSONObject baseGame;
        PendingListChange(String list,JSONObject game,boolean add,boolean basePresent,JSONObject baseGame){
            this.list=list;this.game=game;this.add=add;this.basePresent=basePresent;this.baseGame=baseGame;
        }
    }
    private static final SecureRandom RANDOM=new SecureRandom();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private Vault vault;
    private MobileApi api;
    private MarketScreen screen;
    private String clientId;
    private Intent deferred;
    private AlertDialog activeUpdateDialog;
    private boolean startingSignIn;
    JSONObject data=new JSONObject(),alertState=new JSONObject();
    String note="";
    boolean signedIn,personal,busy,ready;
    boolean catalogAvailable(){return personal || BuildConfig.ITAD_STAGING_PROXY;}
    boolean manualSync,loadingFirstFeed,storageUnavailable;
    android.content.SharedPreferences accountPrefs(){return getSharedPreferences("MainActivity",MODE_PRIVATE);}
    long backoff;
    private static final long AUTO_RETRY_SECONDS=60,WARNING_RETRY_SECONDS=300,LIBRARY_RETRY_SECONDS=60;
    private long lastAutoAttempt;
    private volatile long lastLibraryAttempt;
    private final java.util.Set<String> inFlightDetailIds=java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private final java.util.Map<String,java.util.List<Consumer<JSONObject>>> inFlightGameSections=new java.util.HashMap<>();
    private final Runnable tick=new Runnable(){
        public void run(){screen.clock();handler.postDelayed(this,1000);}
    };

    private static String resolveClientId(String raw){
        String trimmed=raw==null?"":raw.trim();
        if(!trimmed.isEmpty())return trimmed;
        return BuildConfig.ITAD_CLIENT_ID==null?"":BuildConfig.ITAD_CLIENT_ID.trim();
    }
    private static boolean hasValidOauthToken(String raw){
        if(raw==null || raw.isEmpty())return false;
        try{return !Market.text(new JSONObject(raw),"access_token").isEmpty();}
        catch(Exception ignored){return false;}
    }
    private boolean hasNextSession(){
        try{return !vault.read("nextSession").isEmpty();}
        catch(Exception ignored){return false;}
    }
    private void cancelNotifications(){
        android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
        if(nm!=null)nm.cancelAll();
    }
    private void cancelNotification(String id){
        android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
        if(nm!=null)nm.cancel(id,1);
    }

    static final float[] DISPLAY_SCALES={.85f,.92f,1f,1.08f};
    static final String[] DISPLAY_SCALE_LABELS={"Small (85%)","Compact (92%)","Default (100%)","Large (108%)"};
    static float displayScale(Context context){
        float raw=context.getSharedPreferences("appearance",0).getFloat("displayScale",1f);
        if(Float.isNaN(raw) || Float.isInfinite(raw))return 1f;
        for(float option:DISPLAY_SCALES)if(Math.abs(raw-option)<.001f)return option;
        return 1f;
    }
    static String displayScaleLabel(float scale){
        for(int i=0;i<DISPLAY_SCALES.length;i++)if(Math.abs(scale-DISPLAY_SCALES[i])<.001f)return DISPLAY_SCALE_LABELS[i];
        return DISPLAY_SCALE_LABELS[2];
    }

    @Override protected void attachBaseContext(Context base){
        super.attachBaseContext(base);
        float scale=displayScale(base);
        if(Math.abs(scale-1f)<.001f)return;
        android.content.res.Configuration current=base.getResources().getConfiguration();
        int baseDpi=current.densityDpi>0?current.densityDpi:base.getResources().getDisplayMetrics().densityDpi;
        if(baseDpi<=0)return;
        int newDpi=Math.max(120,Math.round(baseDpi*scale));
        float factor=(float)baseDpi/newDpi;
        android.content.res.Configuration override=new android.content.res.Configuration();
        override.densityDpi=newDpi;
        if(current.screenWidthDp>0)override.screenWidthDp=Math.round(current.screenWidthDp*factor);
        if(current.screenHeightDp>0)override.screenHeightDp=Math.round(current.screenHeightDp*factor);
        if(current.smallestScreenWidthDp>0)override.smallestScreenWidthDp=Math.round(current.smallestScreenWidthDp*factor);
        applyOverrideConfiguration(override);
    }

    @Override public void onCreate(Bundle saved) {
        android.content.SharedPreferences appearance=getSharedPreferences("appearance",0);
        boolean black=appearance.getBoolean("blackCanvas","AMOLED".equals(appearance.getString("theme","Midnight")));
        setTheme(AppTheme.saved(this).style);
        super.onCreate(saved);
        LauncherIcons.select(this,appearance.getString("logo",MarketWidgets.LOGOS[0]));
        MarketWidgets.applyPalette(this,black);
        getWindow().setStatusBarColor(MarketWidgets.BAR);
        getWindow().setNavigationBarColor(MarketWidgets.BAR);
        applyRefreshRate();
        vault=new Vault(this);
        android.content.SharedPreferences legacy=getPreferences(0);
        android.content.SharedPreferences prefs=accountPrefs();
        if(legacy!=prefs){
            android.content.SharedPreferences.Editor migration=prefs.edit();
            boolean migrated=false;
            for(String field:new String[]{"nickname","clientId"})
                if(!prefs.contains(field) && legacy.contains(field)){migration.putString(field,legacy.getString(field,""));migrated=true;}
            if(!prefs.contains("introStep") && legacy.contains("introStep")){migration.putInt("introStep",legacy.getInt("introStep",0));migrated=true;}
            if(migrated)migration.apply();
        }
        clientId=resolveClientId(prefs.getString("clientId",BuildConfig.ITAD_CLIENT_ID));
        api=new MobileApi(vault,clientId,MobileApi::send);
        screen=new MarketScreen(this);
        if(saved!=null)screen.restore(saved);
        restoreAccount();
    }
    void restoreAccount(){
        ready=false;storageUnavailable=false;
        screen.render(false);
        Context app=getApplicationContext();
        io.execute(()->{
            boolean session,key;
            try{
                session=hasValidOauthToken(vault.read("oauth"));
                key=session && !BuildConfig.ITAD_STAGING_PROXY && !vault.read("personalKey").isEmpty();
            }catch(Vault.CredentialUnavailable unavailable){
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    ready=true;storageUnavailable=true;screen.render(false);
                });
                return;
            }
            JSONObject cached=new JSONObject();
            if(session)try{cached=MobileApi.restoreSnapshot(vault.read("snapshot"));}catch(Exception ignored){}
            final JSONObject snapshot=cached,alerts=session?readAlerts():new JSONObject();
            final long accountRetry=BuildConfig.ITAD_STAGING_PROXY?api.cooldownUntil(false):accountPrefs().getLong("backoff",0);
            final long catalogRetry=BuildConfig.ITAD_STAGING_PROXY?api.cooldownUntil(true):accountRetry;
            if(session)AlertJob.schedule(app,alerts.has("universal") || alerts.optJSONObject("rules")!=null && alerts.optJSONObject("rules").length()>0);
            runOnUiThread(()->{
                if(isDestroyed())return;
                data=snapshot;alertState=alerts;signedIn=session;personal=key;ready=true;
                if(key && accountPrefs().getInt("introStep",0)==1)
                    accountPrefs().edit().putInt("introStep",2).apply();
                backoff=accountRetry;catalogBackoff=catalogRetry;
                screen.render(false);
                if(!isFinishing() && !handle(getIntent()) && signedIn){
                    refreshIfExpired();
                    if(screen.showingLibrary())libraryPrices();
                }
            });
        });
    }
    void applyRefreshRate(){
        android.view.Display display=getWindowManager().getDefaultDisplay();
        if(display==null)return;
        float highest=0;
        if(getSharedPreferences("appearance",0).getBoolean("highRefresh",true)){
            android.view.Display.Mode current=display.getMode();
            android.view.Display.Mode[] modes=display.getSupportedModes();
            if(current!=null && modes!=null)for(android.view.Display.Mode mode:modes){
                if(mode.getPhysicalWidth()==current.getPhysicalWidth() && mode.getPhysicalHeight()==current.getPhysicalHeight())
                    highest=Math.max(highest,mode.getRefreshRate());
            }
        }
        android.view.WindowManager.LayoutParams params=getWindow().getAttributes();
        params.preferredRefreshRate=highest;getWindow().setAttributes(params);
    }
    @Override protected void onNewIntent(Intent intent) {super.onNewIntent(intent);setIntent(intent);if(ready && !storageUnavailable)handle(intent);}
    @Override protected void onStart() {super.onStart();UpdateJob.schedule(this);UpdateJob.checkOnOpen(getApplicationContext());screen.resumeSearch();handler.post(tick);if(ready && signedIn){reloadAlerts();refreshIfExpired();}}
    @Override protected void onStop() {screen.pauseSearch();handler.removeCallbacks(tick);super.onStop();}
    @Override protected void onDestroy(){
        if(activeUpdateDialog!=null && activeUpdateDialog.isShowing())activeUpdateDialog.dismiss();
        activeUpdateDialog=null;
        screen.dispose();super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);screen.save(b);}
    @Override public void onBackPressed(){if(!screen.back())super.onBackPressed();}

    static long now(){return System.currentTimeMillis()/1000;}
    private long catalogBackoff;
    long catalogRetryAt(){return BuildConfig.ITAD_STAGING_PROXY?catalogBackoff:backoff;}
    long remaining(){return Math.max(0,backoff-now());}
    static boolean providerPage(Uri uri){
        String host=uri.getHost();
        if(host==null)return false;
        host=host.toLowerCase(java.util.Locale.ROOT);
        return host.equals("isthereanydeal.com") || host.endsWith(".isthereanydeal.com");
    }
    void open(Uri url){
        try{startActivity(new Intent(Intent.ACTION_VIEW,url));}
        catch(ActivityNotFoundException e){notice("Install a browser to open this link.");}
    }
    void notice(String message){note=message;screen.status();}
    private boolean downloadingUpdate;
    private java.io.File pendingUpdate;
    private static final int ALLOW_UPDATE_INSTALL=337;

    void checkForUpdates(){
        if(downloadingUpdate || isFinishing() || isDestroyed())return;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("App updates")
                .setMessage("Checking for a newer RupeeRaid build…").setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(d->{if(activeUpdateDialog==dialog)activeUpdateDialog=null;});
        activeUpdateDialog=dialog;
        dialog.show();
        UpdateJob.IO.execute(()->{
            AppUpdate.Release release;
            try{release=AppUpdate.latest();}
            catch(Exception unavailable){release=null;}
            AppUpdate.Release latest=release;
            runOnUiThread(()->{
                if(isFinishing() || isDestroyed() || !dialog.isShowing())return;
                if(latest==null){dialog.setMessage("Couldn’t check for updates. Try again later.");return;}
                if(!latest.isNewerThan(BuildConfig.VERSION_CODE)){
                    dialog.setMessage("You’re up to date. Installed build "+BuildConfig.VERSION_CODE+".");
                    return;
                }
                dialog.dismiss();
                AlertDialog prompt=new AlertDialog.Builder(this).setTitle("Update available").setMessage("RupeeRaid "+latest.description())
                        .setNegativeButton("Later",null).setPositiveButton("Download",(d,i)->downloadUpdate(latest)).create();
                prompt.setOnDismissListener(d->{if(activeUpdateDialog==prompt)activeUpdateDialog=null;});
                activeUpdateDialog=prompt;
                prompt.show();
            });
        });
    }

    private void downloadUpdate(AppUpdate.Release release){
        if(downloadingUpdate || isFinishing() || isDestroyed())return;
        downloadingUpdate=true;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Downloading RupeeRaid")
                .setMessage("Downloading and verifying the update…").setCancelable(false).create();
        dialog.setOnDismissListener(d->{if(activeUpdateDialog==dialog)activeUpdateDialog=null;});
        activeUpdateDialog=dialog;
        dialog.show();
        Context app=getApplicationContext();
        UpdateJob.IO.execute(()->{
            java.io.File verified;
            try{verified=AppUpdate.download(app,release);}
            catch(Exception failure){verified=null;}
            java.io.File result=verified;
            runOnUiThread(()->{
                downloadingUpdate=false;
                if(isFinishing() || isDestroyed())return;
                if(dialog.isShowing())dialog.dismiss();
                if(result==null){
                    AlertDialog err=new AlertDialog.Builder(this).setTitle("Update unavailable")
                            .setMessage("The download or verification failed. Check for updates and try again.")
                            .setPositiveButton("OK",null).create();
                    err.setOnDismissListener(d->{if(activeUpdateDialog==err)activeUpdateDialog=null;});
                    activeUpdateDialog=err;
                    err.show();
                    return;
                }
                pendingUpdate=result;
                installUpdate();
            });
        });
    }

    private void installUpdate(){
        if(pendingUpdate==null || !pendingUpdate.isFile())return;
        try {
            if(!getPackageManager().canRequestPackageInstalls()){
                new AlertDialog.Builder(this).setTitle("Allow RupeeRaid to install updates")
                        .setMessage("Enable Allow from this source in Android settings. Android will then ask you to confirm the installation.")
                        .setNegativeButton("Later",null).setPositiveButton("Open settings",(d,i)->{
                            try {
                                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:"+getPackageName())),ALLOW_UPDATE_INSTALL);
                            }catch(ActivityNotFoundException unavailable){notice("Android could not open install settings.");}
                        }).show();
                return;
            }
            Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".updates",pendingUpdate);
            startActivity(new Intent(Intent.ACTION_INSTALL_PACKAGE,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        }catch(ActivityNotFoundException | SecurityException unavailable){
            notice("Android could not open the installer.");
        }
    }

    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==ALLOW_UPDATE_INSTALL && getPackageManager().canRequestPackageInstalls())installUpdate();
    }

    private interface Work {JSONObject execute() throws Exception;}
    private void run(Work work,Consumer<JSONObject> done){
        if(busy)return;
        busy=true;note="";screen.status();
        io.execute(()->{
            try{
                JSONObject result=work.execute();
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    busy=false;manualSync=false;done.accept(result);screen.status();resumeCallback();
                });
            }catch(Exception e){
                final boolean stagedSession=e instanceof MobileApi.Failure && ((MobileApi.Failure)e).status==409 && hasNextSession();
                runOnUiThread(()->{
                if(isDestroyed())return;
                busy=false;manualSync=false;loadingFirstFeed=false;
                if(e instanceof MobileApi.Failure){
                    MobileApi.Failure failure=(MobileApi.Failure)e;
                    note=failure.getMessage();
                    if(failure.retry>0)pause(failure.retry,failure.proxy);
                    if(failure.status==401 && signedIn){note="Your session needs attention. Reconnect IsThereAnyDeal in Account. Your saved lists are available.";}
                    if(!isFinishing()){
                        if(failure instanceof MobileApi.Consent && signedIn)permissionDialog(((MobileApi.Consent)failure).scope);
                        if(failure.status==409 && signedIn && stagedSession)switchSessionDialog();
                    }
                }else note="Couldn’t finish syncing. Check your connection. Saved games are still available.";
                screen.render(false);resumeCallback();
            });}
        });
    }
    private void pause(int seconds,boolean proxy){
        long until=now()+seconds;
        if(proxy){catalogBackoff=Math.max(catalogBackoff,until);return;}
        backoff=Math.max(backoff,until);
        accountPrefs().edit().putLong("backoff",backoff).apply();
    }
    private void resumeCallback(){if(!busy && deferred!=null){Intent next=deferred;deferred=null;callback(next);}}
    void refreshIfExpired(){
        long now=now();
        if(!signedIn || busy || remaining()>0)return;
        if(!catalogAvailable() && accountPrefs().getInt("introStep",0)==1)return;
        boolean hasFreshSnapshot=data.optInt("schema")==2 && MobileApi.fresh(data.optLong("saved"),now) &&
                (!BuildConfig.ITAD_STAGING_PROXY || data.optInt("stagingProxy")==2);
        boolean hasWarning=!Market.text(data,"warning").isEmpty();
        if(hasFreshSnapshot && !hasWarning)return;
        long minInterval=(hasFreshSnapshot && hasWarning)?WARNING_RETRY_SECONDS:AUTO_RETRY_SECONDS;
        if(now-lastAutoAttempt<minInterval)return;
        lastAutoAttempt=now;
        refresh();
    }
    void manualRefresh(){
        if(busy)return;
        if(remaining()>0){notice("Refresh available in "+remaining()+" seconds.");return;}
        lastLibraryAttempt=0;
        refresh(true);
    }
    private void refresh(){ refresh(false); }
    private void refresh(boolean force){
        if(!signedIn || busy || remaining()>0)return;
        manualSync=force;
        loadingFirstFeed=data.optLong("saved")==0;
        final JSONObject previous=data;
        final boolean refreshLibrary=force && screen.showingLibrary();
        run(()->{
            if(force)api.beginRefresh();
            JSONObject snapshot=api.dashboard();
            // Keep the prior quotes for editions still owned when a dashboard refresh only returns membership.
            JSONArray previousLibrary;
            long previousLibrarySaved;
            synchronized(snapshotLock){
                previousLibrary=previous.optJSONArray("library");
                previousLibrarySaved=previous.optLong("librarySaved");
            }
            java.util.Map<String,JSONArray> cachedLibrary=new java.util.HashMap<>();
            for(JSONObject game:Market.objects(previousLibrary))
                cachedLibrary.put(game.getString("id"),game.optJSONArray("offers"));
            for(JSONObject game:Market.objects(snapshot.optJSONArray("library"))){
                JSONArray prior=cachedLibrary.get(game.getString("id"));
                JSONArray currentOffers=game.optJSONArray("offers");
                if(prior!=null && prior.length()>0 && (currentOffers==null || currentOffers.length()==0))game.put("offers",prior);
            }
            // Defer full library pagination on manual refresh unless the user is viewing Library.
            snapshot.put("librarySaved",force?0:previousLibrarySaved);
            if(refreshLibrary && Market.text(snapshot,"warning").isEmpty()) {
                try {
                    long ts=now();
                    lastLibraryAttempt=ts;
                    snapshot.put("library",api.library(snapshot.getJSONArray("library"))).put("librarySaved",ts);
                } catch (java.io.IOException unavailable) {
                    snapshot.put("warning","Library prices could not be updated.");
                    if(unavailable instanceof MobileApi.Failure)snapshot.put("retryAfter",((MobileApi.Failure)unavailable).retry);
                }
            }
            vault.write("snapshot",snapshot.toString());
            PriceAlerts alerts=new PriceAlerts(vault);
            JSONObject universal=alerts.document.optJSONObject("universal");
            if(universal!=null && universal.optBoolean("enabled") && snapshot.has("wishlist") && Market.text(snapshot,"warning").isEmpty())
                alerts.reconcileUniversal(snapshot.optJSONArray("wishlist"));
            if(alerts.rules.length()>0 && Market.text(snapshot,"warning").isEmpty()){
                JSONObject prices=new JSONObject();
                for(String section:new String[]{"deals","trending","wishlist"})for(JSONObject g:Market.objects(snapshot.optJSONArray(section))){
                    JSONArray offers=g.optJSONArray("offers");
                    if(offers!=null && offers.length()>0)prices.put(g.getString("id"),offers);
                }
                // A discovery row can contain only the headline deal. Compare complete store lists only.
                JSONObject complete=new JSONObject();
                for(JSONObject g:Market.objects(snapshot.optJSONArray("wishlist")))complete.put(g.getString("id"),g.optJSONArray("offers"));
                if(snapshot.optBoolean("personal"))complete=prices;
                alerts.observe(complete,now());AlertJob.deliver(this,alerts);
            }
            return snapshot;
        },snapshot->{
            loadingFirstFeed=false;
            applyPendingListChanges(snapshot);
            data=snapshot;note=Market.text(data,"warning");
            int retry=data.optInt("retryAfter");if(retry>0)pause(retry,data.optBoolean("proxyRetry"));
            if(force)screen.refreshDetails();
            screen.updated();if(force)screen.refreshSelectedPrices();reloadAlerts();
        });
        if(loadingFirstFeed)screen.render(false);
    }
    void libraryPrices(){
        JSONArray collection=data.optJSONArray("library");
        long now=now();
        if(busy || backoff>now || collection==null || collection.length()==0 || MobileApi.fresh(data.optLong("librarySaved"),now)
                || now-lastLibraryAttempt<LIBRARY_RETRY_SECONDS)return;
        lastLibraryAttempt=now;
        final JSONObject snapshot=data;
        run(()->{
            JSONObject updated=shallowSnapshot(snapshot).put("library",api.library(collection)).put("librarySaved",now());
            vault.write("snapshot",updated.toString());return updated;
        },updated->{applyPendingListChanges(updated);data=updated;screen.render(false);});
    }
    void detailPrices(JSONObject game){
        if(!catalogAvailable() || catalogRetryAt()>now())return;
        String id=Market.text(game,"id");
        if(id.isEmpty() || !inFlightDetailIds.add(id))return;
        readIo.execute(()->{
            try{
                if(isDestroyed() || !signedIn)return;
                JSONObject item=api.detailPrices(game);
                runOnUiThread(()->{if(!isDestroyed() && signedIn)screen.detailResult(item);});
            }catch(Exception ex){
                runOnUiThread(()->{if(!isDestroyed())screen.offerError(game,ex instanceof MobileApi.Failure?ex.getMessage():"Couldn’t refresh offers. Showing saved prices.");});
            }finally{
                inFlightDetailIds.remove(id);
            }
        });
    }
    void gameSection(JSONObject game,String tab,Consumer<JSONObject> done){
        final String id=Market.text(game,"id");
        final String sectionKey=id+":"+tab;
        if(!id.isEmpty())synchronized(inFlightGameSections){
            java.util.List<Consumer<JSONObject>> waiters=inFlightGameSections.get(sectionKey);
            if(waiters!=null){waiters.add(done);return;}
            waiters=new java.util.ArrayList<>();
            waiters.add(done);
            inFlightGameSections.put(sectionKey,waiters);
        }
        readIo.execute(()->{
            JSONObject page=null;
            try{
                if(isDestroyed() || !signedIn)return;
                try{page=new GameCatalog(api,vault).load(game,tab);}
                catch(Exception e){page=new JSONObject();try{page.put("message","Couldn’t read this game’s details.");}catch(Exception ignored){}}
            }finally{
                final JSONObject result=page;
                java.util.List<Consumer<JSONObject>> waiters;
                if(!id.isEmpty())synchronized(inFlightGameSections){
                    waiters=inFlightGameSections.remove(sectionKey);
                }else{
                    waiters=java.util.Collections.singletonList(done);
                }
                if(result!=null && waiters!=null && !waiters.isEmpty()){
                    runOnUiThread(()->{
                        if(!isDestroyed() && signedIn)for(Consumer<JSONObject> cb:waiters)cb.accept(result);
                    });
                }
            }
        });
    }
    void editGameNote(JSONObject game){
        String id=Market.text(game,"id");
        run(()->api.gameNote(id),result->{
            if(isFinishing() || isDestroyed())return;
            EditText input=new EditText(this);input.setMinLines(2);input.setMaxLines(7);input.setHint("Your note about this game");
            input.setText(Market.text(result,"note"));input.setSelection(input.length());
            LinearLayout frame=new LinearLayout(this);int pad=(int)(20*getResources().getDisplayMetrics().density);frame.setPadding(pad,0,pad,0);
            frame.addView(input,new LinearLayout.LayoutParams(-1,-2));
            AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Your ITAD note").setView(frame).setNegativeButton("Cancel",null);
            if(result.optBoolean("cached"))dialog.setMessage("Showing the note last saved on this phone.");
            dialog.setPositiveButton("Save",(d,i)->{
                String value=input.getText().toString().trim();
                if(value.equals(result.optString("note")))return;
                run(()->{api.writeNote(id,value);return new JSONObject();},ok->notice(value.isEmpty()?"Your note was removed.":"Your note was saved on IsThereAnyDeal."));
            }).show();
        });
    }
    void onlineSearch(String term,java.util.function.BooleanSupplier current,java.util.function.BiConsumer<JSONArray,String> partial,java.util.function.BiConsumer<JSONArray,String> done,Runnable onFinish){
        if(term==null || TitleIndex.words(term).length()<2){
            runOnUiThread(()->{if(!isDestroyed()){done.accept(new JSONArray(),"");onFinish.run();}});
            return;
        }
        readIo.execute(()->{
            try{
                if(!current.getAsBoolean())return;
                JSONArray cached=api.cachedSearch(term);
                if(cached!=null){
                    final JSONArray hit=cached;
                    runOnUiThread(()->{if(!isDestroyed())done.accept(hit,"");});
                    return;
                }
                JSONArray titles=api.searchTitles(term);
                if(!current.getAsBoolean())return;
                JSONArray preliminary=new JSONArray();
                for(JSONObject game:Market.objects(titles))if(Market.pcEdition(game))preliminary.put(game);
                final JSONArray firstPass=preliminary;
                runOnUiThread(()->{if(!isDestroyed() && current.getAsBoolean())partial.accept(firstPass,"Checking prices…");});

                JSONArray priced=api.priceCatalog(titles);
                if(!current.getAsBoolean())return;
                JSONArray pricedPreliminary=new JSONArray();
                for(JSONObject game:Market.objects(priced))if(Market.pcEdition(game))pricedPreliminary.put(game);
                final JSONArray secondPass=pricedPreliminary;
                runOnUiThread(()->{if(!isDestroyed() && current.getAsBoolean())partial.accept(secondPass,"");});

                JSONArray filtered=api.filterPcSearchParallel(term,priced,AlertJob.LOOKUP_IO);
                if(!current.getAsBoolean())return;
                final JSONArray finalResult=filtered;
                runOnUiThread(()->{if(!isDestroyed())done.accept(finalResult,"");});
            }catch(MobileApi.Failure e){
                final String message=e.getMessage();
                final boolean rateLimited=e.status==429;
                final int retry=e.retry;
                final boolean proxy=e.proxy;
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    if(rateLimited)pause(retry,proxy);
                    done.accept(null,message);
                });
            }catch(Exception e){
                runOnUiThread(()->{if(!isDestroyed())done.accept(null,"Catalog offline · showing saved matches");});
            }finally{
                runOnUiThread(()->{if(!isDestroyed())onFinish.run();});
            }
        });
    }
    void changeRegion(String country) {
        if (country.equals(PricingRegion.current.country)) return;
        if (busy) { notice("Wait for the current sync to finish."); return; }
        Context app = getApplicationContext();
        run(() -> {
            PricingRegion region = api.resolveRegion(country);
            region.save(app);
            cancelNotifications();
            return new JSONObject();
        }, ignored -> recreate());
    }

    void clearArtwork() { clearArtwork(null); }

    void clearArtwork(Runnable onCleared) {
        com.bumptech.glide.Glide glide = com.bumptech.glide.Glide.get(this);
        glide.clearMemory();
        io.execute(() -> {
            glide.clearDiskCache();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                notice("Image cache cleared.");
                if (onCleared != null) onCleared.run();
            });
        });
    }

    void readImageCacheSize(java.util.function.Consumer<Long> callback) {
        Context app = getApplicationContext();
        readIo.execute(() -> {
            long bytes = directorySize(com.bumptech.glide.Glide.getPhotoCacheDir(app));
            runOnUiThread(() -> { if (!isDestroyed()) callback.accept(bytes); });
        });
    }

    private static long directorySize(java.io.File dir) {
        if (dir == null || !dir.exists()) return 0;
        java.io.File[] children = dir.listFiles();
        if (children == null) return dir.isFile() ? dir.length() : 0;
        long total = 0;
        for (java.io.File child : children) {
            total += child.isDirectory() ? directorySize(child) : child.length();
        }
        return total;
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.ROOT, "%.1f MB", mb);
        return String.format(java.util.Locale.ROOT, "%.2f GB", mb / 1024.0);
    }

    void editKey(){
        if(busy)return;
        input("Personal IsThereAnyDeal API key","",true,key->{if(!key.trim().isEmpty())setKey(key.trim());});
    }
    void setKey(String value){
        run(()->{
            api.setKey(value);
            return new JSONObject();
        },ignored->{
            personal=!value.isEmpty();
            if(personal && accountPrefs().getInt("introStep",0)==1)
                accountPrefs().edit().putInt("introStep",2).apply();
            screen.keyChanged();
            if(personal && backoff<=now())refresh();
            else notice(personal?"Personal key saved.":"Personal key removed.");
        });
    }
    private JSONObject shallowSnapshot(JSONObject source) throws Exception {
        synchronized(snapshotLock){
            JSONObject copy=new JSONObject();
            for(java.util.Iterator<String> it=source.keys();it.hasNext();){
                String key=it.next();
                copy.put(key,source.get(key));
            }
            return copy;
        }
    }
    private JSONArray updatedListArray(JSONArray current,JSONObject game,boolean add) throws Exception {
        JSONArray next=new JSONArray();
        String id=game.getString("id");
        for(JSONObject item:Market.objects(current))if(!id.equals(item.optString("id")))next.put(item);
        if(add)next.put(game);
        return next;
    }
    private JSONObject findInList(JSONObject target,String list,String id){
        for(JSONObject item:Market.objects(target.optJSONArray(list)))if(id.equals(item.optString("id")))return item;
        return null;
    }
    private void replaceListSection(JSONObject target,String list,JSONObject game,boolean add) throws Exception {
        synchronized(snapshotLock){
            target.put(list,updatedListArray(target.optJSONArray(list),game,add));
        }
    }
    private void applyPendingListChanges(JSONObject snapshot){
        java.util.List<PendingListChange> changes;
        synchronized(listMutationSeq){
            changes=new java.util.ArrayList<>(pendingListChanges.values());
        }
        for(PendingListChange change:changes){
            try{replaceListSection(snapshot,change.list,change.game,change.add);}catch(Exception ignored){}
        }
    }
    void changeList(JSONObject game,String list,boolean add){
        if(backoff>now()){notice("Try again after the provider’s rate-limit window.");return;}
        final String id=Market.text(game,"id");
        if(id.isEmpty())return;
        final String key=list+":"+id;
        final JSONObject previous=findInList(data,list,id);
        final long seq;
        final PendingListChange currentPending;
        synchronized(listMutationSeq){
            PendingListChange existing=pendingListChanges.get(key);
            boolean basePresent=existing!=null?existing.basePresent:(previous!=null);
            JSONObject baseGame=existing!=null?existing.baseGame:previous;
            seq=listMutationSeq.getOrDefault(key,0L)+1L;
            listMutationSeq.put(key,seq);
            currentPending=new PendingListChange(list,game,add,basePresent,baseGame);
            pendingListChanges.put(key,currentPending);
        }
        try{replaceListSection(data,list,game,add);}catch(Exception ignored){}
        note="";
        screen.listUpdated(id);
        Context app=getApplicationContext();
        io.execute(()->{
            synchronized(listMutationSeq){
                if(listMutationSeq.getOrDefault(key,0L)!=seq)return;
            }
            try{
                api.changeList(list,id,add);
                JSONObject snapshotToSave=updateList(data,game,list,add);
                if(list.equals("wishlist")){
                    PriceAlerts alerts=new PriceAlerts(vault);
                    JSONObject universal=alerts.document.optJSONObject("universal");
                    if(universal!=null && universal.optBoolean("enabled"))
                        alerts.reconcileUniversal(snapshotToSave.optJSONArray("wishlist"));
                    if(!add && !api.hasCatalogAccess() && alerts.rules.has(id))alerts.disable(id);
                    AlertJob.schedule(app,alerts.monitoring());
                }
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    boolean latest;
                    synchronized(listMutationSeq){
                        PendingListChange active=pendingListChanges.get(key);
                        if(active!=null){
                            active.basePresent=add;
                            active.baseGame=add?game:null;
                        }
                        latest=listMutationSeq.getOrDefault(key,0L)==seq;
                        if(latest)pendingListChanges.remove(key);
                    }
                    if(latest){
                        note="Your IsThereAnyDeal list was updated.";
                        screen.status();
                        if(list.equals("wishlist"))reloadAlerts();
                    }
                });
            }catch(Exception e){
                final boolean stagedSession=e instanceof MobileApi.Failure && ((MobileApi.Failure)e).status==409 && hasNextSession();
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    boolean latest,restorePresent=false;
                    JSONObject restoreGame=null;
                    synchronized(listMutationSeq){
                        PendingListChange active=pendingListChanges.get(key);
                        latest=listMutationSeq.getOrDefault(key,0L)==seq;
                        if(latest){
                            restorePresent=active!=null?active.basePresent:!add;
                            restoreGame=active!=null && active.baseGame!=null?active.baseGame:game;
                            pendingListChanges.remove(key);
                        }
                    }
                    if(latest){
                        try{replaceListSection(data,list,restoreGame!=null?restoreGame:game,restorePresent);}catch(Exception ignored){}
                        if(e instanceof MobileApi.Failure){
                            MobileApi.Failure failure=(MobileApi.Failure)e;
                            note=failure.getMessage();
                            if(failure.retry>0)pause(failure.retry,failure.proxy);
                            if(failure.status==401 && signedIn)note="Your session needs attention. Reconnect IsThereAnyDeal in Account. Your saved lists are available.";
                            if(!isFinishing()){
                                if(failure instanceof MobileApi.Consent && signedIn)permissionDialog(((MobileApi.Consent)failure).scope);
                                if(failure.status==409 && signedIn && stagedSession)switchSessionDialog();
                            }
                        }else note="Couldn’t update your IsThereAnyDeal list. Changes were reverted.";
                        screen.listUpdated(id);
                    }
                });
            }
        });
    }
    private JSONObject updateList(JSONObject current,JSONObject game,String list,boolean add) throws Exception{
        JSONObject updated=shallowSnapshot(current);
        updated.put(list,updatedListArray(updated.optJSONArray(list),game,add));
        vault.write("snapshot",updated.toString());
        return updated;
    }
    private JSONObject readAlerts(){
        try{
            PriceAlerts alerts=new PriceAlerts(vault);
            if(alerts.unread()>0 && !vault.read("oauth").isEmpty()){
                try{AlertJob.deliver(this,alerts);}catch(Exception ignored){/* The device inbox still holds the event. */}
            }
            return alerts.document;
        }catch(Exception e){return new JSONObject();}
    }
    void reloadAlerts(){
        io.execute(()->{
            JSONObject next=readAlerts();
            String nextJson=next.toString();
            runOnUiThread(()->{
                if(!isDestroyed() && signedIn && !nextJson.equals(alertState.toString())){alertState=next;screen.render(false);}
            });
        });
    }
    JSONObject rule(String id){JSONObject rules=alertState.optJSONObject("rules");return rules==null?null:rules.optJSONObject(id);}
    JSONObject gameRule(String id) {
        JSONObject rule = rule(id);
        return PriceAlerts.gameSpecific(rule) ? rule : null;
    }
    boolean needsWaitlist(JSONObject game){return !catalogAvailable() && !Market.contains(data.optJSONArray("wishlist"),Market.text(game,"id"));}
    void saveAlert(JSONObject game,String mode,JSONArray shops,long target){
        final JSONObject current=data;final boolean add=needsWaitlist(game);
        run(()->{
            JSONObject updated=current;
            if(add){api.changeList("wishlist",game.getString("id"),true);updated=updateList(current,game,"wishlist",true);}
            PriceAlerts alerts=new PriceAlerts(vault);alerts.configure(game,mode,shops,target);
            if(current.optLong("saved")+300>=now() && game.optJSONArray("offers")!=null)
                alerts.observe(new JSONObject().put(game.getString("id"),game.getJSONArray("offers")),now());
            AlertJob.schedule(this,true);
            return new JSONObject().put("snapshot",updated).put("alerts",alerts.document);
        },result->{
            JSONObject updatedSnapshot=result.optJSONObject("snapshot");
            if(updatedSnapshot!=null){applyPendingListChanges(updatedSnapshot);data=updatedSnapshot;}
            alertState=result.optJSONObject("alerts");note="Price alert saved.";screen.render(false);
            if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},82);
        });
    }
    void disableAlert(String id){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.clearGameRule(id,data.optJSONArray("wishlist"));AlertJob.schedule(this,alerts.monitoring());return alerts.document;},
            result->{alertState=result;note="Price alert turned off.";screen.render(false);});
    }
    void saveUniversalAlert(String mode,JSONArray shops){
        final JSONArray wishlist=data.optJSONArray("wishlist");
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.configureUniversal(wishlist,mode,shops);
            AlertJob.schedule(this,alerts.monitoring());return alerts.document;},result->{
            alertState=result;note="Wishlist-wide alert saved for "+(wishlist==null?0:wishlist.length())+" games.";screen.render(false);
            if(android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},82);
        });
    }
    void disableUniversalAlert(){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.disableUniversal();AlertJob.schedule(this,alerts.rules.length()>0);return alerts.document;},
            result->{alertState=result;note="Wishlist-wide alert turned off. Game-specific alerts remain active.";screen.render(false);});
    }
    void checkAlerts(){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.observe(api.monitoredPrices(alerts),now());AlertJob.deliver(this,alerts);return alerts.document;},
            result->{alertState=result;note="Selected stores checked.";screen.render(false);});
    }
    void readInbox(){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.markRead();return alerts.document;},
            result->{alertState=result;cancelNotifications();screen.render(false);});
    }
    void clearInbox(){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.clearInbox();return alerts.document;},
            result->{alertState=result;cancelNotifications();note="Alert history cleared.";screen.render(false);});
    }
    void removeAlertEvent(String id){
        run(()->{PriceAlerts alerts=new PriceAlerts(vault);alerts.removeEvent(id);return alerts.document;},
            result->{alertState=result;cancelNotification(id);note="Alert removed.";screen.render(false);});
    }
    void markEventRead(String id){
        io.execute(()->{
            try{
                PriceAlerts alerts=new PriceAlerts(vault);
                if(!alerts.markEventRead(id))return;
                JSONObject updated=alerts.document;
                runOnUiThread(()->{
                    if(!isDestroyed() && signedIn){
                        alertState=updated;
                        cancelNotification(id);
                        screen.render(false);
                    }
                });
            }catch(Exception ignored){}
        });
    }
    void openEvent(String id){
        run(()->{
            PriceAlerts alerts=new PriceAlerts(vault);
            for(JSONObject event:Market.objects(alerts.inbox))if(event.optString("id").equals(id)){
                event.put("read",true);alerts.save();return new JSONObject().put("alerts",alerts.document).put("game",event.getJSONObject("game"));
            }
            return new JSONObject().put("alerts",alerts.document);
        },result->{
            alertState=result.optJSONObject("alerts");cancelNotification(id);
            screen.go("alerts");JSONObject game=result.optJSONObject("game");if(game!=null)screen.openRelated(game);
        });
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==82 && results.length>0 && results[0]!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            notice("Alerts will appear in your RupeeRaid inbox. Enable Android notifications to see them on your phone’s lock screen.");
        else if(request==82 && signedIn)reloadAlerts();
    }
    private boolean handle(Intent intent){
        if(intent!=null && UpdateJob.OPEN.equals(intent.getAction())){setIntent(new Intent());checkForUpdates();return true;}
        if(intent!=null && "in.rupeeraid.mobile.PRICE_ALERT".equals(intent.getAction()) && signedIn){
            String id=intent.getStringExtra("alertId"),batch=intent.getStringExtra("alertBatch");setIntent(new Intent());
            if(id!=null && !busy)openEvent(id);else {screen.openAlertBatch(batch);reloadAlerts();}return true;
        }
        return callback(intent);
    }
    void permissionDialog(){
        permissionDialog("");
    }
    private void permissionDialog(String permissions){
        if(isFinishing() || isDestroyed())return;
        String message=permissions.contains("notes")?"Allow RupeeRaid to read and edit your ITAD game notes.":permissions.equals("ignored_write")?
            "Allow RupeeRaid to edit your ITAD Ignore List.":permissions.equals("coll_write")?"Allow RupeeRaid to edit your ITAD Collection.":"Renew access to your IsThereAnyDeal account.";
        new AlertDialog.Builder(this).setTitle("Reconnect IsThereAnyDeal").setMessage(message+" Choose the same account in your browser.")
            .setNegativeButton("Cancel",null).setPositiveButton("Reconnect",(d,i)->signIn(permissions)).show();
    }
    void clientDialog(){
        input("Public OAuth client ID",clientId,false,value->{
            String trimmed=value==null?"":value.trim();
            android.content.SharedPreferences.Editor editor=accountPrefs().edit();
            if(trimmed.isEmpty())editor.remove("clientId");else editor.putString("clientId",trimmed);
            editor.apply();
            clientId=resolveClientId(trimmed);
            api=new MobileApi(vault,clientId,MobileApi::send);
            io.execute(()->vault.remove("pending"));
            notice("Register "+MobileApi.REDIRECT+" as the redirect URI on IsThereAnyDeal.");
        });
    }
    private void input(String title,String initial,boolean secret,Consumer<String> action){
        if(isFinishing() || isDestroyed())return;
        EditText e=new EditText(this);e.setSingleLine();
        if(secret){e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);}
        e.setText(initial);
        LinearLayout inset=new LinearLayout(this);int side=Math.round(24*getResources().getDisplayMetrics().density);
        inset.setPadding(side,0,side,0);inset.addView(e,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(title).setView(inset).setNegativeButton("Cancel",null)
                .setPositiveButton("Save",(d,w)->action.accept(e.getText().toString()));
        if(secret){
            builder.setMessage("Enter your own ITAD API key. RupeeRaid encrypts it on this phone and sends it directly to IsThereAnyDeal for price and catalog requests. You can remove it in Settings.");
            e.setSaveEnabled(false);
            e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        AlertDialog dialog=builder.create();
        if(secret && dialog.getWindow()!=null)dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    private static String b64(byte[] bytes){return Base64.encodeToString(bytes,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);}
    private static String random(){byte[] b=new byte[32];RANDOM.nextBytes(b);return b64(b);}
    void signIn(){
        signIn("");
    }
    private void signIn(String extra){
        if(busy || startingSignIn)return;
        String activeClientId=resolveClientId(clientId);
        if(activeClientId.isEmpty()){clientDialog();return;}
        clientId=activeClientId;
        final MobileApi activeApi=api;
        startingSignIn=true;
        io.execute(()->{
            try{
                String state=random(),verifier=random();
                String challenge=b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
                String scope=activeApi.requestedScopes(extra);
                vault.write("pending",new JSONObject().put("state",state).put("verifier",verifier).put("time",now()).put("scope",scope).toString());
                Uri authorize=Uri.parse("https://isthereanydeal.com/oauth/authorize/").buildUpon()
                    .appendQueryParameter("response_type","code").appendQueryParameter("client_id",activeClientId)
                    .appendQueryParameter("redirect_uri",MobileApi.REDIRECT).appendQueryParameter("scope",scope)
                    .appendQueryParameter("state",state).appendQueryParameter("code_challenge",challenge)
                    .appendQueryParameter("code_challenge_method","S256").build();
                runOnUiThread(()->{
                    startingSignIn=false;
                    if(isFinishing() || isDestroyed())return;
                    open(authorize);
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    startingSignIn=false;
                    if(!isDestroyed())notice("Could not start secure sign-in on this phone.");
                });
            }
        });
    }
    private boolean callback(Intent intent){
        Uri uri=intent==null?null:intent.getData();
        if(uri==null || !"in.rupeeraid.mobile".equals(uri.getScheme()) || !"signin".equals(uri.getHost()))return false;
        if(busy){deferred=intent;return true;}
        setIntent(new Intent());
        final String returnedState=uri.getQueryParameter("state");
        final String code=uri.getQueryParameter("code");
        final boolean reconnect=signedIn;
        run(()->{
            final String verifier,scope;
            try{
                String raw=vault.read("pending");
                if(raw.isEmpty())throw new MobileApi.Failure(400,0,"This sign-in link has expired. Start sign-in again.");
                JSONObject pending=new JSONObject(raw);
                String expectedState=Market.text(pending,"state");
                if(expectedState.isEmpty() || !expectedState.equals(returnedState) || now()-pending.getLong("time")>900)
                    throw new MobileApi.Failure(400,0,"This sign-in link has expired. Start sign-in again.");
                vault.remove("pending");
                if(code==null || code.isEmpty())return new JSONObject().put("cancelled",true);
                verifier=pending.getString("verifier");
                String savedScope=Market.text(pending,"scope");
                scope=savedScope.isEmpty()?MobileApi.OLD_SCOPE:savedScope;
            }catch(org.json.JSONException invalid){
                throw new MobileApi.Failure(400,0,"This sign-in link has expired. Start sign-in again.");
            }
            api.login(code,verifier,scope);
            return new JSONObject();
        },result->{
            if(result.optBoolean("cancelled")){notice("Sign-in was cancelled.");return;}
            signedIn=true;
            if(BuildConfig.ITAD_STAGING_PROXY)accountPrefs().edit().putInt("introStep",2).apply();
            if(reconnect){notice("IsThereAnyDeal reconnected. You can edit your lists.");screen.render(false);}
            else if(accountPrefs().getInt("introStep",0)==1)screen.render(true);
            else screen.go("home");
        });
        return true;
    }
    private void clearPrivateFiles(){
        for(String file:new String[]{"oauth","snapshot","pending","personalKey","lists","quotes","waitPrices","collectionPrices","searchCache","priceAlerts","gameNotes","nextSession"})vault.remove(file);
        vault.clearRegionalData();accountPrefs().edit().remove("nickname").apply();
        for(String alias:new String[]{"LauncherBolt","LauncherShield","LauncherPixel","LauncherNeon","LauncherPitch"})
            getSharedPreferences(alias,MODE_PRIVATE).edit().remove("nickname").apply();
        AlertJob.schedule(this,false);
    }
    private void resetDisplay(boolean connected){
        synchronized(listMutationSeq){listMutationSeq.clear();pendingListChanges.clear();}
        synchronized(inFlightGameSections){inFlightGameSections.clear();}
        inFlightDetailIds.clear();
        cancelNotifications();signedIn=connected;personal=false;
        lastAutoAttempt=0;lastLibraryAttempt=0;data=new JSONObject();alertState=new JSONObject();screen.reset();screen.render(false);
    }
    private void switchSessionDialog(){
        if(isFinishing() || isDestroyed())return;
        new AlertDialog.Builder(this).setTitle("Start a fresh account session?")
            .setMessage("ITAD could not confirm this is the same account. Starting fresh clears the alerts, inbox and personal key saved on this phone. Your lists will load from the account you just authorized.")
            .setNegativeButton("Keep current session",(d,i)->io.execute(()->vault.remove("nextSession")))
            .setPositiveButton("Start fresh",(d,i)->run(()->{
                JSONObject staged=new JSONObject(vault.read("nextSession"));
                if(staged.getLong("time")+600<now())throw new MobileApi.Failure(400,0,"This authorization has expired. Reconnect again.");
                String token=staged.getJSONObject("token").toString();clearPrivateFiles();vault.write("oauth",token);return new JSONObject();
            },done->{resetDisplay(true);refresh();})).show();
    }
    void signOut(){
        if(busy)return;
        run(()->{clearPrivateFiles();return new JSONObject();},ignored->{resetDisplay(false);notice("Signed out on this phone.");});
    }
}
