package in.rupeeraid.mobile;

import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONObject;
import static in.rupeeraid.mobile.MarketWidgets.*;

/** ListView recycles game rows. Only section controls and the small carousel are retained. */
final class DealFeed extends BaseAdapter {
    private final MarketWidgets w;
    private final Consumer<JSONObject> open;
    private final List<Object> items=new ArrayList<>();
    private final String platform;
    private final java.util.Set<String> drm;
    private final java.util.Map<JSONObject,RowData> rendered=new java.util.IdentityHashMap<>();
    private final java.util.Map<JSONObject,String[]> libraryArt=new java.util.IdentityHashMap<>();
    private static final class RowData{
        final JSONObject offer;
        final String art,fallback,price,original,shop;
        final long updatedEpoch;
        final Market.LowPeriod period;
        RowData(JSONObject game,String platform,java.util.Set<String> drm){
            art=Market.art(game,"banner300","banner145","banner400","boxart");
            fallback=Market.art(game,"banner145");
            offer=Market.best(game,platform,drm);period=Market.lowPeriod(offer);
            price=offer==null?"—":money(offer.optLong("paise"));
            shop=offer==null?"":Market.text(offer,"shop");
            updatedEpoch=offer==null?-1:epochSeconds(Market.text(offer,"updated"));
            original=offer!=null && offer.has("regular")?"Original "+money(offer.optLong("regular")):"Original price unavailable";
        }
    }
    private final java.util.Set<Integer> wishlistRows=new java.util.HashSet<>();
    private final java.util.function.Predicate<JSONObject> alertEnabled;
    private final java.util.function.Predicate<JSONObject> priceLoading;
    private final Consumer<JSONObject> editAlert;

