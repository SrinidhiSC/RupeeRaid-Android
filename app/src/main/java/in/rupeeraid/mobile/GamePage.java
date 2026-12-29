package in.rupeeraid.mobile;

import android.app.AlertDialog;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.time.Instant;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
import static in.rupeeraid.mobile.MarketWidgets.*;

/** A single game keeps its selected tab and DRM filter across foreground updates. */
final class GamePage {
    private static final String[][] TABS={{"offers","Offers"},{"history","Price history"},
            {"series","Series"},{"subscriptions","Subscriptions"},{"giveaways","Giveaways"},{"about","About"},{"stats","Community"}};
    private static final java.time.format.DateTimeFormatter SAME_YEAR_FMT=java.time.format.DateTimeFormatter.ofPattern("MMM d",Locale.ENGLISH);
    private static final java.time.format.DateTimeFormatter FULL_DATE_FMT=java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy",Locale.ENGLISH);
    private static final java.util.regex.Pattern NON_ALNUM=java.util.regex.Pattern.compile("[^a-z0-9]+");
    final String id;
    String tab="offers",offerMessage="";
    boolean offersPending;
    private final MarketScreen screen;
    private final MainActivity a;
    private final MarketWidgets w;
    private final Map<String,JSONObject> loaded=new HashMap<>();
    private final Set<String> waiting=new HashSet<>();
    private final Map<String,Integer> visible=new HashMap<>();
    private JSONObject game;
    private String platform,historyKey="history";
    private final Set<String> selectedDrm=new LinkedHashSet<>(),expandedBundles=new HashSet<>();
    private LinearLayout steamRating;
    private TextView heroInfo,heroShop;
    private LinearLayout hero,offerHeader,actions;
    private View heroLoading;
    private ImageView cover;
    private String heroUrl="",heroFallback="";
    private int requestGeneration;
    private boolean redrawQueued,aboutExpanded;
    private int historyShop=-1,scrollY,tabX;
    private LinearLayout content,tabRow;
    private ScrollView scroll;
    private HorizontalScrollView tabs;
    GamePage(MarketScreen screen,MainActivity a,MarketWidgets w,String id){this.screen=screen;this.a=a;this.w=w;this.id=id;selectedDrm.addAll(DrmFilter.saved(a));}
    void remember(){if(scroll!=null){scrollY=scroll.getScrollY();tabX=tabs==null?0:tabs.getScrollX();}}
    void mount(LinearLayout page,JSONObject game,String platform,String origin){
        this.game=game;this.platform=platform;scroll=(ScrollView)page.getParent();
        FrameLayout heroFrame=new FrameLayout(a);page.addView(heroFrame);
        hero=w.row();hero.setGravity(Gravity.TOP);w.pad(hero,12,14,12,14);
        android.graphics.drawable.GradientDrawable heroBg=new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{ACCENT_SURFACE,BG});heroBg.setCornerRadius(w.dp(20));heroBg.setStroke(w.dp(1),LINE);hero.setBackground(heroBg);heroFrame.addView(hero);
        hero.setVisibility(View.INVISIBLE);
        heroLoading=w.loadingRows("Loading game overview");heroLoading.setBackground(w.shape(PANEL,20));
        heroFrame.addView(heroLoading,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout artwork=new FrameLayout(a);artwork.setClipToOutline(true);
        w.action(artwork,w.shape(PANEL,14),()->{if(!heroUrl.isEmpty())MarketWidgets.showImageViewer(a,heroUrl,heroFallback,Market.text(this.game,"title"));});
        artwork.setContentDescription("Zoom cover image");
        hero.addView(artwork,new LinearLayout.LayoutParams(w.dp(104),w.dp(150)));
        cover=w.artView();artwork.addView(cover,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout head=w.column();w.pad(head,14,3,0,0);head.setMinimumHeight(w.dp(150));hero.addView(head,new LinearLayout.LayoutParams(0,-2,1));
        String type=Market.text(game,"type");
        line(head,PricingRegion.current.name().toUpperCase(Locale.ROOT)+" / "+(type.isEmpty()?"GAME":type.toUpperCase(Locale.ROOT))+" · PC",10,LILAC,true,0);
        line(head,Market.text(game,"title"),24,WHITE,true,5);
        heroInfo=w.text("",12,MUTED,false);w.pad(heroInfo,0,6,0,0);head.addView(heroInfo);
        offerHeader=w.column();head.addView(offerHeader);
        head.addView(new View(a),new LinearLayout.LayoutParams(1,0,1));
        LinearLayout footer=w.row();footer.setGravity(Gravity.BOTTOM);head.addView(footer);
        heroShop=w.text("",12,MUTED,false);w.pad(heroShop,0,4,5,0);footer.addView(heroShop,w.flex());
        steamRating=w.row();footer.addView(steamRating);showHeroInfo();
        actions=w.row();w.pad(actions,0,13,0,8);page.addView(actions);
        bindGameControls();
        tabs=new HorizontalScrollView(a);tabs.setHorizontalScrollBarEnabled(false);tabRow=w.row();tabs.addView(tabRow);
        LinearLayout.LayoutParams spacing=new LinearLayout.LayoutParams(-1,-2);spacing.topMargin=w.dp(12);page.addView(tabs,spacing);
        content=w.column();page.addView(content);
        if(a.catalogAvailable() && !loaded.containsKey("about"))request("about");
        paintTabs(false);paintContent();
        final int oldY=scrollY,oldX=tabX;ScrollView current=scroll;HorizontalScrollView strip=tabs;
        current.post(()->{if(current.isAttachedToWindow()){current.scrollTo(0,oldY);strip.scrollTo(oldX,0);}});
    }
    void update(JSONObject latest){
        game=latest;
        showHeroInfo();
        bindGameControls();
        paintContent();
    }
    void refreshActions(){
        if(actions!=null)bindActionButtons();
    }
    private void bindGameControls(){
        LinearLayout head=offerHeader;
        head.removeAllViews();
        JSONObject lead=Market.best(game,platform,selectedDrm);
        if(lead!=null){
            LinearLayout chips=w.row();w.pad(chips,0,8,0,0);head.addView(chips);
            Market.LowPeriod tier=Market.lowPeriod(lead);
            if(tier!=Market.LowPeriod.NONE){TextView mark=w.badge(tier.badge,false);w.tierBadge(mark,tier,true);w.addBadge(chips,mark);}
            if(Market.storeLow(lead))w.addBadge(chips,w.badge("S",true));
            if(lead.optInt("cut")>0){TextView cut=w.badge("−"+lead.optInt("cut")+"%",false);w.tierBadge(cut,tier,false);w.addBadge(chips,cut);}
        }
        heroShop.setText(Market.text(lead,"shop"));
        bindActionButtons();
    }
    private void bindActionButtons(){
        actions.removeAllViews();
        boolean wished=member("wishlist"),owned=member("library"),ignored=member("ignored");
        boolean notifying=a.gameRule(id)!=null;
        action(actions,wished?"heart-on":"heart",wished?"Wishlisted":"Wishlist",wished,()->change("wishlist",!wished));
        action(actions,notifying?"bell-on":"bell",notifying?"Alert on":"Notify",notifying,()->{
            if(wished)screen.wishlistBell(id);
            else android.widget.Toast.makeText(a,"Add this game to your Wishlist, then tap its bell.",android.widget.Toast.LENGTH_LONG).show();
        });
        action(actions,owned?"own-on":"own",owned?"Owned":"Own",owned,()->change("library",!owned));
        action(actions,ignored?"ignore-on":"ignore",ignored?"Ignored":"Ignore",ignored,()->change("ignored",!ignored));
    }
    private JSONObject info(){
        JSONObject page=loaded.get("about");return page==null?null:page.optJSONObject("data");
    }
    private void showHeroInfo(){
        JSONObject info=info();String release=Market.text(info,"releaseDate");String developer=info==null?"":names(info.optJSONArray("developers"));
        if(developer.contains(" · "))developer=developer.substring(0,developer.indexOf(" · "));
        String metadata=String.join("  ·  ",nonempty(release.isEmpty()?"":release.substring(0,Math.min(4,release.length())),developer));
        steamRating.removeAllViews();
        if(info!=null)for(JSONObject review:Market.objects(info.optJSONArray("reviews"))){
            if("Steam".equalsIgnoreCase(Market.text(review,"source")) && validScore(review)){
                rating(steamRating,review,true);break;
            }
        }
        heroInfo.setText(metadata);heroInfo.setVisibility(metadata.isEmpty()?View.GONE:View.VISIBLE);w.ellipsis(heroInfo,2);
        if(a.catalogAvailable() && !loaded.containsKey("about"))return;
        String portrait=info==null?"":Market.art(info,"boxart");
        if(portrait.isEmpty())portrait=Market.art(game,"boxart");
        String banner=Market.art(game,"banner600","banner400","banner300","banner145");
        String url=portrait.isEmpty()?banner:portrait;
        heroUrl=url;
        heroFallback=banner.equals(url)?"":banner;
        ImageView target=cover;
        target.setTag(R.id.tag_image_title,Market.text(game,"title"));
        w.heroArt(target,url,!portrait.isEmpty(),()->{
            if(a.isFinishing() || a.isDestroyed() || target!=cover || !screen.isGame(this))return;
            boolean firstReveal=hero.getVisibility()!=View.VISIBLE;
            heroLoading.setVisibility(View.GONE);hero.setVisibility(View.VISIBLE);
            if(firstReveal && motion(a)){
                hero.setAlpha(.85f);hero.animate().alpha(1f).setDuration(150).start();
            }
        });
    }
    private static List<String> nonempty(String... values){List<String> result=new ArrayList<>();for(String value:values)if(!value.isEmpty())result.add(value);return result;}
    private boolean member(String list){return Market.contains(a.data.optJSONArray(list),id);}
    private void change(String list,boolean add){
        if(!add && list.equals("library")){
            new AlertDialog.Builder(a).setTitle("Remove from Collection?").setMessage("This removes the game and its copies from your IsThereAnyDeal Collection.")
                .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,i)->a.changeList(game,list,false)).show();
        }else if(!add && list.equals("wishlist") && a.rule(id)!=null && !a.catalogAvailable()){
            new AlertDialog.Builder(a).setTitle("Remove from Wishlist?").setMessage("Your alert needs Wishlist access to check prices. Removing this game also turns off its alert on this phone.")
                .setNegativeButton("Cancel",null).setPositiveButton("Remove",(d,i)->a.changeList(game,list,false)).show();
        }else a.changeList(game,list,add);
    }
    private void action(LinearLayout parent,String icon,String label,boolean active,Runnable click){
        LinearLayout button=w.row();button.setGravity(Gravity.CENTER);
        w.pad(button,6,0,6,0);
        int iconColor=active?LILAC:MUTED;
        button.addView(new Icon(a,icon,iconColor),new LinearLayout.LayoutParams(w.dp(15),w.dp(15)));
        TextView caption=w.text(label,11.5f,active?LILAC:WHITE,true);
        caption.setSingleLine();caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        caption.setPadding(w.dp(4),0,0,0);button.addView(caption);
        android.graphics.drawable.GradientDrawable bg=active
                ?w.bordered(ACCENT_SURFACE,ACCENT,1,20)
                :w.bordered(RAISED,LINE,1,20);
        w.action(button,bg,click);button.setContentDescription(label+" for "+Market.text(game,"title"));
        button.setSelected(active);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,w.dp(38),1);
        if(parent.getChildCount()>0)lp.setMarginStart(w.dp(6));
        parent.addView(button,lp);
    }
    private void paintTabs(boolean reveal){
        tabRow.removeAllViews();
        for(String[] item:TABS){
            String key=item[0];boolean active=tab.equals(key);
            LinearLayout cell=w.column();TextView text=w.text(item[1],14,active?WHITE:MUTED,active);text.setGravity(Gravity.CENTER);
            w.pad(text,12,0,12,0);cell.addView(text,new LinearLayout.LayoutParams(-2,w.dp(41)));
            View bar=new View(a);bar.setBackgroundColor(active?ACCENT:LINE);cell.addView(bar,new LinearLayout.LayoutParams(-1,w.dp(active?3:1)));
            w.action(cell,w.shape(BG,2),()->{if(!tab.equals(key)){tab=key;paintTabs(true);paintContent();}});cell.setSelected(active);cell.setContentDescription(item[1]+" tab");
            tabRow.addView(cell);
            if(active && reveal)cell.post(()->{
                if(cell.getLeft()<tabs.getScrollX() || cell.getRight()>tabs.getScrollX()+tabs.getWidth())
                    tabs.smoothScrollTo(Math.max(0,cell.getLeft()-(tabs.getWidth()-cell.getWidth())/2),0);
            });
        }
    }
    private void paintContent(){
        loaded.entrySet().removeIf(entry-> !entry.getValue().has("message") &&
                !MobileApi.fresh(entry.getValue().optLong("saved"),MainActivity.now()));
        if(a.catalogAvailable() && !loaded.containsKey("about"))request("about");
        content.removeAllViews();
        if(tab.equals("offers")){offerOverview();return;}
        String active=tab;
        if(active.equals("series"))line(content,"Games matching “"+GameCatalog.seriesQuery(Market.text(game,"title"))+"”. ITAD does not publish official series membership.",13,MUTED,false,14);
        if(active.equals("history")){
            String[] options={"Past three months","Past year","All available history"};String[] keys={"history","historyYear","historyAll"};
            button(content,"Period  ·  "+options[Arrays.asList(keys).indexOf(historyKey)],()->new AlertDialog.Builder(a)
                .setTitle("Price history period").setItems(options,(d,i)->{historyKey=keys[i];paintContent();}).show());
        }
        if(active.equals("about") && info()!=null && !loaded.containsKey("editorial"))request("editorial");
        String key=active.equals("history")?historyKey:active;
        JSONObject page=loaded.get(key);
        if(page==null){
            content.addView(w.loadingRows("Loading game details"));
            request(key);return;
        }
        Object data=page.opt("data");String message=Market.text(page,"message");
        if(!message.isEmpty()){
            line(content,message,14,LILAC,false,13);
            if(page.optBoolean("needsKey"))button(content,"Add personal API key",a::editKey);
            else button(content,"Retry",()->{loaded.remove(key);paintContent();});
        }
        JSONArray rows=data instanceof JSONArray?(JSONArray)data:null;
        if(rows!=null)switch(active){
            case "series":related(rows);break;
            case "giveaways":giveaways(rows);break;
            case "subscriptions":subscriptions(rows);break;
            case "history":history(rows);break;
        }
        if(data instanceof JSONObject){if(active.equals("about"))about((JSONObject)data);else stats((JSONObject)data);}
        if(active.equals("stats") && !(data instanceof JSONObject) && info()!=null)stats(new JSONObject());
        if(data!=null && page.optLong("saved")>0){
            String savedAge=age(Instant.ofEpochSecond(page.optLong("saved")).toString());
            if(!savedAge.isEmpty())line(content,"Saved "+savedAge.toLowerCase(Locale.ROOT),11,MUTED,false,14);
        }
        if(active.equals("series"))button(content,"Search other titles",()->screen.relatedSearch(GameCatalog.seriesQuery(Market.text(game,"title"))));
    }
    private void request(String key){
        if(!waiting.add(key))return;
        int generation=requestGeneration;
        boolean supplement=key.equals("editorial") || key.equals("memberships") || key.equals("relations");
        JSONObject target=game;
        if(supplement && info()!=null){
            target=new JSONObject();
            try{
                target.put("id",id).put("title",game.getString("title")).put("appid",info().optInt("appid"));
                String slug=Market.text(info(),"slug");
                target.put("slug",slug.isEmpty()?Market.text(game,"slug"):slug);
            }catch(org.json.JSONException invalid){target=game;}
        }
        a.gameSection(target,key,result->{
            if(generation!=requestGeneration)return;
            waiting.remove(key);loaded.put(key,result);
            if(a.isFinishing() || a.isDestroyed() || !screen.isGame(this))return;
            if(key.equals("about"))showHeroInfo();
            if(!redrawQueued && (tab.equals("offers") || tab.equals(key) || tab.equals("about") && key.equals("editorial") || tab.equals("stats") && key.equals("about") || tab.equals("history") && historyKey.equals(key))){
                redrawQueued=true;
                android.view.Choreographer.getInstance().postFrameCallback(time->{
                    redrawQueued=false;if(!a.isFinishing() && !a.isDestroyed() && screen.isGame(this))paintContent();
                });
            }
        });
    }
    void credentialsChanged(){requestGeneration++;waiting.clear();loaded.clear();}
    private void line(LinearLayout box,String value,float size,int color,boolean bold,int top){
        if(value.isEmpty())return;TextView v=w.text(value,size,color,bold);w.pad(v,0,top,0,0);box.addView(v);
    }
    private void button(LinearLayout box,String label,Runnable click){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=w.dp(7);box.addView(w.button(label,false,click),lp);
    }
    private LinearLayout card(){
        LinearLayout box=w.column();box.setBackground(w.shape(PANEL,16));w.pad(box,11,8,11,8);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=w.dp(7);content.addView(box,lp);return box;
    }
    private void link(LinearLayout box,String label,String url){
        Uri u=Uri.parse(url);if("https".equalsIgnoreCase(u.getScheme()) && u.getHost()!=null && u.getUserInfo()==null && !MainActivity.providerPage(u))button(box,label+"  ↗",()->a.open(u));
    }
    private static String names(JSONArray rows){
        Set<String> values=new LinkedHashSet<>();
        if(rows!=null)for(int i=0;i<rows.length();i++){
            Object raw=rows.opt(i);String s=raw instanceof JSONObject?Market.text((JSONObject)raw,"name"):raw instanceof String?(String)raw:"";
            if(!s.isEmpty())values.add(s);
        }return String.join(" · ",values);
    }
    static String date(String raw){return raw.length()>=10?raw.substring(0,10):raw;}
    static String localPriceDate(String raw){
        if(raw.isEmpty())return "";
        try{return Instant.parse(raw).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();}
        catch(java.time.DateTimeException invalid){return date(raw);}
    }
    private static boolean ended(JSONObject row){
        String end=Market.text(row,"expiry");try{return !end.isEmpty() && !Instant.parse(end).isAfter(Instant.now());}catch(Exception e){return false;}
    }
    private void chooseDrm(){
        DrmFilter.choose(a,selectedDrm,values->{
            selectedDrm.clear();selectedDrm.addAll(values);
            bindGameControls();paintContent();
        });
    }
    private void offers(){
        List<JSONObject> rows=Market.offers(game,platform);
        List<JSONObject> filtered=new ArrayList<>();
        for(JSONObject row:rows)if(DrmFilter.matches(row,selectedDrm))filtered.add(row);
        JSONObject bestOffer=Market.best(game,platform,selectedDrm);
        int bestShop=bestOffer==null?-1:bestOffer.optInt("shopId",-1);

        LinearLayout heading=w.row();heading.setGravity(Gravity.CENTER_VERTICAL);
        w.pad(heading,0,14,0,4);content.addView(heading);
        LinearLayout titleWrap=w.row();titleWrap.setGravity(Gravity.CENTER_VERTICAL);
        titleWrap.addView(w.text("Prices",17,WHITE,true));
        if(!filtered.isEmpty()){
            TextView count=w.text(" ("+filtered.size()+")",14,MUTED,false);
            titleWrap.addView(count);
        }
        heading.addView(titleWrap,w.flex());

        String choice=DrmFilter.label(selectedDrm);
        TextView filter=w.text("DRM · "+choice+"  ▾",12,LILAC,true);filter.setGravity(Gravity.CENTER);
        w.pad(filter,12,0,12,0);w.action(filter,w.bordered(PANEL,LINE,1,18),this::chooseDrm);
        filter.setContentDescription("Filter by DRM, "+choice);
        heading.addView(filter,new LinearLayout.LayoutParams(-2,w.dp(34)));

        if(!offerMessage.isEmpty())line(content,offerMessage,13,LILAC,false,6);
        Map<Integer,JSONObject> storeRecords=new LinkedHashMap<>();
        for(JSONObject item:Market.objects(rowsFor("lows"))){
            JSONObject shop=item.optJSONObject("shop");
            if(Market.nativeAmount(shop,item.optJSONObject("price"))<0)continue;
            storeRecords.put(Market.shopId(shop),item);
        }
        Set<Integer> displayed=new HashSet<>();
        boolean matched=false;
        for(JSONObject row:filtered){
            matched=true;
            boolean verified=row.has("paise");
            Market.LowPeriod period=Market.lowPeriod(row);
            int shopId=row.optInt("shopId",-1);displayed.add(shopId);
            String shopName=Market.text(row,"shop");
            boolean isBest=verified && bestShop>=0 && shopId==bestShop;

            LinearLayout box=w.column();
            int cardBg=isBest?androidx.core.graphics.ColorUtils.blendARGB(PANEL,ACCENT,.06f):PANEL;
            int cardStroke=isBest?androidx.core.graphics.ColorUtils.blendARGB(LINE,ACCENT,.55f):LINE;
            box.setBackground(w.bordered(cardBg,cardStroke,1,14));
            w.pad(box,13,11,13,11);
            LinearLayout.LayoutParams boxLp=new LinearLayout.LayoutParams(-1,-2);boxLp.topMargin=w.dp(8);
            content.addView(box,boxLp);

            // Row 1: Store name + wrapping status chips on left; old price, cut, current price anchored top-right
            LinearLayout top=w.row();top.setGravity(Gravity.TOP);box.addView(top);
            WrapLayout leftWrap=new WrapLayout(a,w.dp(6),w.dp(4));
            TextView storeTv=w.text(shopName,14.5f,WHITE,true);w.ellipsis(storeTv,1);
            leftWrap.addView(storeTv);

            if(verified && period!=Market.LowPeriod.NONE){
                String tierLabel=period==Market.LowPeriod.ALL_TIME||period==Market.LowPeriod.NEAR_ALL?"All-time low"
                        :period==Market.LowPeriod.YEAR?"1Y low":"3M low";
                int tc=lowColor(period);
                leftWrap.addView(miniPill(tierLabel,androidx.core.graphics.ColorUtils.blendARGB(PANEL,tc,.18f),tc,0));
            }
            if(verified && Market.storeLow(row)){
                leftWrap.addView(miniPill("Store low",DARK_GREEN,GREEN,0));
            }
            String drm=names(row.optJSONArray("drm"));
            String drmChip=compactDrmChip(shopName,drm);
            if(!drmChip.isEmpty() && period==Market.LowPeriod.NONE){
                leftWrap.addView(miniPill(drmChip,ACCENT_SURFACE,LILAC,0));
            }
            top.addView(leftWrap,w.flex());

            LinearLayout priceRight=w.row();priceRight.setGravity(Gravity.CENTER_VERTICAL);
            priceRight.setPadding(w.dp(8),0,0,0);
            if(verified && row.optInt("cut")>0){
                TextView regular=w.text(money(row.optLong("regular")),11,MUTED,false);
                regular.setPaintFlags(regular.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                priceRight.addView(regular);
                TextView cutTv=w.text("−"+row.optInt("cut")+"%",11,GREEN,true);
                cutTv.setPadding(w.dp(5),0,w.dp(5),0);
                priceRight.addView(cutTv);
            }
            TextView amount=w.text(verified?money(row.optLong("paise")):"—",15.5f,WHITE,true);
            w.priceStyle(amount,period);
            priceRight.addView(amount);
            top.addView(priceRight);

            // Optional coupon line
            String coupon=Market.text(row,"voucher");
            if(verified && !coupon.isEmpty()){
                TextView voucher=w.text("Coupon  "+coupon,11.5f,GREEN,true);
                voucher.setPadding(0,w.dp(5),0,0);box.addView(voucher);
            }

            // Row 2: Compact metadata (Store low, DRM if not shown above, updated, ends) + Open pill
            JSONObject storeRecord=storeRecords.get(shopId);
            long low=row.optLong("storeLow",-1);
            if(storeRecord!=null){
                long historical=Market.nativeAmount(storeRecord.optJSONObject("shop"),storeRecord.optJSONObject("price"));
                low=low<0?historical:Math.min(low,historical);
            }
            List<String> meta=new ArrayList<>();
            if(!verified)meta.add(Market.NO_PRICE);
            if(low>=0)meta.add("Store low "+money(low));
            if(!drmChip.isEmpty() && period!=Market.LowPeriod.NONE)meta.add(drmChip);
            String updatedAge=age(Market.text(row,"updated"));
            if(!updatedAge.isEmpty())meta.add("Updated "+updatedAge.toLowerCase(Locale.ROOT));
            if(row.optLong("cachedAt")>0)meta.add("Checked "+shortDate(row.optLong("cachedAt")));
            if(row.optLong("expiry")>0)meta.add("Ends "+shortDate(row.optLong("expiry")));

            LinearLayout footer=w.row();footer.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams footLp=new LinearLayout.LayoutParams(-1,-2);footLp.topMargin=w.dp(7);
            box.addView(footer,footLp);
            TextView metaTv=w.text(String.join(" · ",meta),11,MUTED,false);
            w.ellipsis(metaTv,2);footer.addView(metaTv,w.flex());

            Uri retailer=Uri.parse(Market.text(row,"url"));
            if("https".equalsIgnoreCase(retailer.getScheme()) && retailer.getHost()!=null && retailer.getUserInfo()==null && !MainActivity.providerPage(retailer)){
                LinearLayout open=w.row();open.setGravity(Gravity.CENTER);
                w.pad(open,12,6,11,6);open.setMinimumHeight(w.dp(32));
                open.addView(w.text("Open",12,isBest?LILAC:WHITE,true));
                Icon ext=new Icon(a,"external",isBest?LILAC:MUTED);
                LinearLayout.LayoutParams extLp=new LinearLayout.LayoutParams(w.dp(12),w.dp(12));extLp.setMarginStart(w.dp(4));
                open.addView(ext,extLp);
                w.action(open,w.bordered(isBest?ACCENT_SURFACE:RAISED,isBest?ACCENT:LINE,1,10),()->a.open(retailer));
                open.setContentDescription("Open "+shopName);
                LinearLayout.LayoutParams opLp=new LinearLayout.LayoutParams(-2,-2);opLp.setMarginStart(w.dp(8));
                footer.addView(open,opLp);
            }
        }
        if(!matched){
            if(selectedDrm.isEmpty() && offersPending)line(content,"Loading prices…",13,MUTED,false,8);
            else line(content,selectedDrm.isEmpty()?Market.NO_PRICE:"No current offers match the selected DRM.",13,MUTED,false,8);
        }
        if(!selectedDrm.isEmpty())return;
        for(Map.Entry<Integer,JSONObject> entry:storeRecords.entrySet()){
            if(displayed.contains(entry.getKey()))continue;
            JSONObject value=entry.getValue(),shop=value.optJSONObject("shop");
            LinearLayout box=card();
            LinearLayout top=w.row();box.addView(top);
            top.addView(w.text(Market.text(shop,"name"),14.5f,WHITE,true),w.flex());
            top.addView(w.text("—",14,MUTED,true));
            line(box,Market.NO_PRICE+"  ·  Store low "+money(Market.nativeAmount(shop,value.optJSONObject("price"))),11.5f,MUTED,false,4);
        }
    }
    private TextView miniPill(String label,int bg,int fg,int stroke){
        TextView v=w.text(label,9.5f,fg,true);
        v.setSingleLine(true);
        w.pad(v,6,2,6,2);v.setGravity(Gravity.CENTER);
        v.setBackground(w.bordered(bg,stroke,stroke==0?0:1,5));
        return v;
    }
    private static String compactDrmChip(String shop,String drm){
        if(drm.isEmpty())return "";
        if(drm.toLowerCase(Locale.ROOT).contains("drm free") || drm.toLowerCase(Locale.ROOT).contains("drm-free"))return "DRM-Free";
        String first=drm.contains(" · ")?drm.substring(0,drm.indexOf(" · ")):drm;
        if(shop.toLowerCase(Locale.ROOT).contains(first.toLowerCase(Locale.ROOT)))return "";
        return first+" Key";
    }
    private static String shortDate(long epochSec){
        try{
            java.time.LocalDate d=Instant.ofEpochSecond(epochSec).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
            boolean sameYear=d.getYear()==java.time.LocalDate.now().getYear();
            return d.format(sameYear?SAME_YEAR_FMT:FULL_DATE_FMT);
        }catch(Exception e){return date(Instant.ofEpochSecond(epochSec).toString());}
    }
    private void related(JSONArray rows){
        if(rows.length()==0)line(content,"No matching titles returned.",14,MUTED,false,10);
        for(JSONObject item:firstRows(rows))gameRow(content,item);
        more(rows);
    }
    private List<JSONObject> firstRows(JSONArray array){
        List<JSONObject> entries=Market.objects(array);return entries.subList(0,Math.min(entries.size(),visible.getOrDefault(tab,12)));
    }
    private void more(JSONArray rows){
        int limit=visible.getOrDefault(tab,12);
        if(rows.length()>limit)button(content,"Show more ("+(rows.length()-limit)+")",()->{visible.put(tab,limit+12);paintContent();});
    }
    private void gameRow(LinearLayout box,JSONObject item){
        String steamPath=Market.text(item,"steamPath");
        boolean external=Market.text(item,"id").isEmpty();
        if(external && !steamPath.matches("(bundle|sub)/[0-9]+"))return;
        LinearLayout row=w.row();row.setGravity(Gravity.CENTER_VERTICAL);w.pad(row,8,7,9,7);
        FrameLayout artWrap=new FrameLayout(a);artWrap.setBackground(w.bordered(BG,0,0,7));artWrap.setClipToOutline(true);
        ImageView art=w.artView();artWrap.addView(art,new FrameLayout.LayoutParams(-1,-1));
        w.art(art,item,"banner145","banner300","boxart");
        row.addView(artWrap,new LinearLayout.LayoutParams(w.dp(66),w.dp(38)));
        LinearLayout caption=w.column();w.pad(caption,10,0,8,0);row.addView(caption,w.flex());
        TextView titleTv=w.text(Market.text(item,"title"),13.5f,WHITE,true);w.ellipsis(titleTv,1);caption.addView(titleTv);
        JSONObject offer=Market.best(item,Market.ALL,selectedDrm);
        String itemType=Market.text(item,"type");
        String sub=offer==null?("included".equals(itemType)?"Included":itemType.toUpperCase(Locale.ROOT)):Market.text(offer,"shop");
        if(!sub.isEmpty()){
            TextView subTv=w.text(sub,11.5f,MUTED,false);subTv.setPadding(0,w.dp(2),0,0);w.ellipsis(subTv,1);caption.addView(subTv);
        }
        if(offer!=null){
            long p=offer.optLong("paise");
            TextView priceTv=w.text(money(p),13.5f,p==0?lowColor(Market.LowPeriod.ALL_TIME):WHITE,true);
            priceTv.setPadding(0,0,w.dp(5),0);row.addView(priceTv);
        }
        row.addView(new Icon(a,"next",MUTED),new LinearLayout.LayoutParams(w.dp(13),w.dp(13)));
        w.action(row,w.bordered(PANEL,LINE,1,12),()->{if(external)a.open(Uri.parse("https://store.steampowered.com/"+steamPath+"/"));else screen.openRelated(item);});
        row.setContentDescription("Open "+Market.text(item,"title"));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=w.dp(6);box.addView(row,lp);
    }
    private void bundles(JSONArray rows){
        if(rows.length()==0)line(content,"ITAD lists no bundles containing this game.",14,MUTED,false,14);
        for(JSONObject b:firstRows(rows)){
            LinearLayout box=card(),summary=w.column();box.addView(summary);
            String bundleId=b.optString("id",Market.text(b,"title"));boolean open=expandedBundles.contains(bundleId);
            JSONObject page=b.optJSONObject("page");
            LinearLayout heading=w.row();summary.addView(heading);heading.addView(w.text(Market.text(b,"title"),15,WHITE,true),w.flex());
            TextView arrow=w.text(open?"▴":"▾",14,LILAC,true);w.pad(arrow,8,0,0,0);heading.addView(arrow);
            w.action(summary,w.shape(android.graphics.Color.TRANSPARENT,8),()->{if(open)expandedBundles.remove(bundleId);else expandedBundles.add(bundleId);paintContent();});
            w.pad(summary,0,4,2,4);
            line(summary,Market.text(page,"name")+"  ·  "+(ended(b)?"Ended":"Listed")+"  "+date(Market.text(b,"expiry")),13,MUTED,false,5);
            if(!open)continue;
            JSONObject counts=b.optJSONObject("counts");if(counts!=null)line(box,counts.optInt("games")+" games  ·  "+counts.optInt("media")+" media",12,LILAC,false,5);
            int index=0;
            for(JSONObject tier:Market.objects(b.optJSONArray("tiers"))){
                ++index;JSONObject shop=new JSONObject();try{shop.put("id",page==null?-1:page.optInt("shopId",-1));}catch(Exception ignored){}
                long amount=Market.nativeAmount(shop,tier.optJSONObject("price"));
                JSONArray items=tier.optJSONArray("games");if(items==null)continue;
                final String tierName=(tier.optBoolean("addon")?"Add-on ":"Tier ")+index+(amount>=0?"  ·  "+money(amount):"");
                button(box,tierName+"  ·  "+items.length()+" games",()->{
                    List<JSONObject> games=Market.objects(items);String[] labels=new String[games.size()];
                    for(int i=0;i<labels.length;i++)labels[i]=Market.text(games.get(i),"title");
                    new AlertDialog.Builder(a).setTitle(tierName).setItems(labels,(d,pos)->screen.openRelated(games.get(pos))).setNegativeButton("Close",null).show();
                });
                if(amount<0 && tier.optJSONObject("price")!=null)line(box,Market.NO_PRICE,12,MUTED,false,4);
            }
            if(!ended(b))link(box,"Visit bundle",Market.text(b,"url"));else link(box,"Bundle details",Market.text(b,"details"));
        }more(rows);
    }
    private void giveaways(JSONArray rows){
        line(content,"ITAD’s giveaway feed covers multiple regions. Check the offer for regional eligibility.",13,MUTED,false,14);
        if(rows.length()==0)line(content,"No giveaways listed for this game.",14,MUTED,false,10);
        for(JSONObject g:firstRows(rows)){
            LinearLayout box=card();line(box,Market.text(g,"title"),16,WHITE,true,0);
            line(box,(ended(g)?"Ended":"Listed")+"  ·  "+date(Market.text(g,"publish")),13,MUTED,false,5);
            line(box,Market.text(g.optJSONObject("shop"),"name"),13,LILAC,false,4);
            if(!Market.text(g,"expiry").isEmpty())line(box,"End date  ·  "+date(Market.text(g,"expiry")),12,MUTED,false,4);
            link(box,ended(g)?"Giveaway details":"Check availability",Market.text(g,ended(g)?"details":"url"));
        }more(rows);
    }
    private void subscriptions(JSONArray rows){
        if(rows.length()==0)line(content,"No regional subscription availability reported for this game.",14,MUTED,false,14);
        for(JSONObject row:Market.objects(rows)){
            LinearLayout box=card();line(box,Market.text(row,"name"),17,WHITE,true,0);
            if(!Market.text(row,"leaving").isEmpty())line(box,"Leaving "+date(Market.text(row,"leaving")),13,MUTED,false,5);
        }
    }
    private JSONArray rowsFor(String key){
        JSONObject result=loaded.get(key);
        return result==null?null:result.optJSONArray("data");
    }
    private void offerOverview(){
        List<String> sections=new ArrayList<>(Arrays.asList("lows","record","historyAll","bundles"));
        boolean hasSlug=!Market.text(game,"slug").isEmpty() || !Market.text(info(),"slug").isEmpty();
        if(hasSlug)sections.add("relations");
        JSONArray relations=rowsFor("relations");
        if(relations==null && (hasSlug?loaded.containsKey("relations"):!waiting.contains("about"))){
            sections.add("packs");
            if(info()!=null && info().optInt("appid")>0)sections.add("memberships");
        }
        for(String key:sections)if(!loaded.containsKey(key))request(key);

        // Unified Price Summary card: Current best + Best deal CTA on top, 3-column lows strip below
        LinearLayout summaryCard=w.column();
        summaryCard.setBackground(w.bordered(PANEL,LINE,1,16));
        LinearLayout.LayoutParams scLp=new LinearLayout.LayoutParams(-1,-2);scLp.topMargin=w.dp(10);
        content.addView(summaryCard,scLp);

        JSONObject best=Market.best(game,platform,selectedDrm);
        Market.LowPeriod bestTier=best==null?Market.LowPeriod.NONE:Market.lowPeriod(best);
        boolean bestPending=best==null && offersPending;
        LinearLayout heroSum=w.row();heroSum.setGravity(Gravity.CENTER_VERTICAL);
        w.pad(heroSum,14,13,14,13);summaryCard.addView(heroSum);

        LinearLayout bestCol=w.column();
        String bestShop=Market.text(best,"shop");
        TextView bestLbl=w.text(bestShop.isEmpty()?"Current best":"Current best  ·  "+bestShop,12,MUTED,false);
        w.ellipsis(bestLbl,1);bestCol.addView(bestLbl);

        LinearLayout bestPriceRow=w.row();bestPriceRow.setGravity(Gravity.CENTER_VERTICAL);
        bestPriceRow.setPadding(0,w.dp(4),0,0);
        if(best==null || !best.has("paise")){
            bestPriceRow.addView(w.text(bestPending?"Loading…":"Unavailable",14,MUTED,true));
        }else{
            long amt=best.optLong("paise");
            int priceCol=amt==0?lowColor(Market.LowPeriod.ALL_TIME):(bestTier==Market.LowPeriod.NONE?WHITE:lowColor(bestTier));
            TextView pTv=w.text(money(amt),24,priceCol,true);
            bestPriceRow.addView(pTv);
            if(best.optInt("cut")>0){
                TextView reg=w.text(money(best.optLong("regular")),12,MUTED,false);
                reg.setPaintFlags(reg.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                reg.setPadding(w.dp(8),0,w.dp(7),0);bestPriceRow.addView(reg);
                int pillCol=bestTier==Market.LowPeriod.NONE?GREEN:lowColor(bestTier);
                TextView cutPill=miniPill("−"+best.optInt("cut")+"%",androidx.core.graphics.ColorUtils.blendARGB(PANEL,pillCol,.18f),pillCol,0);
                bestPriceRow.addView(cutPill);
            }
        }
        bestCol.addView(bestPriceRow);
        heroSum.addView(bestCol,w.flex());

        Uri bestUrl=best==null?Uri.EMPTY:Uri.parse(Market.text(best,"url"));
        boolean hasBestUrl="https".equalsIgnoreCase(bestUrl.getScheme()) && bestUrl.getHost()!=null && bestUrl.getUserInfo()==null && !MainActivity.providerPage(bestUrl);
        if(hasBestUrl){
            LinearLayout cta=w.row();cta.setGravity(Gravity.CENTER);
            w.pad(cta,14,10,12,10);cta.setMinimumHeight(w.dp(38));
            cta.addView(w.text("Best deal",12.5f,INK,true));
            Icon ext=new Icon(a,"external",INK);
            LinearLayout.LayoutParams extLp=new LinearLayout.LayoutParams(w.dp(13),w.dp(13));extLp.setMarginStart(w.dp(4));
            cta.addView(ext,extLp);
            android.graphics.drawable.GradientDrawable ctaBg=new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{ACCENT,SECONDARY});
            ctaBg.setCornerRadius(w.dp(19));
            w.action(cta,ctaBg,()->a.open(bestUrl));
            cta.setContentDescription("Open best deal at "+bestShop);
            LinearLayout.LayoutParams ctaLp=new LinearLayout.LayoutParams(-2,-2);ctaLp.setMarginStart(w.dp(10));
            heroSum.addView(cta,ctaLp);
        }

        // Hairline divider + 3-column historical lows strip
        View hDiv=new View(a);hDiv.setBackgroundColor(LINE);
        summaryCard.addView(hDiv,new LinearLayout.LayoutParams(-1,w.dp(1)));

        LinearLayout lowsStrip=w.row();summaryCard.addView(lowsStrip);
        JSONObject record=loaded.get("record");
        PriceRecords records=new PriceRecords(game,record==null?null:record.optJSONObject("data"),rowsFor("lows"),rowsFor("historyAll"));
        String[] lowLabels={"All-time low","1 year low","3 months low"};
        Market.LowPeriod[] lowTiers={Market.LowPeriod.ALL_TIME,Market.LowPeriod.YEAR,Market.LowPeriod.QUARTER};
        for(int i=0;i<3;i++){
            if(i>0){
                View vDiv=new View(a);vDiv.setBackgroundColor(LINE);
                lowsStrip.addView(vDiv,new LinearLayout.LayoutParams(w.dp(1),-1));
            }
            PriceRecords.Low low=records.period(i);
            if(low!=null && low.time.isEmpty() && loadingPriceHistory())low=null;
            lowColumn(lowsStrip,lowLabels[i],low,lowColor(lowTiers[i]));
        }

        offers();
        if(best==null && a.catalogAvailable())button(content,"Search other editions",()->screen.relatedSearch(GameCatalog.seriesQuery(Market.text(game,"title"))));
        List<JSONObject> catalog=Market.objects(relations==null?rowsFor("packs"):relations);
        List<JSONObject> included=new ArrayList<>();
        List<JSONObject> packages=new ArrayList<>();
        if(relations==null)packages.addAll(Market.objects(rowsFor("memberships")));
        Set<String> ids=new HashSet<>(),titles=new HashSet<>(),includedIds=new HashSet<>();
        for(JSONObject item:packages){ids.add(Market.text(item,"id"));titles.add(GameCatalog.words(Market.text(item,"title")));}
        List<JSONObject> dlcs=new ArrayList<>();
        for(JSONObject item:catalog){
            if(!Market.pcEdition(item))continue;
            String itemType=Market.text(item,"type");
            if("included".equals(itemType)){
                if(includedIds.add(Market.text(item,"id")))included.add(item);
            }else if("dlc".equals(itemType)){
                dlcs.add(item);
            }else if(!ids.contains(Market.text(item,"id")) && titles.add(GameCatalog.words(Market.text(item,"title"))))packages.add(item);
        }
        if(!included.isEmpty()){
            sectionCountHeader("Included games",included.size(),null,null);
            for(JSONObject item:included)gameRow(content,item);
        }
        int appid=info()!=null?info().optInt("appid",-1):-1;
        String steamDlcUrl=appid>0?"https://store.steampowered.com/dlc/"+appid+"/?cc="+PricingRegion.current.country:null;
        if(!dlcs.isEmpty()){
            sectionCountHeader("DLCs",dlcs.size(),steamDlcUrl!=null?"Steam DLCs":null,steamDlcUrl);
            for(JSONObject item:dlcs)gameRow(content,item);
        }else if(steamDlcUrl!=null){
            sectionCountHeader("DLCs",0,"Steam DLCs",steamDlcUrl);
        }
        if(!packages.isEmpty()){
            sectionCountHeader("Packages",packages.size(),null,null);
            for(JSONObject item:packages)gameRow(content,item);
        }
        JSONArray bundles=rowsFor("bundles");
        if(bundles!=null){sectionCountHeader("Bundles",bundles.length(),null,null);bundles(bundles);}
        boolean needsKey=false,failed=false;
        for(String key:sections){
            JSONObject page=loaded.get(key);
            if(page==null)continue;
            if(page.optBoolean("needsKey"))needsKey=true;
            else if(!Market.text(page,"message").isEmpty())failed=true;
        }
        if(needsKey)button(content,"Add a personal key for full price history and related games",a::editKey);
        if(failed)button(content,"Retry unavailable details",()->{
            for(String key:sections)if(!Market.text(loaded.get(key),"message").isEmpty())loaded.remove(key);
            paintContent();
        });
        if(!waiting.isEmpty())content.addView(w.loadingRows("Loading game details"));
    }
    private void sectionCountHeader(String title,int count,String linkLabel,String url){
        LinearLayout row=w.row();row.setGravity(Gravity.CENTER_VERTICAL);
        w.pad(row,0,16,0,2);content.addView(row);
        LinearLayout titleWrap=w.row();titleWrap.setGravity(Gravity.CENTER_VERTICAL);
        titleWrap.addView(w.text(title,16,WHITE,true));
        if(count>0)titleWrap.addView(w.text(" ("+count+")",13,MUTED,false));
        row.addView(titleWrap,w.flex());
        if(linkLabel!=null && url!=null){
            Uri uri=Uri.parse(url);
            LinearLayout link=w.row();link.setGravity(Gravity.CENTER_VERTICAL);w.pad(link,6,4,2,4);
            link.addView(w.text(linkLabel,12,LILAC,true));
            Icon ext=new Icon(a,"external",LILAC);
            LinearLayout.LayoutParams extLp=new LinearLayout.LayoutParams(w.dp(12),w.dp(12));extLp.setMarginStart(w.dp(4));
            link.addView(ext,extLp);
            w.action(link,w.bordered(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT,0,8),()->a.open(uri));
            row.addView(link);
        }
    }
    private void lowColumn(LinearLayout strip,String label,PriceRecords.Low low,int color){
        LinearLayout cell=w.column();w.pad(cell,11,10,9,11);
        line(cell,label,10.5f,MUTED,false,0);
        boolean pending=low==null && loadingPriceHistory();
        line(cell,low==null?(pending?"Loading…":"—"):money(low.amount),low==null?12:15,low==null?MUTED:color,true,4);
        if(low!=null){
            if(!low.store.isEmpty()){
                TextView storeTv=w.text(low.store,11,0xffcbd5e1,false);
                storeTv.setPadding(0,w.dp(3),0,0);w.ellipsis(storeTv,1);cell.addView(storeTv);
            }
            String when=localPriceDate(low.time);
            if(!when.isEmpty()){
                TextView dateTv=w.text(when,10,MUTED,false);
                dateTv.setPadding(0,w.dp(1),0,0);w.ellipsis(dateTv,1);cell.addView(dateTv);
            }
        }
        strip.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
    }
    private boolean loadingPriceHistory(){
        return a.catalogAvailable() && (waiting.contains("record") || waiting.contains("lows") || waiting.contains("historyAll"));
    }
    private void history(JSONArray rows){
        line(content,"Store history · "+(historyKey.equals("history")?"past three months":historyKey.equals("historyYear")?"past year":"all available dates"),19,WHITE,true,14);
        Map<Integer,String> names=new LinkedHashMap<>();
        for(JSONObject r:Market.objects(rows)){
            JSONObject s=r.optJSONObject("shop"),d=r.optJSONObject("deal");
            if(s!=null && s.has("id") && d!=null && Market.nativeAmount(s,d.optJSONObject("price"))>=0)
                names.put(s.optInt("id"),Market.text(s,"name"));
        }
        List<Integer> stores=new ArrayList<>(names.keySet());
        if(stores.isEmpty()){line(content,"No regional price changes for this period.",14,MUTED,false,9);return;}
        if(!stores.contains(historyShop))historyShop=stores.get(0);
        String[] labels=names.values().toArray(new String[0]);
        button(content,"Store · "+names.get(historyShop),()->new AlertDialog.Builder(a).setTitle("Price history store").setItems(labels,(d,i)->{historyShop=stores.get(i);paintContent();}).show());
        List<JSONObject> points=new ArrayList<>();for(JSONObject r:Market.objects(rows))if(r.optJSONObject("shop")!=null && r.optJSONObject("shop").optInt("id")==historyShop)points.add(r);
        points.sort(Comparator.comparingLong(r->PriceChart.time(r)));
        new PriceChart(a,w,points).attach(content);
    }
    private static boolean validScore(JSONObject review){
        int score=review.optInt("score",-1);
        return score>=0 && score<=100;
    }
    private void rating(LinearLayout row,JSONObject review,boolean compact){
        String source=Market.text(review,"source"),key=source.toLowerCase(Locale.ROOT);
        boolean steam=key.equals("steam");
        int mark=steam?R.drawable.review_steam:key.contains("meta")?R.drawable.review_metacritic:key.contains("opencritic")?R.drawable.review_opencritic:0;
        LinearLayout chip=w.row();chip.setBackground(w.shape(PANEL,9));w.pad(chip,6,3,6,3);
        if(mark!=0){
            ImageView logo=new ImageView(a);logo.setImageResource(mark);
            chip.addView(logo,new LinearLayout.LayoutParams(w.dp(compact?13:16),w.dp(compact?13:16)));
        }
        String score=review.optInt("score")+(steam?"%":"");
        LinearLayout caption=w.column();w.pad(caption,mark==0?0:4,0,0,0);chip.addView(caption);
        line(caption,score,compact?11:14,WHITE,true,0);
        if(!compact)line(caption,key.contains("user")?"Meta users":source,10,MUTED,false,0);
        String reviews=Market.text(review,"count");
        chip.setContentDescription(source+" "+score+(steam?" positive":" out of 100")+(reviews.isEmpty()?"":", "+reviews+" reviews"));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);if(row.getChildCount()>0)lp.setMarginStart(w.dp(5));row.addView(chip,lp);
    }
    static String duration(long seconds){
        if(seconds<=0)return "";
        if(seconds<3600)return Math.max(1,Math.round(seconds/60.0))+" min";
        return Math.round(seconds/3600.0)+" h";
    }
    private void about(JSONObject info){
        JSONObject page=loaded.get("editorial"),detail=page==null?null:page.optJSONObject("data");
        JSONObject summary=detail==null?null:detail.optJSONObject("summary");
        String titleText=Market.text(info,"title");
        String text=Market.text(summary,"text");
        String author=Market.text(summary,"author");

        // Collapsible About summary card
        LinearLayout descCard=w.column();
        descCard.setBackground(w.bordered(PANEL,LINE,1,16));
        w.pad(descCard,14,13,14,12);
        LinearLayout.LayoutParams dcLp=new LinearLayout.LayoutParams(-1,-2);dcLp.topMargin=w.dp(10);
        content.addView(descCard,dcLp);

        line(descCard,"About "+titleText,16,WHITE,true,0);
        if(!text.isEmpty()){
            boolean canCollapse=text.length()>210;
            TextView bodyTv=w.text(text,13.5f,0xffd7dde8,false);
            bodyTv.setLineSpacing(w.dp(2),1.06f);
            bodyTv.setPadding(0,w.dp(7),0,0);
            if(canCollapse && !aboutExpanded){
                bodyTv.setMaxLines(4);
                bodyTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            descCard.addView(bodyTv);

            if(!author.isEmpty() || canCollapse){
                LinearLayout footer=w.row();footer.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams fLp=new LinearLayout.LayoutParams(-1,-2);fLp.topMargin=w.dp(9);
                descCard.addView(footer,fLp);
                TextView srcTv=w.text(author.isEmpty()?"":"Source: "+author,11,MUTED,false);
                w.ellipsis(srcTv,1);footer.addView(srcTv,w.flex());
                if(canCollapse){
                    TextView toggle=w.text(aboutExpanded?"Show less":"Read more",12,LILAC,true);
                    w.pad(toggle,8,4,2,4);
                    w.action(toggle,w.bordered(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT,0,8),()->{
                        aboutExpanded=!aboutExpanded;paintContent();
                    });
                    footer.addView(toggle);
                }
            }
        }else if(page==null){
            line(descCard,"Loading summary and play times…",12.5f,MUTED,false,6);
        }else if(page.has("message")){
            button(descCard,"Retry summary and play times",()->{loaded.remove("editorial");paintContent();});
        }else{
            line(descCard,"No description available.",12.5f,MUTED,false,6);
        }

        // Ratings 2x2 tinted cards matching concept layout
        List<JSONObject> validReviews=new ArrayList<>();
        for(JSONObject r:Market.objects(info.optJSONArray("reviews")))if(validScore(r))validReviews.add(r);
        if(!validReviews.isEmpty()){
            line(content,"Ratings",15,WHITE,true,16);
            LinearLayout gridRow=null;
            for(int i=0;i<validReviews.size();i++){
                if(i%2==0){
                    gridRow=w.row();
                    LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,-2);
                    rLp.topMargin=w.dp(i==0?8:9);
                    content.addView(gridRow,rLp);
                }
                LinearLayout tile=ratingCard(validReviews.get(i));
                LinearLayout.LayoutParams tLp=new LinearLayout.LayoutParams(0,-1,1);
                if(i%2==1)tLp.setMarginStart(w.dp(9));
                gridRow.addView(tile,tLp);
            }
            if(validReviews.size()%2==1 && gridRow!=null){
                LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(0,0,1);sp.setMarginStart(w.dp(9));
                gridRow.addView(new View(a),sp);
            }
        }

        // HowLongToBeat header with clock icon + proportional colored bars card
        JSONObject times=detail==null?null:detail.optJSONObject("hltb");
        String[] fields={"main","extra","complete","all"};
        String[] labels={"Main story","Main + sides","Completionist","All styles"};
        int[] barColors={ACCENT,LILAC,0xfff43f5e,GREEN};
        long maxSec=0;
        for(String f:fields)if(times!=null)maxSec=Math.max(maxSec,times.optLong(f,0));
        if(times!=null && maxSec>0){
            LinearLayout hHeader=w.row();hHeader.setGravity(Gravity.CENTER_VERTICAL);
            w.pad(hHeader,0,16,0,7);content.addView(hHeader);
            LinearLayout hTitleWrap=w.row();hTitleWrap.setGravity(Gravity.CENTER_VERTICAL);
            Icon clockIcon=new Icon(a,"clock",LILAC);
            LinearLayout.LayoutParams clLp=new LinearLayout.LayoutParams(w.dp(15),w.dp(15));clLp.setMarginEnd(w.dp(6));
            hTitleWrap.addView(clockIcon,clLp);
            hTitleWrap.addView(w.text("HowLongToBeat",15,WHITE,true));
            hHeader.addView(hTitleWrap,w.flex());
            hHeader.addView(w.text("Avg. playtime",11,MUTED,false));

            LinearLayout hCard=w.column();
            hCard.setBackground(w.bordered(PANEL,LINE,1,16));
            w.pad(hCard,13,12,13,12);content.addView(hCard);

            LinearLayout play=w.row();play.setBaselineAligned(false);hCard.addView(play);
            for(int i=0;i<fields.length;i++){
                long sec=times.optLong(fields[i],0);
                String time=duration(sec);if(time.isEmpty())continue;
                LinearLayout cell=w.column();
                LinearLayout.LayoutParams cellLp=new LinearLayout.LayoutParams(0,-2,1);
                if(play.getChildCount()>0)cellLp.setMarginStart(w.dp(10));
                line(cell,time,14.5f,WHITE,true,0);

                // Proportional thin bar track + fill
                LinearLayout track=w.row();
                track.setWeightSum(1f);
                track.setBackground(w.bordered(RAISED,0,0,3));
                LinearLayout.LayoutParams trLp=new LinearLayout.LayoutParams(-1,w.dp(3.5f));
                trLp.topMargin=w.dp(6);cell.addView(track,trLp);
                float ratio=Math.max(.08f,Math.min(1f,(float)sec/(float)maxSec));
                View fill=new View(a);fill.setBackground(w.bordered(barColors[i],0,0,3));
                fill.setMinimumWidth(w.dp(4));
                track.addView(fill,new LinearLayout.LayoutParams(0,-1,ratio));
                if(ratio<1f)track.addView(new View(a),new LinearLayout.LayoutParams(0,-1,1f-ratio));

                line(cell,labels[i],10,MUTED,false,5);
                play.addView(cell,cellLp);
            }
        }

        // Metadata & Tags chip card
        String relDate=Market.text(info,"releaseDate");
        String devPub=names(info.optJSONArray("developers"));
        String publisher=names(info.optJSONArray("publishers"));
        String devPubDisplay=formatDevPublisher(devPub,publisher);

        List<String> tagList=new ArrayList<>();
        JSONArray rawTags=info.optJSONArray("tags");
        if(rawTags!=null)for(int i=0;i<rawTags.length();i++){
            Object raw=rawTags.opt(i);
            String s=raw instanceof JSONObject?Market.text((JSONObject)raw,"name"):raw instanceof String?(String)raw:"";
            if(!s.isEmpty() && !tagList.contains(s))tagList.add(s);
        }
        if(info.optBoolean("earlyAccess"))tagList.add("Early access");
        if(info.optBoolean("achievements"))tagList.add("Achievements");
        if(info.optBoolean("tradingCards"))tagList.add("Trading cards");
        if(info.optBoolean("mature"))tagList.add("Mature content");

        if(!relDate.isEmpty() || !devPubDisplay.isEmpty() || !tagList.isEmpty()){
            LinearLayout metaCard=w.column();
            metaCard.setBackground(w.bordered(PANEL,LINE,1,16));
            w.pad(metaCard,14,13,14,13);
            LinearLayout.LayoutParams mcLp=new LinearLayout.LayoutParams(-1,-2);mcLp.topMargin=w.dp(12);
            content.addView(metaCard,mcLp);

            if(!relDate.isEmpty() || !devPubDisplay.isEmpty()){
                LinearLayout topRow=w.row();topRow.setGravity(Gravity.TOP);metaCard.addView(topRow);
                LinearLayout leftCol=w.column();
                line(leftCol,"Release date",10.5f,MUTED,false,0);
                line(leftCol,relDate.isEmpty()?"—":relDate,13,WHITE,true,3);
                topRow.addView(leftCol,w.flex());

                LinearLayout rightCol=w.column();rightCol.setPadding(w.dp(12),0,0,0);
                line(rightCol,"Developer / Publisher",10.5f,MUTED,false,0);
                TextView dpTv=w.text(devPubDisplay.isEmpty()?"—":devPubDisplay,13,LILAC,true);
                dpTv.setPadding(0,w.dp(3),0,0);w.ellipsis(dpTv,2);rightCol.addView(dpTv);
                topRow.addView(rightCol,w.flex());
            }

            if(!tagList.isEmpty()){
                if(!relDate.isEmpty() || !devPubDisplay.isEmpty()){
                    View div=new View(a);div.setBackgroundColor(LINE);
                    LinearLayout.LayoutParams dvLp=new LinearLayout.LayoutParams(-1,w.dp(1));
                    dvLp.topMargin=w.dp(12);dvLp.bottomMargin=w.dp(11);
                    metaCard.addView(div,dvLp);
                }
                LinearLayout tagHead=w.row();tagHead.setGravity(Gravity.CENTER_VERTICAL);
                Icon tagIcon=new Icon(a,"tag",LILAC);
                LinearLayout.LayoutParams tiLp=new LinearLayout.LayoutParams(w.dp(13),w.dp(13));tiLp.setMarginEnd(w.dp(6));
                tagHead.addView(tagIcon,tiLp);
                tagHead.addView(w.text("Tags & Features",11,MUTED,true));
                metaCard.addView(tagHead);

                WrapLayout chips=new WrapLayout(a,w.dp(7),w.dp(7));
                LinearLayout.LayoutParams chLp=new LinearLayout.LayoutParams(-1,-2);chLp.topMargin=w.dp(9);
                int tagStroke=androidx.core.graphics.ColorUtils.blendARGB(LINE,ACCENT,.30f);
                int tagBg=androidx.core.graphics.ColorUtils.blendARGB(PANEL,RAISED,.75f);
                for(String tag:tagList){
                    TextView chip=w.text(tag,11,0xffcbd5e1,false);
                    chip.setSingleLine(true);
                    w.pad(chip,11,5,11,5);
                    chip.setBackground(w.bordered(tagBg,tagStroke,1,16));
                    chips.addView(chip);
                }
                metaCard.addView(chips,chLp);
            }
        }

        button(content,"Your ITAD game note",()->a.editGameNote(game));
        int appid=info.optInt("appid",-1);if(appid>0)link(content,"Store description and media","https://store.steampowered.com/app/"+appid+"/?cc="+PricingRegion.current.country);
    }

    private LinearLayout ratingCard(JSONObject review){
        String source=Market.text(review,"source"),key=source.toLowerCase(Locale.ROOT);
        boolean steam=key.equals("steam");
        boolean metaUser=key.contains("meta") && key.contains("user");
        boolean meta=key.contains("meta") && !metaUser;
        boolean openCritic=key.contains("opencritic");
        int mark=steam?R.drawable.review_steam:key.contains("meta")?R.drawable.review_metacritic:openCritic?R.drawable.review_opencritic:0;

        int tint=steam?0xff38bdf8:meta?0xffeab308:metaUser?0xfffbbf24:openCritic?0xfff97316:ACCENT;
        int scoreColor=steam?0xff38bdf8:meta?GREEN:metaUser?0xfffbbf24:openCritic?0xfffb7185:LILAC;
        int cardBg=androidx.core.graphics.ColorUtils.blendARGB(PANEL,tint,.10f);
        int cardBorder=androidx.core.graphics.ColorUtils.blendARGB(LINE,tint,.38f);

        LinearLayout tile=w.row();tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBackground(w.bordered(cardBg,cardBorder,1,14));
        w.pad(tile,12,11,12,11);

        if(mark!=0){
            FrameLayout iconBox=new FrameLayout(a);
            iconBox.setBackground(w.bordered(0x55000000,0,0,10));
            ImageView logo=new ImageView(a);logo.setImageResource(mark);
            iconBox.addView(logo,new FrameLayout.LayoutParams(w.dp(21),w.dp(21),Gravity.CENTER));
            LinearLayout.LayoutParams ibLp=new LinearLayout.LayoutParams(w.dp(36),w.dp(36));ibLp.setMarginEnd(w.dp(10));
            tile.addView(iconBox,ibLp);
        }

        String score=review.optInt("score")+(steam?"%":"");
        String label=metaUser?"Meta users":meta?"Metascore":source;
        LinearLayout caption=w.column();
        line(caption,score,18.5f,scoreColor,true,0);
        TextView lbl=w.text(label,11.5f,MUTED,false);lbl.setPadding(0,w.dp(1),0,0);w.ellipsis(lbl,1);caption.addView(lbl);
        tile.addView(caption,w.flex());

        String reviews=Market.text(review,"count");
        tile.setContentDescription(source+" "+score+(steam?" positive":" out of 100")+(reviews.isEmpty()?"":", "+reviews+" reviews"));
        return tile;
    }

    private static String formatDevPublisher(String dev,String pub){
        if(dev.isEmpty())return pub;
        if(pub.isEmpty())return dev;
        String dNorm=NON_ALNUM.matcher(dev.toLowerCase(Locale.ROOT).replace('k','c')).replaceAll(" ").trim();
        String pNorm=NON_ALNUM.matcher(pub.toLowerCase(Locale.ROOT).replace('k','c')).replaceAll(" ").trim();
        if(dNorm.equals(pNorm) || dNorm.contains(pNorm) || pNorm.contains(dNorm))return dev;
        String dFirst=dNorm.contains(" ")?dNorm.substring(0,dNorm.indexOf(' ')):dNorm;
        String pFirst=pNorm.contains(" ")?pNorm.substring(0,pNorm.indexOf(' ')):pNorm;
        if(dFirst.equals(pFirst) && dFirst.length()>=2)return dev;
        return dev+" · "+pub;
    }

    /** Lightweight wrapping chip container with vertically centered rows. */
    private static final class WrapLayout extends android.view.ViewGroup {
        private final int hGap,vGap;
        WrapLayout(android.content.Context c,int hGap,int vGap){super(c);this.hGap=hGap;this.vGap=vGap;}
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int maxW=Math.max(0,MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight());
            int childW=MeasureSpec.makeMeasureSpec(maxW,MeasureSpec.AT_MOST);
            int childH=MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED);
            int x=0,y=getPaddingTop(),rowH=0;
            for(int i=0;i<getChildCount();i++){
                View child=getChildAt(i);
                if(child.getVisibility()==GONE)continue;
                child.measure(childW,childH);
                int cw=child.getMeasuredWidth(),ch=child.getMeasuredHeight();
                if(x>0 && x+cw>maxW){y+=rowH+vGap;x=0;rowH=0;}
                x+=cw+hGap;rowH=Math.max(rowH,ch);
            }
            setMeasuredDimension(resolveSize(MeasureSpec.getSize(widthSpec),widthSpec),
                    resolveSize(y+rowH+getPaddingBottom(),heightSpec));
        }
        @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
            int maxW=Math.max(0,r-l-getPaddingLeft()-getPaddingRight());
            int y=getPaddingTop();
            int i=0,n=getChildCount();
            while(i<n){
                int rowStart=i,x=0,rowH=0;
                while(i<n){
                    View child=getChildAt(i);
                    if(child.getVisibility()==GONE){i++;continue;}
                    int cw=child.getMeasuredWidth(),ch=child.getMeasuredHeight();
                    if(x>0 && x+cw>maxW)break;
                    x+=cw+hGap;rowH=Math.max(rowH,ch);i++;
                }
                int cx=getPaddingLeft();
                for(int j=rowStart;j<i;j++){
                    View child=getChildAt(j);
                    if(child.getVisibility()==GONE)continue;
                    int cw=child.getMeasuredWidth(),ch=child.getMeasuredHeight();
                    int cy=y+(rowH-ch)/2;
                    child.layout(cx,cy,cx+cw,cy+ch);
                    cx+=cw+hGap;
                }
                y+=rowH+vGap;
            }
        }
    }
    private void stats(JSONObject data){
        JSONObject info=info(),stats=info==null?null:info.optJSONObject("stats");
        line(content,"ITAD community",18,WHITE,true,10);
        long wished=stats==null?-1:stats.optLong("waitlisted",-1);
        long owned=stats==null?-1:stats.optLong("collected",-1);
        long max=Math.max(wished,owned);
        if(wished>=0 || owned>=0){
            communityBar("Waitlisted",wished,max,LILAC);
            communityBar("Collected",owned,max,GREEN);
        }else if(data.optLong("count",-1)>=0){
            line(content,String.format(Locale.getDefault(),"%,d tracking this game",data.optLong("count")),15,WHITE,true,6);
        }else line(content,"Community counts unavailable.",13,MUTED,false,5);
        JSONObject cuts=data.optJSONObject("cut");
        double average=cuts==null?-1:cuts.optDouble("average",-1);
        if(average>=0 && average<=100)line(content,"Average requested discount  ·  "+Math.round(average)+"%",13,MUTED,false,8);
        JSONObject players=info==null?null:info.optJSONObject("players");
        if(players!=null){
            LinearLayout numbers=w.row();
            String[] keys={"recent","day","week","peak"},labels={"Recent","24h peak","Week peak","All-time peak"};
            for(int i=0;i<keys.length;i++)if(!players.isNull(keys[i])){
                LinearLayout cell=w.column();line(cell,String.format(Locale.getDefault(),"%,d",players.optLong(keys[i])),14,WHITE,true,0);
                line(cell,labels[i],10,MUTED,false,1);numbers.addView(cell,w.flex());
            }
            if(numbers.getChildCount()>0){line(content,"Steam players",15,WHITE,true,12);w.pad(numbers,0,4,0,0);content.addView(numbers);}
        }
    }
    private void communityBar(String label,long count,long max,int color){
        if(count<0)return;
        LinearLayout legend=w.row();w.pad(legend,0,6,0,2);content.addView(legend);
        legend.addView(w.text(label,13,WHITE,false),w.flex());
        legend.addView(w.text(String.format(Locale.getDefault(),"%,d",count),13,color,true));
        ProgressBar bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(false);bar.setMax(1000);bar.setProgress(max>0?(int)Math.round(1000.0*count/max):0);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(color));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(RAISED));
        bar.setContentDescription(label+", "+count);content.addView(bar,new LinearLayout.LayoutParams(-1,w.dp(6)));
    }
}
