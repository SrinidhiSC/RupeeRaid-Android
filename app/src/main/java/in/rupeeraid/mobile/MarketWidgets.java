package in.rupeeraid.mobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.core.graphics.PathParser;
import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.Locale;
import org.json.JSONObject;

final class MarketWidgets {
    static int BG=0xff08090c,BAR=BG,PANEL=0xff12141a,RAISED=0xff191c24,LINE=0xff292c33;
    static final int WHITE=0xfff8fafc,MUTED=0xff94a3b8,GREEN=0xff34d399,DARK_GREEN=0xff063f32,INK=0xff04130d;
    static int ACCENT=0xff10b981,LILAC=ACCENT,SECONDARY=0xff06b6d4,ACCENT_SURFACE=0xff102923;
    static final android.view.animation.Interpolator EASE=new android.view.animation.PathInterpolator(.22f,1f,.36f,1f);

    static void applyPalette(Context context,boolean black){
        android.content.res.TypedArray c=context.obtainStyledAttributes(new int[]{android.R.attr.windowBackground,
                R.attr.raidPanel,R.attr.raidRaised,R.attr.raidLine,android.R.attr.colorAccent,R.attr.raidBright,R.attr.raidSecondary});
        try {
            BG=BAR=black?android.graphics.Color.BLACK:c.getColor(0,BG);
            PANEL=c.getColor(1,PANEL);RAISED=c.getColor(2,RAISED);LINE=c.getColor(3,LINE);
            ACCENT=c.getColor(4,ACCENT);LILAC=c.getColor(5,LILAC);SECONDARY=c.getColor(6,SECONDARY);
            ACCENT_SURFACE=androidx.core.graphics.ColorUtils.blendARGB(BG,ACCENT,.20f);
        } finally { c.recycle(); }
    }
    static final String[] LOGOS={"Bolt Rupee","Stealth Shield","Pixel Loot","Neon Mono","AMOLED Pitch"};
    ImageView logo(String style,int size){
        ImageView image=new ImageView(context);
        int index=java.util.Arrays.asList(LOGOS).indexOf(style);
        if(index<=0){
            image.setImageResource(R.drawable.raid_icon);
        }else{
            int[] marks={R.drawable.logo_stealth_shield,R.drawable.logo_pixel_loot,R.drawable.logo_neon_mono,R.drawable.logo_amoled_pitch};
            image.setImageResource(marks[index-1]);
            int[] backgrounds={R.color.launcher_stealth_shield_bg,R.color.launcher_pixel_loot_bg,R.color.launcher_neon_mono_bg,R.color.launcher_amoled_pitch_bg};
            GradientDrawable bg=shape(context.getColor(backgrounds[index-1]),Math.round(size*.3f));
            bg.setStroke(dp(1),index==4?LINE:ACCENT);image.setBackground(bg);
            int inset=dp(size*.18f);image.setPadding(inset,inset,inset,inset);
        }
        return image;
    }
    final Context context;
    private static Typeface cachedDisplay,cachedBody,cachedMono;
    private final Typeface display,body,mono;
    private static final java.util.Map<Context,java.util.Set<android.app.Dialog>> OPEN_DIALOGS=new java.util.WeakHashMap<>();
    static void showDialog(Context context,android.app.Dialog dialog){
        if(context instanceof android.app.Activity){
            android.app.Activity activity=(android.app.Activity)context;
            if(activity.isFinishing() || activity.isDestroyed())return;
        }
        java.util.Set<android.app.Dialog> set=OPEN_DIALOGS.computeIfAbsent(context,k->java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));
        set.add(dialog);
        dialog.setOnDismissListener(d->set.remove(dialog));
        dialog.show();
    }
    static void dismissDialogs(Context context){
        java.util.Set<android.app.Dialog> set=OPEN_DIALOGS.remove(context);
        if(set==null)return;
        for(android.app.Dialog d:new java.util.ArrayList<>(set)){
            try{if(d.isShowing())d.dismiss();}catch(IllegalArgumentException ignored){}
        }
    }
    MarketWidgets(Context context) {
        this.context=context;
        if(cachedDisplay==null){
            android.content.res.Resources res=context.getApplicationContext().getResources();
            cachedDisplay=res.getFont(R.font.space_grotesk_bold);
            cachedBody=res.getFont(R.font.plus_jakarta_static_regular);
            cachedMono=res.getFont(R.font.jetbrains_mono_semibold);
        }
        display=cachedDisplay;body=cachedBody;mono=cachedMono;
    }
    static boolean motion(Context context){
        return android.animation.ValueAnimator.areAnimatorsEnabled() && !context.getSharedPreferences("appearance",0).getBoolean("reduceMotion",false);
    }
    int dp(float n) { return Math.round(n*context.getResources().getDisplayMetrics().density); }
    void pad(View view,int l,int t,int r,int b) { view.setPadding(dp(l),dp(t),dp(r),dp(b)); }
    LinearLayout column() { LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.VERTICAL);return v; }
    LinearLayout row() { LinearLayout v=new LinearLayout(context);v.setGravity(Gravity.CENTER_VERTICAL);return v; }
    LinearLayout.LayoutParams flex() { return new LinearLayout.LayoutParams(0,-2,1); }
    TextView text(String label,float size,int color,boolean bold) {
        TextView v=new TextView(context);
        v.setText(label);v.setTextSize(size);v.setTextColor(color);v.setIncludeFontPadding(false);
        v.setTypeface(bold?display:body);
        v.setFontFeatureSettings("tnum");
        if(bold && size>=18)v.setLetterSpacing(-.025f);
        return v;
    }
    void ellipsis(TextView text,int lines) {text.setMaxLines(lines);text.setEllipsize(TextUtils.TruncateAt.END);}
    GradientDrawable shape(int color,int curve) {
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(curve));
        if(color==PANEL || color==RAISED)d.setStroke(dp(1),LINE);return d;
    }
    GradientDrawable bordered(int color,int stroke,float strokeDp,int curve) {
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(curve));
        if(strokeDp>0)d.setStroke(Math.max(1,dp(strokeDp)),stroke);return d;
    }
    void action(View view,Drawable background,Runnable click) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf((ACCENT&0x00ffffff)|0x33000000),background,new ColorDrawable(0xffffffff)));
        view.setOnClickListener(v->{
            if(context.getSharedPreferences("appearance",0).getBoolean("haptics",false))
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            click.run();
        });view.setFocusable(true);
        view.setOnTouchListener((v,event)->{
            int mask=event.getActionMasked();
            if(mask!=android.view.MotionEvent.ACTION_DOWN && mask!=android.view.MotionEvent.ACTION_UP
                    && mask!=android.view.MotionEvent.ACTION_CANCEL)return false;
            if(!motion(context))return false;
            float target=mask==android.view.MotionEvent.ACTION_DOWN?.965f:1f;
            v.animate().scaleX(target).scaleY(target).setInterpolator(EASE).setDuration(target==1f?180:85).start();
            return false;
        });
    }
    TextView button(String label,boolean primary,Runnable click) {
        TextView v=text(label,15,primary?INK:WHITE,true);v.setGravity(Gravity.CENTER);pad(v,14,8,14,8);
        v.setMinHeight(dp(46));GradientDrawable fill=shape(primary?ACCENT:RAISED,12);
        if(primary){fill.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);fill.setColors(new int[]{ACCENT,SECONDARY});}
        action(v,fill,click);return v;
    }
    TextView badge(String label,boolean low) {
        TextView v=text(label,11,low?GREEN:LILAC,true);v.setTypeface(mono);v.setGravity(Gravity.CENTER);
        pad(v,6,2,6,2);v.setBackground(shape(low?DARK_GREEN:0xff49455e,4));return v;
    }
    static int lowColor(Market.LowPeriod tier){
        switch(tier){
            case NEAR_ALL:case ALL_TIME:return 0xfff43f5e;
            case YEAR:return 0xff34d399;
            case QUARTER:return 0xff06b6d4;
            default:return WHITE;
        }
    }
    void priceStyle(TextView price,Market.LowPeriod tier){
        int color=lowColor(tier);
        if(price.getTag()==tier && price.getCurrentTextColor()==color)return;
        price.setTag(tier);price.setTextColor(color);
        price.setShadowLayer(tier==Market.LowPeriod.NONE?0:dp(3),0,0,(color&0x00ffffff)|0x66000000);
    }
    void tierBadge(TextView view,Market.LowPeriod tier,boolean outline){
        if(view.getTag()==tier)return;
        view.setTag(tier);
        int accent=tier==Market.LowPeriod.NONE?GREEN:lowColor(tier);
        int top=outline?android.graphics.Color.rgb(android.graphics.Color.red(accent)/4,android.graphics.Color.green(accent)/4,android.graphics.Color.blue(accent)/4):accent;
        int bottom=outline?PANEL:android.graphics.Color.rgb(android.graphics.Color.red(accent)*4/5,android.graphics.Color.green(accent)*4/5,android.graphics.Color.blue(accent)*4/5);
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});
        bg.setCornerRadius(dp(4));if(outline)bg.setStroke(dp(1),accent);
        view.setBackground(tier==Market.LowPeriod.NONE?shape(DARK_GREEN,6):bg);view.setTextColor(outline || tier==Market.LowPeriod.NONE?accent:tier==Market.LowPeriod.ALL_TIME?WHITE:INK);
    }
    FrameLayout iconButton(String name,String description,Runnable click) {
        FrameLayout box=new FrameLayout(context);
        box.addView(new Icon(context,name,WHITE),new FrameLayout.LayoutParams(dp(23),dp(23),Gravity.CENTER));
        box.setContentDescription(description);action(box,shape(0x00000000,9),click);return box;
    }
    ImageView artView() {
        ImageView image=new ImageView(context);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return image;
    }
    private RequestBuilder<Drawable> artwork(ImageView view,String url) {
        boolean cache=context.getSharedPreferences("appearance",0).getBoolean("cacheImages",true);
        return Glide.with(view).load(url).diskCacheStrategy(cache
                ? com.bumptech.glide.load.engine.DiskCacheStrategy.ALL
                : com.bumptech.glide.load.engine.DiskCacheStrategy.NONE);
    }
    void addBadge(LinearLayout row, TextView badge) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);
        if(row.getChildCount()>0)lp.setMarginStart(dp(4));
        row.addView(badge,lp);
    }
    private static final java.util.concurrent.ExecutorService SAVE_IO=java.util.concurrent.Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"rupeeraid-image-save");t.setDaemon(true);return t;
    });
    private static final android.os.Handler MAIN=new android.os.Handler(android.os.Looper.getMainLooper());
    private static final java.util.regex.Pattern SLUG_SPLIT=java.util.regex.Pattern.compile("[^a-z0-9]+");
    void heroArt(ImageView view,String url,boolean portrait,Runnable settled) {
        String safeUrl=url==null?"":url;
        if(safeUrl.equals(view.getTag()))return;
        view.setTag(safeUrl);
        bindImageSave(view,safeUrl,"");
        // A landscape-only edition is letterboxed inside the portrait slot.
        view.setScaleType(portrait?ImageView.ScaleType.CENTER_CROP:ImageView.ScaleType.FIT_CENTER);
        if(safeUrl.isEmpty()){
            view.setImageResource(R.drawable.art_placeholder);
            settled.run();return;
        }
        RequestBuilder<Drawable> request=artwork(view,safeUrl).placeholder(view.getDrawable()).error(R.drawable.art_placeholder);
        if(motion(context))request.transition(DrawableTransitionOptions.withCrossFade(150));else request.dontAnimate();
        (portrait?request.centerCrop():request.fitCenter()).listener(new com.bumptech.glide.request.RequestListener<Drawable>() {
            public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException error,Object model,
                    com.bumptech.glide.request.target.Target<Drawable> target,boolean first){
                settled.run();return false;
            }
            public boolean onResourceReady(Drawable image,Object model,com.bumptech.glide.request.target.Target<Drawable> target,
                    com.bumptech.glide.load.DataSource source,boolean first){
                settled.run();return false;
            }
        }).into(view);
    }
    void rowArt(ImageView view,String url,String fallback,int width,int height){
        String safeUrl=url==null?"":url,safeFallback=fallback==null?"":fallback;
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if(safeUrl.equals(view.getTag()))return;
        view.setTag(safeUrl);
        bindImageSave(view,safeUrl,safeFallback);
        RequestBuilder<Drawable> request=artwork(view,safeUrl.isEmpty()?null:safeUrl)
                .fitCenter().dontAnimate().placeholder(R.drawable.art_placeholder).error(R.drawable.art_placeholder);
        if(width>0 && height>0)request=request.override(width,height);
        if(!safeFallback.isEmpty() && !safeUrl.equals(safeFallback)){
            RequestBuilder<Drawable> backup=artwork(view,safeFallback).fitCenter().dontAnimate().error(R.drawable.art_placeholder);
            if(width>0 && height>0)backup=backup.override(width,height);
            request=request.error(backup);
        }
        request.into(view);
    }
    void art(ImageView view,JSONObject game,String... sizes) {
        view.setTag(R.id.tag_image_title,Market.text(game,"title"));
        artUrl(view,Market.art(game,sizes),Market.art(game,"banner300","banner145"));
    }
    void artUrl(ImageView view,String url,String fallback) {
        String safeUrl=url==null?"":url,safeFallback=fallback==null?"":fallback;
        if(safeUrl.equals(view.getTag()))return;
        view.setTag(safeUrl);
        bindImageSave(view,safeUrl,safeFallback);
        RequestBuilder<Drawable> request=artwork(view,safeUrl.isEmpty()?null:safeUrl).centerCrop().dontAnimate()
                .placeholder(R.drawable.art_placeholder).fallback(R.drawable.art_placeholder).error(R.drawable.art_placeholder);
        if(!safeUrl.isEmpty() && !safeFallback.isEmpty() && !safeFallback.equals(safeUrl)){
            request=request.error(artwork(view,safeFallback).centerCrop().dontAnimate().error(R.drawable.art_placeholder));
        }
        request.into(view);
    }
    private static boolean validHttpsImageUrl(String raw){
        if(raw==null || raw.isEmpty())return false;
        android.net.Uri uri=android.net.Uri.parse(raw);
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null;
    }
    private static View findClickableParent(View view){
        android.view.ViewParent parent=view.getParent();
        while(parent instanceof View){
            View v=(View)parent;
            if(v.isClickable())return v;
            parent=v.getParent();
        }
        return null;
    }
    private void bindImageSave(ImageView view,String url,String fallback){
        String primary=validHttpsImageUrl(url)?url:(validHttpsImageUrl(fallback)?fallback:"");
        if(primary.isEmpty()){
            view.setOnLongClickListener(null);
            view.setOnTouchListener(null);
            view.setLongClickable(false);
            view.setClickable(false);
            return;
        }
        String backup=(!primary.equals(fallback) && validHttpsImageUrl(fallback))?fallback:"";
        final boolean[] longPressed={false};
        final View[] pressedParent={null};
        final float[] down={0,0};
        final int slop=android.view.ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.setClickable(false);
        view.setOnLongClickListener(v->{
            longPressed[0]=true;
            if(pressedParent[0]!=null){pressedParent[0].setPressed(false);pressedParent[0]=null;}
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            Object titleTag=v.getTag(R.id.tag_image_title);
            showSaveImageDialog(v.getContext(),primary,backup,titleTag instanceof String?(String)titleTag:"");
            return true;
        });
        view.setOnTouchListener((v,event)->{
            int mask=event.getActionMasked();
            if(mask==android.view.MotionEvent.ACTION_DOWN){
                longPressed[0]=false;
                down[0]=event.getX();down[1]=event.getY();
                View p=findClickableParent(v);
                pressedParent[0]=p;
                if(p!=null)p.setPressed(true);
            }else if(mask==android.view.MotionEvent.ACTION_MOVE){
                if(pressedParent[0]!=null && (Math.abs(event.getX()-down[0])>slop || Math.abs(event.getY()-down[1])>slop)){
                    pressedParent[0].setPressed(false);pressedParent[0]=null;
                }
            }else if(mask==android.view.MotionEvent.ACTION_CANCEL){
                if(pressedParent[0]!=null){pressedParent[0].setPressed(false);pressedParent[0]=null;}
            }else if(mask==android.view.MotionEvent.ACTION_UP){
                View p=pressedParent[0];pressedParent[0]=null;
                if(p!=null){
                    p.setPressed(false);
                    float x=event.getX(),y=event.getY();
                    boolean inside=x>=0 && y>=0 && x<=v.getWidth() && y<=v.getHeight();
                    if(!longPressed[0] && inside)p.performClick();
                }
            }
            return false;
        });
    }
    private static void showSaveImageDialog(Context ctx,String url,String fallback,String title){
        if(!(ctx instanceof android.app.Activity))return;
        android.app.Activity activity=(android.app.Activity)ctx;
        if(activity.isFinishing() || activity.isDestroyed())return;
        MarketWidgets w=new MarketWidgets(ctx);
        android.app.Dialog dialog=new android.app.Dialog(ctx);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card=w.column();
        card.setBackground(w.bordered(PANEL,LINE,1,20));
        w.pad(card,18,16,18,16);

        LinearLayout head=w.row();head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(w.text("Save image?",18,WHITE,true),w.flex());
        FrameLayout close=w.iconButton("close","Close",dialog::dismiss);
        head.addView(close,new LinearLayout.LayoutParams(w.dp(34),w.dp(34)));
        card.addView(head);

        LinearLayout info=w.row();info.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams infoLp=new LinearLayout.LayoutParams(-1,-2);
        infoLp.topMargin=w.dp(12);infoLp.bottomMargin=w.dp(16);
        card.addView(info,infoLp);

        FrameLayout thumbBox=new FrameLayout(ctx);
        thumbBox.setBackground(w.bordered(RAISED,LINE,1,12));
        thumbBox.setClipToOutline(true);
        ImageView preview=new ImageView(ctx);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        thumbBox.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        w.action(thumbBox,w.bordered(RAISED,LINE,1,12),()->{
            dialog.dismiss();
            showImageViewer(ctx,url,fallback,title);
        });
        thumbBox.setContentDescription("Zoom image");
        info.addView(thumbBox,new LinearLayout.LayoutParams(w.dp(72),w.dp(72)));
        RequestBuilder<Drawable> previewReq=Glide.with(preview).load(url).fitCenter()
                .placeholder(R.drawable.art_placeholder).error(R.drawable.art_placeholder);
        if(!fallback.isEmpty())previewReq=previewReq.error(Glide.with(preview).load(fallback).fitCenter().error(R.drawable.art_placeholder));
        previewReq.into(preview);

        LinearLayout copy=w.column();copy.setPadding(w.dp(12),0,0,0);
        if(title!=null && !title.isEmpty()){
            TextView titleTv=w.text(title,14,WHITE,true);w.ellipsis(titleTv,2);
            copy.addView(titleTv);
        }
        String host=android.net.Uri.parse(url).getHost();
        String note=(host==null || host.isEmpty()?"":"From "+host+"\n")+"Saves to Pictures/RupeeRaid";
        TextView noteTv=w.text(note,12,MUTED,false);
        noteTv.setPadding(0,w.dp(title!=null && !title.isEmpty()?4:0),0,0);
        noteTv.setLineSpacing(w.dp(1.5f),1.05f);
        copy.addView(noteTv);
        info.addView(copy,w.flex());

        LinearLayout actions=w.row();actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView zoomBtn=w.text("Zoom",14,LILAC,true);
        zoomBtn.setGravity(Gravity.CENTER);zoomBtn.setMinHeight(w.dp(40));w.pad(zoomBtn,10,8,10,8);
        w.action(zoomBtn,w.bordered(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT,0,10),()->{
            dialog.dismiss();
            showImageViewer(ctx,url,fallback,title);
        });
        actions.addView(zoomBtn);
        actions.addView(new View(ctx),new LinearLayout.LayoutParams(0,0,1));

        TextView cancel=w.text("Cancel",14,MUTED,true);
        cancel.setGravity(Gravity.CENTER);cancel.setMinHeight(w.dp(40));w.pad(cancel,14,8,14,8);
        w.action(cancel,w.bordered(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT,0,10),dialog::dismiss);
        actions.addView(cancel);

        TextView save=w.text("Save image",14,INK,true);
        save.setGravity(Gravity.CENTER);save.setMinHeight(w.dp(40));w.pad(save,18,9,18,9);
        GradientDrawable saveBg=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{ACCENT,SECONDARY});
        saveBg.setCornerRadius(w.dp(12));
        LinearLayout.LayoutParams saveLp=new LinearLayout.LayoutParams(-2,-2);saveLp.setMarginStart(w.dp(8));
        Context appCtx=ctx.getApplicationContext();
        w.action(save,saveBg,()->{
            dialog.dismiss();
            saveImageAsync(appCtx,url,fallback,title);
        });
        actions.addView(save,saveLp);
        card.addView(actions);

        dialog.setContentView(card);
        android.view.Window window=dialog.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            int screenW=ctx.getResources().getDisplayMetrics().widthPixels;
            int maxW=Math.min(screenW-w.dp(32),w.dp(420));
            window.setLayout(maxW,android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            android.view.WindowManager.LayoutParams lp=window.getAttributes();
            lp.dimAmount=0.72f;
            window.setAttributes(lp);
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        showDialog(ctx,dialog);
    }
    static void showImageViewer(Context ctx,String url,String fallback,String title){
        if(!(ctx instanceof android.app.Activity))return;
        android.app.Activity activity=(android.app.Activity)ctx;
        if(activity.isFinishing() || activity.isDestroyed())return;
        String safeUrl=url==null?"":url,safeFallback=fallback==null?"":fallback;
        String primary=validHttpsImageUrl(safeUrl)?safeUrl:(validHttpsImageUrl(safeFallback)?safeFallback:"");
        if(primary.isEmpty())return;
        String backup=(!primary.equals(safeFallback) && validHttpsImageUrl(safeFallback))?safeFallback:"";

        MarketWidgets w=new MarketWidgets(ctx);
        android.app.Dialog dialog=new android.app.Dialog(ctx,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        FrameLayout root=new FrameLayout(ctx);
        root.setBackgroundColor(0xF508090C);

        ZoomImageView image=new ZoomImageView(ctx);
        image.setContentDescription(title==null || title.isEmpty()?"Zoomable image":title+" image");
        root.addView(image,new FrameLayout.LayoutParams(-1,-1));
        RequestBuilder<Drawable> req=w.artwork(image,primary).fitCenter()
                .placeholder(R.drawable.art_placeholder).error(R.drawable.art_placeholder);
        if(!backup.isEmpty())req=req.error(w.artwork(image,backup).fitCenter().error(R.drawable.art_placeholder));
        req.into(image);

        FrameLayout overlay=new FrameLayout(ctx);
        overlay.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.addView(overlay,new FrameLayout.LayoutParams(-1,-1));

        // Top-right controls: Download + Close
        LinearLayout topRight=w.row();
        Context appCtx=ctx.getApplicationContext();
        FrameLayout downloadBtn=new FrameLayout(ctx);
        downloadBtn.addView(new Icon(ctx,"download",WHITE),new FrameLayout.LayoutParams(w.dp(22),w.dp(22),Gravity.CENTER));
        downloadBtn.setContentDescription("Download image");
        w.action(downloadBtn,w.bordered(0xCC12141A,LINE,1,22),()->saveImageAsync(appCtx,primary,backup,title));
        topRight.addView(downloadBtn,new LinearLayout.LayoutParams(w.dp(44),w.dp(44)));

        FrameLayout closeBtn=new FrameLayout(ctx);
        closeBtn.addView(new Icon(ctx,"close",WHITE),new FrameLayout.LayoutParams(w.dp(22),w.dp(22),Gravity.CENTER));
        closeBtn.setContentDescription("Close");
        w.action(closeBtn,w.bordered(0xCC12141A,LINE,1,22),dialog::dismiss);
        LinearLayout.LayoutParams closeLp=new LinearLayout.LayoutParams(w.dp(44),w.dp(44));
        closeLp.setMarginStart(w.dp(10));
        topRight.addView(closeBtn,closeLp);

        FrameLayout.LayoutParams trLp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);
        trLp.setMargins(w.dp(14),w.dp(14),w.dp(14),w.dp(14));
        overlay.addView(topRight,trLp);

        if(title!=null && !title.isEmpty()){
            TextView caption=w.text(title,13,WHITE,true);
            w.ellipsis(caption,1);
            w.pad(caption,12,7,12,7);
            caption.setBackground(w.bordered(0xB308090C,LINE,1,12));
            FrameLayout.LayoutParams capLp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.START);
            capLp.setMargins(w.dp(16),w.dp(16),w.dp(16),w.dp(18));
            overlay.addView(caption,capLp);
        }

        dialog.setContentView(root);
        android.view.Window window=dialog.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new ColorDrawable(0xF508090C));
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            window.setStatusBarColor(0xFF08090C);
            window.setNavigationBarColor(0xFF08090C);
        }
        showDialog(ctx,dialog);
        overlay.requestApplyInsets();
    }
    private static final class ZoomImageView extends ImageView {
        private static final float MIN_ZOOM=1f,MAX_ZOOM=4f,DOUBLE_TAP_ZOOM=2.5f;
        private final android.graphics.Matrix matrix=new android.graphics.Matrix();
        private final float[] values=new float[9];
        private final android.view.ScaleGestureDetector scaleDetector;
        private final android.view.GestureDetector gestureDetector;
        private float zoom=1f;
        private int lastDw,lastDh;
        ZoomImageView(Context context){
            super(context);
            setScaleType(ScaleType.MATRIX);
            scaleDetector=new android.view.ScaleGestureDetector(context,new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(android.view.ScaleGestureDetector detector){
                    scaleBy(detector.getScaleFactor(),detector.getFocusX(),detector.getFocusY());
                    return true;
                }
            });
            gestureDetector=new android.view.GestureDetector(context,new android.view.GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(android.view.MotionEvent e){return true;}
                @Override public boolean onDoubleTap(android.view.MotionEvent e){
                    if(zoom>1.05f)fitToCenter();
                    else scaleBy(DOUBLE_TAP_ZOOM/zoom,e.getX(),e.getY());
                    return true;
                }
                @Override public boolean onScroll(android.view.MotionEvent e1,android.view.MotionEvent e2,float dx,float dy){
                    if(zoom<=1.01f)return false;
                    matrix.postTranslate(-dx,-dy);
                    clampTranslation();
                    return true;
                }
            });
        }
        @Override public void setImageDrawable(Drawable drawable){
            super.setImageDrawable(drawable);
            int dw=drawable==null?0:drawable.getIntrinsicWidth();
            int dh=drawable==null?0:drawable.getIntrinsicHeight();
            if(dw!=lastDw || dh!=lastDh){lastDw=dw;lastDh=dh;fitToCenter();}
        }
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
            super.onSizeChanged(w,h,oldw,oldh);
            fitToCenter();
        }
        private void fitToCenter(){
            Drawable d=getDrawable();
            int vw=getWidth(),vh=getHeight();
            if(d==null || vw<=0 || vh<=0)return;
            int dw=d.getIntrinsicWidth(),dh=d.getIntrinsicHeight();
            if(dw<=0 || dh<=0)return;
            float baseScale=Math.min((float)vw/dw,(float)vh/dh);
            zoom=1f;
            matrix.reset();
            matrix.postScale(baseScale,baseScale);
            matrix.postTranslate((vw-dw*baseScale)/2f,(vh-dh*baseScale)/2f);
            setImageMatrix(matrix);
        }
        private void scaleBy(float factor,float focusX,float focusY){
            Drawable d=getDrawable();
            if(d==null || d.getIntrinsicWidth()<=0 || d.getIntrinsicHeight()<=0)return;
            float next=Math.max(MIN_ZOOM,Math.min(MAX_ZOOM,zoom*factor));
            float applied=next/zoom;
            zoom=next;
            matrix.postScale(applied,applied,focusX,focusY);
            clampTranslation();
        }
        private void clampTranslation(){
            Drawable d=getDrawable();
            int vw=getWidth(),vh=getHeight();
            if(d==null || vw<=0 || vh<=0)return;
            matrix.getValues(values);
            float curScale=values[android.graphics.Matrix.MSCALE_X];
            float contentW=d.getIntrinsicWidth()*curScale;
            float contentH=d.getIntrinsicHeight()*curScale;
            float tx=values[android.graphics.Matrix.MTRANS_X];
            float ty=values[android.graphics.Matrix.MTRANS_Y];
            float clampedX=contentW<=vw?(vw-contentW)/2f:Math.max(vw-contentW,Math.min(0f,tx));
            float clampedY=contentH<=vh?(vh-contentH)/2f:Math.max(vh-contentH,Math.min(0f,ty));
            matrix.postTranslate(clampedX-tx,clampedY-ty);
            setImageMatrix(matrix);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event){
            scaleDetector.onTouchEvent(event);
            if(!scaleDetector.isInProgress())gestureDetector.onTouchEvent(event);
            return true;
        }
    }
    private static void saveImageAsync(Context appCtx,String url,String fallback,String title){
        SAVE_IO.execute(()->{
            com.bumptech.glide.request.FutureTarget<java.io.File> future=null;
            try{
                String usedUrl=url;
                java.io.File cached;
                try{
                    future=Glide.with(appCtx).downloadOnly().load(url).submit();
                    cached=future.get();
                }catch(Exception primaryError){
                    if(future!=null){Glide.with(appCtx).clear(future);future=null;}
                    if(fallback.isEmpty())throw primaryError;
                    usedUrl=fallback;
                    future=Glide.with(appCtx).downloadOnly().load(fallback).submit();
                    cached=future.get();
                }
                String[] format=detectImageFormat(cached,usedUrl);
                String fileName=imageFileName(title,usedUrl,format[1]);
                String savedMessage=writeImageFile(appCtx,cached,fileName,format[0]);
                MAIN.post(()->Toast.makeText(appCtx,savedMessage,Toast.LENGTH_SHORT).show());
            }catch(Exception ex){
                MAIN.post(()->Toast.makeText(appCtx,"Couldn’t save image.",Toast.LENGTH_SHORT).show());
            }finally{
                if(future!=null)Glide.with(appCtx).clear(future);
            }
        });
    }
    private static String[] detectImageFormat(java.io.File file,String url) throws java.io.IOException {
        byte[] head=new byte[12];
        int n;
        try(java.io.FileInputStream in=new java.io.FileInputStream(file)){n=in.read(head);}
        if(n>=3 && (head[0]&0xff)==0xff && (head[1]&0xff)==0xd8 && (head[2]&0xff)==0xff)
            return new String[]{"image/jpeg",".jpg"};
        if(n>=8 && (head[0]&0xff)==0x89 && head[1]=='P' && head[2]=='N' && head[3]=='G'
                && head[4]==0x0d && head[5]==0x0a && head[6]==0x1a && head[7]==0x0a)
            return new String[]{"image/png",".png"};
        if(n>=4 && head[0]=='G' && head[1]=='I' && head[2]=='F' && head[3]=='8')
            return new String[]{"image/gif",".gif"};
        if(n>=12 && head[0]=='R' && head[1]=='I' && head[2]=='F' && head[3]=='F'
                && head[8]=='W' && head[9]=='E' && head[10]=='B' && head[11]=='P')
            return new String[]{"image/webp",".webp"};
        String path=android.net.Uri.parse(url).getPath();
        String lower=path==null?"":path.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".png"))return new String[]{"image/png",".png"};
        if(lower.endsWith(".webp"))return new String[]{"image/webp",".webp"};
        if(lower.endsWith(".gif"))return new String[]{"image/gif",".gif"};
        return new String[]{"image/jpeg",".jpg"};
    }
    private static String imageFileName(String title,String url,String ext){
        String hash;
        try{
            byte[] digest=java.security.MessageDigest.getInstance("SHA-256")
                    .digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            hash=String.format(Locale.ROOT,"%02x%02x%02x%02x",digest[0],digest[1],digest[2],digest[3]);
        }catch(java.security.NoSuchAlgorithmException impossible){
            hash=Integer.toHexString(url.hashCode());
        }
        String slug=title==null?"":SLUG_SPLIT.matcher(title.toLowerCase(Locale.ROOT)).replaceAll("-");
        slug=slug.replaceAll("^-+|-+$","");
        if(slug.length()>48)slug=slug.substring(0,48).replaceAll("-+$","");
        return slug.isEmpty()?"rupeeraid-"+hash+ext:"rupeeraid-"+slug+"-"+hash+ext;
    }
    private static void copyStream(java.io.InputStream in,java.io.OutputStream out) throws java.io.IOException {
        byte[] buf=new byte[8192];int len;
        while((len=in.read(buf))!=-1)out.write(buf,0,len);
    }
    private static String writeImageFile(Context appCtx,java.io.File src,String fileName,String mime) throws java.io.IOException {
        if(android.os.Build.VERSION.SDK_INT>=29){
            android.content.ContentResolver resolver=appCtx.getContentResolver();
            android.content.ContentValues values=new android.content.ContentValues();
            values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,fileName);
            values.put(android.provider.MediaStore.Images.Media.MIME_TYPE,mime);
            values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,android.os.Environment.DIRECTORY_PICTURES+"/RupeeRaid");
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING,1);
            android.net.Uri target=resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            if(target==null)throw new java.io.IOException("MediaStore insert failed");
            boolean ok=false;
            try{
                try(java.io.InputStream in=new java.io.FileInputStream(src);
                    java.io.OutputStream out=resolver.openOutputStream(target)){
                    if(out==null)throw new java.io.IOException("Output stream unavailable");
                    copyStream(in,out);
                }
                values.clear();
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING,0);
                resolver.update(target,values,null,null);
                ok=true;
            }finally{
                if(!ok)resolver.delete(target,null,null);
            }
            return "Saved to Pictures/RupeeRaid";
        }
        boolean granted=appCtx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                ==android.content.pm.PackageManager.PERMISSION_GRANTED;
        java.io.File base=granted
                ?android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
                :appCtx.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES);
        if(base==null)throw new java.io.IOException("Storage unavailable");
        java.io.File dir=new java.io.File(base,"RupeeRaid");
        if(!dir.exists() && !dir.mkdirs())throw new java.io.IOException("Cannot create folder");
        java.io.File dest=new java.io.File(dir,fileName);
        try(java.io.InputStream in=new java.io.FileInputStream(src);
            java.io.OutputStream out=new java.io.FileOutputStream(dest)){
            copyStream(in,out);
        }
        if(granted){
            android.media.MediaScannerConnection.scanFile(appCtx,new String[]{dest.getAbsolutePath()},new String[]{mime},null);
            return "Saved to Pictures/RupeeRaid";
        }
        return "Saved to app Pictures/RupeeRaid";
    }
    private static final class CachedMoneyFormat {
        final String country,currency;
        final NumberFormat format;
        CachedMoneyFormat(String country,String currency,NumberFormat format){
            this.country=country;this.currency=currency;this.format=format;
        }
    }
    private static final ThreadLocal<CachedMoneyFormat> MONEY_FORMAT=new ThreadLocal<>();
    static String money(long paise) {
        if(paise==0)return "Free";
        PricingRegion region=PricingRegion.current;
        CachedMoneyFormat cached=MONEY_FORMAT.get();
        if(cached==null || !region.country.equals(cached.country) || !region.currency.equals(cached.currency)){
            NumberFormat f=NumberFormat.getCurrencyInstance(new Locale("en",region.country));
            try { f.setCurrency(java.util.Currency.getInstance(region.currency)); }
            catch (IllegalArgumentException unknown) { return region.currency+" "+java.math.BigDecimal.valueOf(paise,2).toPlainString(); }
            cached=new CachedMoneyFormat(region.country,region.currency,f);
            MONEY_FORMAT.set(cached);
        }
        NumberFormat f=cached.format;
        int digits=paise%100==0?0:2;
        f.setMaximumFractionDigits(digits);f.setMinimumFractionDigits(digits);
        return f.format(paise/100.0);
    }
    static long epochSeconds(String value) {
        if(value==null || value.isEmpty())return -1;
        try{return Instant.parse(value).getEpochSecond();}catch(RuntimeException ex){return -1;}
    }
    static String ageFromEpoch(long epochSec) {
        if(epochSec<0)return "";
        long sec=Math.max(0,System.currentTimeMillis()/1000-epochSec);
        if(sec<60)return "Just now";
        if(sec<3600)return sec/60+"m ago";
        if(sec<86400)return sec/3600+"h ago";
        return sec/86400+"d ago";
    }
    static String age(String value) { return ageFromEpoch(epochSeconds(value)); }

    View loadingRows(String label){
        View skeleton=new LoadingRows(context,motion(context),false);
        skeleton.setMinimumHeight(dp(75));skeleton.setContentDescription(label);
        skeleton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return skeleton;
    }
    View loadingPosters(){
        View shelf=new LoadingRows(context,motion(context),true);
        shelf.setMinimumHeight(dp(266));shelf.setContentDescription("Loading trending games");
        return shelf;
    }
    private static final class LoadingRows extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Matrix shift=new android.graphics.Matrix();
        android.graphics.LinearGradient light;
        final float density;
        final boolean animate,posters;
        LoadingRows(Context context,boolean animate,boolean posters){
            super(context);density=getResources().getDisplayMetrics().density;this.animate=animate;this.posters=posters;
        }
        @Override protected void onMeasure(int width,int height){
            setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(),width),resolveSize(getSuggestedMinimumHeight(),height));
        }
        @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){
            if(width>0)light=new android.graphics.LinearGradient(0,0,width*.75f,0,
                new int[]{PANEL,RAISED,LINE,RAISED,PANEL},null,android.graphics.Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);if(light==null)return;
            float width=getWidth(),d=density;
            float phase=animate?(android.os.SystemClock.uptimeMillis()%1550)/1550f:.55f;
            shift.setTranslate((phase*1.9f-.8f)*width,0);light.setLocalMatrix(shift);paint.setShader(light);
            if(posters){
                c.drawRoundRect(14*d,15*d,width*.47f,29*d,5*d,5*d,paint);
                float card=(width-40*d)/2;
                for(int i=0;i<2;i++){
                    float x=14*d+i*(card+12*d);
                    c.drawRoundRect(x,44*d,x+card,210*d,12*d,12*d,paint);
                    c.drawRoundRect(x,220*d,x+card*.84f,231*d,4*d,4*d,paint);
                    c.drawRoundRect(x,239*d,x+card*.45f,247*d,4*d,4*d,paint);
                }
            }else{
            c.drawRoundRect(14*d,12*d,70*d,61*d,8*d,8*d,paint);
            c.drawRoundRect(82*d,19*d,Math.max(83*d,width*.78f),30*d,4*d,4*d,paint);
            c.drawRoundRect(82*d,40*d,Math.max(83*d,width*.57f),48*d,4*d,4*d,paint);
            }
            if(animate && isAttachedToWindow() && isShown() && getWindowVisibility()==VISIBLE)postInvalidateOnAnimation();
        }
    }

    static final class Icon extends View {
        private static final java.util.Map<String,Path> PATH_CACHE=new java.util.HashMap<>();
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path;
        Icon(Context c,String name,int color) {
            super(c);
            String d;
            switch(name) {
                case "heart-on":
                case "heart":d="M12 20C10 18 3 14 3 8a4.5 4.5 0 0 1 9-1 4.5 4.5 0 0 1 9 1c0 6-7 10-9 12z";break;
                case "bell-on":d="M4 17l2-3V9a6 6 0 0 1 12 0v5l2 3z M9.8 19h4.4a2.3 2.3 0 0 1-4.4 0z";break;
                case "bell":d="M4 17l2-3V9a6 6 0 0 1 12 0v5l2 3z M10 20q2 3 4 0";break;
                case "own":d="M5 3h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2V5q0-2 2-2z";break;
                case "own-on":d="M5 3h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2V5q0-2 2-2z M6 12l1.5-1.5 3 3 6-6L18 9l-7.5 7.5z";break;
                case "ignore-on":d="M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z M6.5 8l1.5-1.5 9.5 9.5-1.5 1.5z";break;
                case "ignore":d="M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0 M6 6l12 12";break;
                case "home": d="M3 10.5L12 3l9 7.5V21h-6v-7H9v7H3z";break;
                case "deals": d="M3 4h9l9 9-8 8-10-10z M7.7 8h.2";break;
                case "wishlist": d="M6 3.5h12v17l-6-4-6 4z";break;
                case "library": d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20 M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z";break;
                case "grid": d="M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z";break;
                case "list": d="M3 5h2 M9 5h12 M3 12h2 M9 12h12 M3 19h2 M9 19h12";break;
                case "menu": d="M3 6h18 M3 12h13 M3 18h18";break;
                case "account": d="M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0 M15 10a3 3 0 1 1-6 0a3 3 0 1 1 6 0 M5.4 18c2.7-4.2 10.5-4.2 13.2 0";break;
                case "search": d="M16.5 10a6.5 6.5 0 1 1-13 0a6.5 6.5 0 1 1 13 0 M15 15l6 6";break;
                case "close": d="M5 5l14 14 M19 5L5 19";break;
                case "back": d="M20 12H4 M10 5l-7 7 7 7";break;
                case "next": d="M9 5l7 7-7 7";break;
                case "sort": d="M3 6h18 M3 12h13 M3 18h8";break;
                case "PC": d="M2.5 4h19v13h-19z M8 21h8 M12 17v4";break;
                case "Xbox": d="M3 14l2-6q1-2 4-2l3 1 3-1q3 0 4 2l2 6q2 7-3 4l-3-3H9l-3 3q-5 3-3-4z M7 10v4 M5 12h4 M16 10h.1 M18 12h.1";break;
                case "PlayStation": d="M7 4l4-2v17l-4 2z M14 5l3-1 2 15-4 1z";break;
                case "Switch": d="M6 4h12q3 0 3 3v10q0 3-3 3H6q-3 0-3-3V7q0-3 3-3z M8 4v16 M16 4v16 M5.6 9h.1 M18.3 15h.1";break;
                case "Other": d="M4 5h6v6H4z M14 5h6v6h-6z M4 15h6v5H4z M14 15h6v5h-6z";break;
                case "refresh": d="M20 9a8 8 0 1 0 .3 6 M20 3v6h-6";break;
                case "check": d="M5 12.5l4.5 4.5L19 7";break;
                case "external": d="M7 17L17 7 M8 7h9v9";break;
                case "download": d="M12 3v12 M7 10l5 5 5-5 M5 19h14";break;
                case "clock": d="M21 12a9 9 0 1 1-18 0a9 9 0 1 1 18 0z M12 7v5l3.5 2";break;
                case "tag": d="M3 5a2 2 0 0 1 2-2h6l9 9-7 7-9-9V5z M8 8h.01";break;
                default: d="M4 12h16";
            }
            boolean filled=name.endsWith("-on");
            String key=filled?d+":f":d;
            Path cached=PATH_CACHE.get(key);
            if(cached==null){
                cached=PathParser.createPathFromPathData(d);
                if(filled)cached.setFillType(Path.FillType.EVEN_ODD);
                PATH_CACHE.put(key,cached);
            }
            path=cached;
            paint.setStyle(filled?Paint.Style.FILL:Paint.Style.STROKE);paint.setStrokeWidth(1.8f);paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);paint.setColor(color);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            float scale=Math.min(getWidth(),getHeight())/24f;
            canvas.save();canvas.translate((getWidth()-24*scale)/2,(getHeight()-24*scale)/2);
            canvas.scale(scale,scale);canvas.drawPath(path,paint);canvas.restore();
        }
    }
}