    DealFeed(MarketWidgets widgets,String platform,Consumer<JSONObject> open) {
        this(widgets,platform,DrmFilter.saved(widgets.context),open,g->false,g->{},g->false);
    }
    DealFeed(MarketWidgets widgets,String platform,java.util.Set<String> drm,Consumer<JSONObject> open,
             java.util.function.Predicate<JSONObject> alertEnabled, Consumer<JSONObject> editAlert) {
        this(widgets,platform,drm,open,alertEnabled,editAlert,g->false);
    }
    DealFeed(MarketWidgets widgets,String platform,java.util.Set<String> drm,Consumer<JSONObject> open,
             java.util.function.Predicate<JSONObject> alertEnabled, Consumer<JSONObject> editAlert,
             java.util.function.Predicate<JSONObject> priceLoading) {
        this.drm=drm;this.w=widgets;this.platform=platform;this.open=open;this.alertEnabled=alertEnabled;this.editAlert=editAlert;this.priceLoading=priceLoading;
    }
    void add(View header) { items.add(header); }
    private static final int TYPE_DEAL_ROW=0,TYPE_LIBRARY_PAIR=1;
    void addLibrary(List<JSONObject> games){
        for(int i=0;i<games.size();i+=2)items.add(games.subList(i,Math.min(i+2,games.size())));
    }
    private final class LibraryPairRow extends LinearLayout {
        final LinearLayout[] tiles=new LinearLayout[2];
        final ImageView[] arts=new ImageView[2];
        final TextView[] titles=new TextView[2];
        final JSONObject[] games=new JSONObject[2];
        LibraryPairRow(){
            super(w.context);
            setGravity(Gravity.CENTER_VERTICAL);
            w.pad(this,12,4,12,5);
            for(int i=0;i<2;i++){
                final int slot=i;
                LinearLayout tile=w.column();
                LinearLayout.LayoutParams lp=w.flex();lp.setMargins(w.dp(4),0,w.dp(4),0);
                addView(tile,lp);
                tile.setClipToOutline(true);
                w.action(tile,w.shape(PANEL,16),()->{if(games[slot]!=null)open.accept(games[slot]);});
                FrameLayout banner=new FrameLayout(w.context);
                tile.addView(banner,new LinearLayout.LayoutParams(-1,w.dp(88)));
                ImageView art=w.artView();
                banner.addView(art);
                TextView owned=w.badge("OWNED",true);
                FrameLayout.LayoutParams mark=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);
                mark.setMargins(0,w.dp(6),w.dp(6),0);
                banner.addView(owned,mark);
                TextView title=w.text("",14,WHITE,true);
                w.ellipsis(title,1);w.pad(title,10,9,10,10);
                tile.addView(title);
                tiles[i]=tile;arts[i]=art;titles[i]=title;
            }
        }
        void bind(List<?> pair){
            for(int i=0;i<2;i++){
                if(i>=pair.size()){
                    games[i]=null;
                    tiles[i].setVisibility(INVISIBLE);
                    tiles[i].setClickable(false);
                    continue;
                }
                JSONObject game=(JSONObject)pair.get(i);
                games[i]=game;
                tiles[i].setVisibility(VISIBLE);
                tiles[i].setClickable(true);
                String[] urls=libraryArt.get(game);
                if(urls==null){
                    urls=new String[]{Market.art(game,"banner400","banner300","boxart"),Market.art(game,"banner300","banner145")};
                    libraryArt.put(game,urls);
                }
                w.artUrl(arts[i],urls[0],urls[1]);
                titles[i].setText(Market.text(game,"title"));
            }
        }
    }
    void addGames(List<JSONObject> games,int limit) { addGames(games,limit,false); }
    void addGames(List<JSONObject> games,int limit,boolean wishlist) {
        for(JSONObject game:games.subList(0,Math.min(games.size(),limit))){
            if(wishlist)wishlistRows.add(items.size());
            items.add(game);
        }
    }
    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int position) { return items.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return items.get(position) instanceof JSONObject; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int position) {
        Object item=items.get(position);
        if(item instanceof JSONObject)return TYPE_DEAL_ROW;
        if(item instanceof List)return TYPE_LIBRARY_PAIR;
        return IGNORE_ITEM_VIEW_TYPE;
    }
    @Override public View getView(int position,View recycled,ViewGroup parent) {
        Object item=items.get(position);
        if(item instanceof View)return (View)item;
        if(item instanceof List){
            LibraryPairRow pair=recycled instanceof LibraryPairRow?(LibraryPairRow)recycled:new LibraryPairRow();
            pair.bind((List<?>)item);return pair;
        }
        DealRow row=recycled instanceof DealRow?(DealRow)recycled:new DealRow();
        row.bind((JSONObject)item,wishlistRows.contains(position));return row;
    }
    private final class DealRow extends LinearLayout {
        final ImageView art;
        final TextView title,metadata,price,cut,low,storeLow;
        final LinearLayout marks;
        final FrameLayout alert;
        final Icon bellOff,bellOn;
        final android.graphics.drawable.Drawable alertBgOff,alertBgOn;
        final int artWidth,artHeight;
        boolean alertActive;
        JSONObject game;
        DealRow() {
            super(w.context);
            setOrientation(VERTICAL);
            LinearLayout bar=w.row();addView(bar,new LayoutParams(-1,-2));
            boolean compact=w.context.getSharedPreferences("appearance",0).getBoolean("compactRows",false);
            w.pad(this,16,compact?2:4,16,compact?3:5);
            w.action(bar,w.shape(PANEL,17),()->open.accept(game));
            w.pad(bar,0,0,6,0);
            bar.setClipToOutline(true);
            int width=w.context.getResources().getConfiguration().screenWidthDp;
            art=w.artView();
            artWidth=w.dp(Math.min(compact?124:158,Math.round(width*(compact?.31f:.36f))));
            artHeight=Math.round(artWidth*215f/460f);
            bar.setMinimumHeight(artHeight);
            bar.addView(art,new LayoutParams(artWidth,LayoutParams.MATCH_PARENT));
            LinearLayout info=w.column();w.pad(info,10,5,6,5);bar.addView(info,w.flex());
            title=w.text("",15,WHITE,true);w.ellipsis(title,2);info.addView(title);
            metadata=w.text("",11,MUTED,false);w.ellipsis(metadata,1);w.pad(metadata,0,4,0,0);info.addView(metadata);
            LinearLayout values=w.column();values.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            w.pad(values,0,4,10,4);bar.addView(values,new LayoutParams(-2,-2));
            price=w.text("",17,WHITE,true);price.setGravity(Gravity.END);values.addView(price);
            marks=w.row();marks.setGravity(Gravity.END);w.pad(marks,0,3,0,0);values.addView(marks);
            low=w.badge("HL",true);low.setContentDescription("Historical low");marks.addView(low);
            storeLow=w.badge("S",false);storeLow.setContentDescription("Store low");
            LayoutParams storeLp=new LayoutParams(-2,-2);storeLp.leftMargin=w.dp(3);marks.addView(storeLow,storeLp);
            cut=w.badge("",false);LayoutParams badgeLp=new LayoutParams(-2,-2);badgeLp.leftMargin=w.dp(3);
            marks.addView(cut,badgeLp);
            alert=new FrameLayout(w.context);
            bellOff=new Icon(w.context,"bell",MUTED);bellOn=new Icon(w.context,"bell-on",ACCENT);
            for(Icon icon:new Icon[]{bellOff,bellOn})alert.addView(icon,new FrameLayout.LayoutParams(w.dp(19),w.dp(19),Gravity.CENTER));
            android.content.res.ColorStateList ripple=android.content.res.ColorStateList.valueOf((ACCENT&0x00ffffff)|0x33000000);
            alertBgOff=new android.graphics.drawable.RippleDrawable(ripple,w.shape(PANEL,12),new ColorDrawable(0xffffffff));
            alertBgOn=new android.graphics.drawable.RippleDrawable(ripple,w.shape(ACCENT_SURFACE,12),new ColorDrawable(0xffffffff));
            w.action(alert,w.shape(PANEL,12),()->{if(game!=null)editAlert.accept(game);});
            alert.setBackground(alertBgOff);
            bar.addView(alert,new LayoutParams(w.dp(48),w.dp(48)));
            
        }
        void bind(JSONObject value,boolean wishlist) {
            game=value;title.setText(Market.text(game,"title"));
            RowData display=rendered.get(game);
            boolean loading=priceLoading.test(game);
            if(display==null || display.offer!=null && !Market.active(display.offer,System.currentTimeMillis()/1000)){
                display=new RowData(game,platform,drm);rendered.put(game,display);
            }
            w.rowArt(art,display.art,display.fallback,artWidth,artHeight);
            JSONObject offer=display.offer;
            alert.setVisibility(wishlist?VISIBLE:GONE);
            if(wishlist){
                boolean on=alertEnabled.test(game);
                if(alertActive!=on){
                    alertActive=on;
                    alert.setBackground(on?alertBgOn:alertBgOff);
                    alert.setElevation(on?w.dp(5):0);
                }
                bellOff.setVisibility(on?GONE:VISIBLE);bellOn.setVisibility(on?VISIBLE:GONE);
                alert.setSelected(on);alert.setContentDescription((on?"Alert on for ":"Alert off for ")+Market.text(game,"title"));
                alert.setTooltipText(on?"Edit price alert":"Set price alert");
            }
            metadata.setPaintFlags(metadata.getPaintFlags() & ~android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
            if(offer==null){
                metadata.setText(loading?"Loading prices…":Market.NO_PRICE);price.setText(loading?"…":"—");w.priceStyle(price,Market.LowPeriod.NONE);price.setTextColor(MUTED);
                marks.setVisibility(GONE);
            }else{
                String age=ageFromEpoch(display.updatedEpoch);
                if(wishlist){
                    boolean regular=offer.has("regular");
                    metadata.setText(display.original);
                    if(regular && offer.optLong("regular")>offer.optLong("paise"))
                        metadata.setPaintFlags(metadata.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                }else metadata.setText(display.shop+(age.isEmpty()?"":"  ·  "+age));
                price.setText(display.price);Market.LowPeriod tier=display.period;
                boolean marked=tier!=Market.LowPeriod.NONE;w.priceStyle(price,tier);
                low.setText(tier.badge);low.setContentDescription(tier.description);w.tierBadge(low,tier,true);low.setVisibility(marked?VISIBLE:GONE);
                boolean store=Market.storeLow(offer);storeLow.setVisibility(store?VISIBLE:GONE);
                int discount=offer.optInt("cut");
                cut.setText("−"+discount+"%");cut.setVisibility(discount>0?VISIBLE:GONE);
                w.tierBadge(cut,tier,false);
                marks.setVisibility(marked||store||discount>0?VISIBLE:GONE);
            }
        }
    }
}
