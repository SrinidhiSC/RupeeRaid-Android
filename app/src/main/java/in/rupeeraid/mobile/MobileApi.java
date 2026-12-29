package in.rupeeraid.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** ITAD account access and catalog pricing. Credentials and private cache use Android Keystore. */
final class MobileApi {
    static final String REDIRECT = "in.rupeeraid.mobile://signin";
    static final String OLD_SCOPE = "user_info wait_read wait_write coll_read ignored_read";
    static final String SCOPE = OLD_SCOPE + " coll_write ignored_write";
    private static final String API = "https://api.isthereanydeal.com";
    private static final String STAGING_HOST = "rupeeraid-api-staging.rupeeraid-api.workers.dev";
    private static final String STAGING_API = "https://"+STAGING_HOST;
    private static final Set<String> PROXY_GET = new HashSet<>(Arrays.asList(
            "/v1/games/search", "/v1/games/info/v2", "/v1/stats/waitlist/v1",
            "/v1/games/history/v2", "/v1/games/bundles/v2", "/v1/games/giveaways/v1"));
    private static final Set<String> PROXY_POST = new HashSet<>(Arrays.asList(
            "/v1/games/prices", "/v1/games/storelow/v2", "/v1/games/historylow/v1", "/v1/games/subs/v1",
            "/v1/lookup/id/shop/61/v1", "/v1/lookup/shop/61/id/v1",
            "/v1/lookup/shop/35/id/v1", "/v1/lookup/shop/16/id/v1"));
    private static final String TOKEN = "https://isthereanydeal.com/oauth/token/";
    private static final Set<String> ITAD_HOSTS = new HashSet<>(Arrays.asList("api.isthereanydeal.com", "isthereanydeal.com"));
    private static final int WINDOW = 300, BATCH = 200;
    private static final long TOKEN_SKEW_SECONDS = 60;
    static final int CACHE_SECONDS = 3600;
    void beginRefresh() throws Exception { store.write("cacheGeneration",UUID.randomUUID().toString()); }
    String generation() { return (stagingProxy?"staging-proxy-v2:":"regional-offers-v2:")+store.read("cacheGeneration"); }
    static boolean fresh(long saved,long time) {
        return saved>0 && time>=saved && time-saved<CACHE_SECONDS;
    }
    interface Storage {
        String read(String name);
        void write(String name,String value) throws Exception;
        void remove(String name);
    }
    interface Transport {
        Object request(String url,String method,String header,String credential,String format,String body) throws Exception;
    }
    static class Failure extends IOException {
        final int status, retry;
        final boolean proxy;
        Failure(int status,int retry,String message) {this(status,retry,message,false);}
        Failure(int status,int retry,String message,boolean proxy) {
            super(message);this.status=status;this.retry=retry;this.proxy=proxy;
        }
    }
    static final class Consent extends Failure {
        final String scope;
        Consent(String scope){super(412,0,"Additional IsThereAnyDeal permission is needed.");this.scope=scope;}
    }
    private final Storage store;
    private final Transport transport;
    private final String clientId;
    private final boolean stagingProxy;
    private final String regionScope = PricingRegion.current.prefix();
    MobileApi(Storage store,String clientId,Transport transport) {this(store,clientId,transport,BuildConfig.ITAD_STAGING_PROXY);}
    MobileApi(Storage store,String clientId,Transport transport,boolean stagingProxy) {
        this.store=store;this.clientId=clientId;this.transport=transport;this.stagingProxy=stagingProxy;
    }
    private static long now(){return System.currentTimeMillis()/1000;}
    private JSONObject saved(String name) throws Exception {
        String raw=store.read(name);return raw.isEmpty()?new JSONObject():new JSONObject(raw);
    }
    static String encode(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    static int retry(String raw) {
        if(raw!=null){
            String value=raw.trim();
            try{return Math.max(1,Integer.parseInt(value));}catch(NumberFormatException ignored){}
            try{
                long delta=ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()-now();
                return (int)Math.min(86400,Math.max(1,delta));
            }catch(RuntimeException ignored){}
        }
        return WINDOW;
    }
    static Failure tokenError(int status,String retryAfter,String errorBody) {
        if(status==400 && errorBody!=null && !errorBody.isEmpty()){
            try{
                String code=Market.text(new JSONObject(errorBody),"error");
                if("temporarily_unavailable".equals(code) || "server_error".equals(code))
                    return new Failure(503,0,"IsThereAnyDeal authorization is temporarily unavailable. Try again shortly.");
                if("slow_down".equals(code))
                    return new Failure(429,retry(retryAfter),"IsThereAnyDeal's rate limit was reached.");
            }catch(Exception ignored){}
        }
        return new Failure(401,0,"IsThereAnyDeal declined authorization. Sign in again.");
    }
    private static String readBounded(InputStream stream,int limit) throws IOException {
        if(stream==null)return "";
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){
            StringBuilder raw=new StringBuilder();char[] buf=new char[1024];int n;
            while((n=reader.read(buf))!=-1 && raw.length()<limit){
                raw.append(buf,0,Math.min(n,limit-raw.length()));
            }
            return raw.toString().trim();
        }
    }
    static Object send(String url,String method,String header,String credential,String format,String body) throws Exception {
        URI uri = new URI(url);
        boolean proxy=STAGING_HOST.equals(uri.getHost());
        if(!"https".equals(uri.getScheme()) || uri.getPort()!=-1 || uri.getRawUserInfo()!=null
                || !(proxy ? proxyAllows(method,uri.getRawPath()) && "Authorization".equals(header) && BuildConfig.ITAD_STAGING_PROXY
                        : ITAD_HOSTS.contains(uri.getHost())))
            throw new IOException("Invalid IsThereAnyDeal endpoint.");
        HttpURLConnection c=(HttpURLConnection)uri.toURL().openConnection();
        try {
            c.setInstanceFollowRedirects(false); c.setConnectTimeout(10000); c.setReadTimeout(25000);
            c.setRequestMethod(method);c.setRequestProperty("Accept","application/json");
            if(!header.isEmpty())c.setRequestProperty(header,credential);
            if(body!=null) {
                c.setDoOutput(true);c.setRequestProperty("Content-Type",format);
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            }
            int status=c.getResponseCode();
            if(status==429)throw new Failure(429,retry(c.getHeaderField("Retry-After")),
                    proxy?"RupeeRaid staging is rate limited. Try again later.":"IsThereAnyDeal's rate limit was reached.");
            if("ITAD-API-Key".equals(header) && (status==401 || status==403))
                throw new Failure(403,0,"IsThereAnyDeal declined this personal pricing key.");
            if(url.equals(TOKEN) && status==400)
                throw tokenError(status,c.getHeaderField("Retry-After"),readBounded(c.getErrorStream(),4096));
            if(status==401)
                throw new Failure(401,0,"IsThereAnyDeal declined authorization. Sign in again.");
            if(status==403)throw new Failure(403,0,proxy?"This ITAD account does not have staging access.":"IsThereAnyDeal has not granted access to this feature.");
            if(status<200 || status>=300)throw new Failure(status,0,(proxy?"RupeeRaid staging":"IsThereAnyDeal")+" returned HTTP "+status+".");
            if(status==204)return new JSONObject();
            try(InputStream stream=c.getInputStream();BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){
                StringBuilder raw=new StringBuilder();char[] buf=new char[8192];int n;
                while((n=reader.read(buf))!=-1)raw.append(buf,0,n);
                String json=raw.toString().trim();
                return json.isEmpty() ? new JSONObject() : new JSONTokener(json).nextValue();
            }
        } finally {c.disconnect();}
    }
    private static final Object QUOTA_LOCK = new Object();
    private static final Object OAUTH_LOCK = new Object();
    private static final Object QUOTES_LOCK = new Object();
    private static final Object SEARCH_LOCK = new Object();
    private Object request(String url,String method,String header,String credential,String format,String body) throws Exception {
        boolean proxy=url.startsWith(STAGING_API+"/");
        String cooldown=proxy?"proxyAfter":"after";
        // Reserve before sending, including failed requests. Reopening the app retains the budget.
        synchronized(QUOTA_LOCK) {
            if (!regionScope.equals(PricingRegion.current.prefix())) throw new IOException("Pricing region changed");
            JSONObject quota=saved("quota");long time=now(),after=quota.optLong(cooldown);
            if(after>time)throw new Failure(429,(int)(after-time),
                    proxy?"Catalog prices will retry shortly.":"Waiting for IsThereAnyDeal's retry window.",proxy);
            {
                String ledger=proxy?"proxyCalls":"ITAD-API-Key".equals(header)?"keyCalls":"calls";
                JSONArray old=quota.optJSONArray(ledger),active=new JSONArray();
                if(old!=null)for(int i=0;i<old.length();i++)if(old.getLong(i)>time-WINDOW)active.put(old.getLong(i));
                if(active.length()>=100)throw new Failure(429,(int)Math.max(1,active.getLong(0)+WINDOW-time),
                        "The five-minute request budget is in use.",proxy);
                active.put(time);quota.put(ledger,active);store.write("quota",quota.toString());
            }
        }
        try{return transport.request(url,method,header,credential,format,body);}
        catch(Failure e){
            if(e.status==429)synchronized(QUOTA_LOCK){
                JSONObject quota=saved("quota");quota.put(cooldown,Math.max(quota.optLong(cooldown),now()+e.retry));store.write("quota",quota.toString());
            }
            if(proxy && e.status==429)throw new Failure(429,e.retry,e.getMessage(),true);
            throw e;
        }
    }
    long cooldownUntil(boolean proxy) {
        try{return saved("quota").optLong(proxy?"proxyAfter":"after");}
        catch(Exception ignored){return 0;}
    }
    private static String readScope(JSONObject token) {
        if (token == null) return "";
        Object raw = token.opt("scope");
        if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            List<String> items = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i).trim();
                if (!value.isEmpty() && !"null".equalsIgnoreCase(value)) items.add(value);
            }
            return String.join(" ", items);
        }
        String value = Market.text(token, "scope");
        return value.isEmpty() ? "" : value.replaceAll("\\s+", " ");
    }
    private static long skewSeconds(JSONObject token) {
        long expiresIn = token.optLong("expires_in", 3600);
        if (expiresIn <= 0) return TOKEN_SKEW_SECONDS;
        return Math.min(TOKEN_SKEW_SECONDS, Math.max(5, expiresIn / 4));
    }
    private JSONObject token(String params,String previousRefresh,String fallbackScope) throws Exception {
        if(clientId==null || clientId.trim().isEmpty())
            throw new Failure(400,0,"IsThereAnyDeal client ID is missing.");
        Object raw=request(TOKEN,"POST","","","application/x-www-form-urlencoded",
                "client_id="+encode(clientId.trim())+"&"+params);
        if(!(raw instanceof JSONObject))throw new IOException("Incomplete OAuth response.");
        JSONObject result=(JSONObject)raw;
        String tokenType=Market.text(result,"token_type"),accessToken=Market.text(result,"access_token");
        if(!"Bearer".equalsIgnoreCase(tokenType) || accessToken.isEmpty())
            throw new IOException("Incomplete OAuth response.");
        result.put("access_token",accessToken);
        if(Market.text(result,"refresh_token").isEmpty() && !previousRefresh.isEmpty())result.put("refresh_token",previousRefresh);
        long expiresIn=result.optLong("expires_in",3600);
        if(expiresIn<=0)expiresIn=3600;
        result.put("expires_in",expiresIn);
        result.put("expires",now()+expiresIn);
        String scope=readScope(result);
        String fallback=fallbackScope==null || fallbackScope.trim().isEmpty()?OLD_SCOPE:fallbackScope.trim().replaceAll("\\s+"," ");
        result.put("scope",scope.isEmpty()?fallback:scope);
        return result;
    }
    void login(String code,String verifier) throws Exception {
        login(code,verifier,OLD_SCOPE);
    }
    void login(String code,String verifier,String requestedScope) throws Exception {
        synchronized (OAUTH_LOCK) {
            JSONObject next=token("grant_type=authorization_code&code="+encode(code)+"&redirect_uri="+encode(REDIRECT)+"&code_verifier="+encode(verifier),"",requestedScope);
            JSONObject previous=saved("oauth");
            if(!Market.text(previous,"access_token").isEmpty()){
                String before=subject(previous),after=subject(next);
                if(before.isEmpty() || !before.equals(after)){
                    store.write("nextSession",new JSONObject().put("time",now()).put("token",next).toString());
                    throw new Failure(409,0,"Could not confirm the same ITAD account. Your session was kept. To switch accounts, sign out first.");
                }
                if(Market.text(next,"refresh_token").isEmpty()){
                    String priorRefresh=Market.text(previous,"refresh_token");
                    if(!priorRefresh.isEmpty())next.put("refresh_token",priorRefresh);
                }
            }
            store.write("oauth",next.toString());store.remove("nextSession");
        }
    }
    // Compare only access tokens obtained directly from the provider over TLS.
    private static String subject(JSONObject token){
        try{
            String[] parts=token.getString("access_token").split("\\.");
            if(parts.length!=3)return "";
            JSONObject claims=new JSONObject(new String(Base64.getUrlDecoder().decode(parts[1]),StandardCharsets.UTF_8));
            String id=Market.text(claims,"sub");
            return id.isEmpty()?"":Market.text(claims,"iss")+"|"+id;
        }catch(Exception ignored){return "";}
    }
    boolean permits(String scope) throws Exception {
        String granted=readScope(saved("oauth"));
        if(granted.isEmpty())granted=OLD_SCOPE;
        return Arrays.asList(granted.split("\\s+")).contains(scope);
    }
    String requestedScopes(String extra) throws Exception{
        Set<String> scopes=new LinkedHashSet<>(Arrays.asList(OLD_SCOPE.split(" ")));
        String existingRaw=readScope(saved("oauth"));
        List<String> existing=existingRaw.isEmpty()?Collections.emptyList():Arrays.asList(existingRaw.split("\\s+"));
        List<String> requested=extra==null || extra.trim().isEmpty()?Collections.emptyList():Arrays.asList(extra.trim().split("\\s+"));
        for(String value:Arrays.asList("coll_write","ignored_write","notes_read","notes_write"))
            if(existing.contains(value) || requested.contains(value))scopes.add(value);
        return String.join(" ",scopes);
    }
    private String bearer(String rejected) throws Exception {
        synchronized (OAUTH_LOCK) {
            JSONObject token=saved("oauth");
            String access=Market.text(token,"access_token");
            String current="Bearer "+access;
            long skew=skewSeconds(token);
            if(!access.isEmpty() && !rejected.isEmpty() && !current.equals(rejected) && token.optLong("expires")>now()+skew) {
                return current;
            }
            if(access.isEmpty() || token.optLong("expires")<=now()+skew || current.equals(rejected)) {
                String refresh=Market.text(token,"refresh_token");
                if(refresh.isEmpty())throw new Failure(401,0,"Sign in again to renew your session.");
                String fallbackScope=readScope(token);
                if(fallbackScope.isEmpty())fallbackScope=OLD_SCOPE;
                token=token("grant_type=refresh_token&refresh_token="+encode(refresh),refresh,fallbackScope);
                store.write("oauth",token.toString());
                access=Market.text(token,"access_token");
            }
            return "Bearer "+access;
        }
    }
    private Object account(String path,String method,String body) throws Exception {
        return oauthRequest(API+path,method,body);
    }
    private Object oauthRequest(String url,String method,String body) throws Exception {
        String credential=bearer("");
        try{return request(url,method,"Authorization",credential,"application/json",body);}
        catch(Failure failure){
            if(failure.status!=401)throw failure;
            return request(url,method,"Authorization",bearer(credential),"application/json",body);
        }
    }
    private static boolean proxyAllows(String method,String path) {
        return ("GET".equals(method) && PROXY_GET.contains(path))
                || ("POST".equals(method) && PROXY_POST.contains(path));
    }
    private Object pricing(String path,String method,String key,String body) throws Exception {
        if(stagingProxy){
            int queryStart=path.indexOf('?');
            String endpoint=queryStart<0?path:path.substring(0,queryStart);
            String query=queryStart<0?"":path.substring(queryStart);
            if(endpoint.equals("/games/search/v1"))endpoint="/games/search";
            else if(endpoint.equals("/games/prices/v3"))endpoint="/games/prices";
            String route="/v1"+endpoint;
            if(!proxyAllows(method,route))throw new Failure(404,0,"RupeeRaid staging does not support this catalog operation.");
            return oauthRequest(STAGING_API+route+query,method,body);
        }
        return request(API+path,method,"ITAD-API-Key",key,"application/json",body);
    }
    private String pricingKey(){return stagingProxy?"":store.read("personalKey");}
    boolean hasCatalogAccess(){return stagingProxy || !pricingKey().isEmpty();}
    Object gameData(String path,String method,String body) throws Exception {
        String key=pricingKey();
        if(key.isEmpty() && !stagingProxy)
            throw new Failure(428,0,"Add your personal IsThereAnyDeal API key in Account to load this section.");
        return pricing(path,method,key,body);
    }
    PricingRegion resolveRegion(String country) throws Exception {
        JSONObject body = new JSONObject().put("country", country).put("limit", 1);
        JSONObject page = (JSONObject) account("/deals/v2", "POST", body.toString());
        for (JSONObject row : Market.objects(page.optJSONArray("list"))) {
            JSONObject deal = row.optJSONObject("deal");
            String currency = deal == null ? "" : Market.text(deal.optJSONObject("price"), "currency");
            if (currency.matches("[A-Z]{3}")) return new PricingRegion(country, currency);
        }
        throw new Failure(422, 0, "ITAD has no regional price for this country right now.");
    }
    void setKey(String key) throws Exception {
        if(stagingProxy && !key.isEmpty())throw new Failure(400,0,"RupeeRaid staging uses server-side pricing.");
        if(key.isEmpty())store.remove("personalKey");
        else {
            if(key.length()>1024 || !key.matches("[!-~]+"))throw new Failure(400,0,"Enter a valid personal pricing key.");
            pricing("/deals/v2?country="+PricingRegion.current.country+"&limit=1","GET",key,null);
            store.write("personalKey",key);
        }
        store.remove("quotes");
        store.remove("searchCache");
    }
    private static long expiry(JSONObject offer){
        if(offer.isNull("expiry"))return 0;
        try{return Instant.parse(offer.getString("expiry")).getEpochSecond();}catch(Exception invalid){return -1;}
    }
    static JSONObject offer(JSONObject entry) throws Exception {
        return offer(entry,null);
    }
    static JSONObject offer(JSONObject entry,JSONObject gameLow) throws Exception {
        return offer(entry,gameLow,null);
    }
    static JSONObject offer(JSONObject entry,JSONObject gameLow,JSONObject periods) throws Exception {
        if(entry==null)return null;
        JSONObject shop=entry.optJSONObject("shop"), price=entry.optJSONObject("price"), regular=entry.optJSONObject("regular");
        if(shop==null || shop.optString("name").isEmpty())return null;
        String link=entry.optString("url");
        long reportedAt;
        try{
            URI uri=new URI(link);
            if(!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null)return null;
            reportedAt=Instant.parse(entry.getString("timestamp")).getEpochSecond();
        }catch(Exception invalid){return null;}
        long expiry=expiry(entry);if(expiry<0 || expiry>0 && expiry<=now())return null;
        JSONObject out=new JSONObject().put("url",link).put("shop",shop.getString("name"))
            .put("shopId",Market.shopId(shop)).put("platforms",entry.optJSONArray("platforms")).put("drm",entry.optJSONArray("drm"))
            .put("expiry",expiry).put("updated",entry.getString("timestamp")).put("reportedAt",reportedAt);
        long amount=Market.nativeAmount(shop,price);
        if(amount<0)return out;
        long rrp=Market.nativeAmount(shop,regular);
        int cut=entry.optInt("cut",-1);
        if(rrp>=amount)out.put("regular",rrp);
        if(rrp>=amount && cut>=0 && cut<=100)out.put("cut",cut);
        String flag=Market.text(entry,"flag");
        JSONObject low=entry.optJSONObject("historyLow");
        if(low==null)low=gameLow;
        saveLow(out,"allLow",low);
        saveLow(out,"yearLow",periods==null?entry.optJSONObject("historyLow_1y"):periods.optJSONObject("y1"));
        saveLow(out,"quarterLow",periods==null?entry.optJSONObject("historyLow_3m"):periods.optJSONObject("m3"));
        if(low!=null && (flag.equals("N") || flag.equals("H"))){
            long reference=Market.nativeAmount(shop,low);
            if(reference<0 || (flag.equals("N")?amount>reference:amount!=reference))flag="";
        }
        long storeLow=Market.nativeAmount(shop,entry.optJSONObject("storeLow"));
        if(storeLow>=0){out.put("storeLow",storeLow);if(amount>storeLow)flag="";}
        return out.put("paise",amount).put("flag",flag).put("voucher",entry.opt("voucher"))
                .put("country",PricingRegion.current.country).put("currency",Market.text(price,"currency"));
    }
    private static void saveLow(JSONObject offer,String label,JSONObject value) throws Exception{
        if(value!=null && PricingRegion.current.currency.equals(Market.text(value,"currency")) && value.opt("amountInt") instanceof Number
                && value.optLong("amountInt",-1)>=0)offer.put(label,value.getLong("amountInt"));
    }
    private static void collect(Map<String,JSONObject> games,JSONArray items) throws Exception {
        for(int i=0;i<items.length();i++){JSONObject game=items.getJSONObject(i);games.put(game.getString("id"),game);}
    }
    private static JSONArray games(JSONArray items,JSONObject quotes) throws Exception {
        JSONArray result=new JSONArray();
        for(int i=0;i<items.length();i++){
            JSONObject game=items.getJSONObject(i);String id=game.getString("id");
            result.put(new JSONObject().put("id",id).put("title",game.getString("title")).put("slug",game.opt("slug"))
                .put("assets",game.optJSONObject("assets")).put("type",game.opt("type"))
                .put("offers",consistentLows(quotes.optJSONArray(id))));
        }
        return result;
    }
    static JSONArray consistentLows(JSONArray offers) throws Exception{
        if(offers==null)return new JSONArray();
        long best=Long.MAX_VALUE,ts=now();
        for(JSONObject q:Market.objects(offers))if(Market.pcOffer(q) && Market.active(q,ts) && q.optLong("paise",-1)>=0
                && (!q.has("country") || PricingRegion.current.country.equals(Market.text(q,"country")))
                && (!q.has("currency") || PricingRegion.current.currency.equals(Market.text(q,"currency"))))best=Math.min(best,q.getLong("paise"));
        for(JSONObject q:Market.objects(offers))if(Market.historical(q) && q.getLong("paise")>best)
            q.put("flag",q.optLong("storeLow",-1)==q.getLong("paise")?"S":"");
        for(JSONObject q:Market.objects(offers))if(q.has("paise"))q.put("currentFloor",best);
        return offers;
    }
    static JSONObject restoreSnapshot(String raw) throws Exception{
        JSONObject snapshot=new JSONObject(raw);
        for(String list:Arrays.asList("wishlist","library","ignored","trending","deals","best","lows","free"))
            for(JSONObject game:Market.objects(snapshot.optJSONArray(list)))consistentLows(game.optJSONArray("offers"));
        return snapshot;
    }
    private static final Set<String> IN_FLIGHT_QUOTES = new HashSet<>();
    private void quotes(Collection<String> ids,String key,JSONObject book,long ttl) throws Exception {
        if(ids.isEmpty())return;
        String generation=generation();
        Set<String> missingSet=new LinkedHashSet<>();
        synchronized(QUOTES_LOCK) {
            long deadline=System.currentTimeMillis()+30000L;
            while(true){
                boolean waiting=false;
                for(String id:ids){
                    if(IN_FLIGHT_QUOTES.contains(id)){waiting=true;break;}
                }
                if(!waiting || System.currentTimeMillis()>=deadline)break;
                QUOTES_LOCK.wait(Math.max(1L,deadline-System.currentTimeMillis()));
            }
            JSONObject latest=saved("quotes");
            long ts=now();
            for(String id:ids){
                if(!book.has(id) && latest.has(id))book.put(id,latest.get(id));
                JSONObject row=book.optJSONObject(id);
                if(row==null || !generation.equals(row.optString("generation")) || row.optLong("saved")+ttl<=ts){
                    if(IN_FLIGHT_QUOTES.add(id))missingSet.add(id);
                }
            }
        }
        if(missingSet.isEmpty())return;
        ArrayList<String> missing=new ArrayList<>(missingSet);
        try {
            for(int offset=0;offset<missing.size();offset+=BATCH) {
                List<String> batch=missing.subList(offset,Math.min(offset+BATCH,missing.size()));
                JSONArray prices=(JSONArray)pricing("/games/prices/v3?country="+PricingRegion.current.country+"&vouchers=true","POST",key,new JSONArray(batch).toString());
                Map<String,JSONObject> byGame=new HashMap<>();
                for(int i=0;i<prices.length();i++){
                    JSONObject rec=prices.getJSONObject(i);JSONArray rows=rec.getJSONArray("deals");List<JSONObject> parsed=new ArrayList<>();
                    JSONObject lows=rec.optJSONObject("historyLow");
                    for(int j=0;j<rows.length();j++){JSONObject item=offer(rows.optJSONObject(j),lows==null?null:lows.optJSONObject("all"),lows);if(item!=null)parsed.add(item);}
                    parsed.sort(Comparator.comparingLong(item->item.optLong("paise",Long.MAX_VALUE)));
                    byGame.put(rec.getString("id"),new JSONObject().put("items",consistentLows(new JSONArray(parsed))).put("periods",lows));
                }
                synchronized(QUOTES_LOCK) {
                    JSONObject latest=saved("quotes");
                    long ts=now();
                    for(String id:batch){
                        JSONObject result=byGame.get(id);
                        // ITAD omits editions without current offers from successful batches.
                        if(result==null)result=new JSONObject().put("items",new JSONArray());
                        result.put("saved",ts).put("generation",generation);
                        book.put(id,result);
                        latest.put(id,result);
                    }
                    store.write("quotes",latest.toString());
                }
            }
        } finally {
            synchronized(QUOTES_LOCK) {
                IN_FLIGHT_QUOTES.removeAll(missingSet);
                QUOTES_LOCK.notifyAll();
            }
        }
    }
    private JSONObject dealPage(JSONObject filters) throws Exception {
        filters.put("country",PricingRegion.current.country);
        return (JSONObject) account("/deals/v2","POST",filters.toString());
    }

    private JSONArray discovery(String section) throws Exception {
        JSONArray shops = new JSONArray();
        for (int shop : Market.INR_SHOPS) shops.put(shop);
        JSONObject filter = new JSONObject().put("type",new JSONArray().put(1));
        JSONObject body = new JSONObject().put("shops",shops).put("filter",filter);
        if ("trending".equals(section)) body.put("sort","-trending");
        if ("best".equals(section)) body.put("sort","-cut");
        if ("lows".equals(section)) filter.put("flag","H");
        if ("free".equals(section)) {
            filter.put("price",new JSONObject().put("min",0).put("max",0));
            body.put("nondeals",true);
        }
        return dealPage(body.put("limit","deals".equals(section) ? 60 : 24)).getJSONArray("list");
    }

    private static void addOffer(JSONObject amounts, JSONObject game) throws Exception {
        JSONObject quote = offer(game.optJSONObject("deal"));
        if (quote == null) return;
        String id = game.getString("id");
        JSONArray offers = amounts.optJSONArray(id);
        if (offers == null) amounts.put(id,offers = new JSONArray());
        for (int i=0; i<offers.length(); i++) {
            JSONObject existing=offers.getJSONObject(i);
            if(quote.getString("url").equals(existing.getString("url"))){
                if(!existing.has("paise") && quote.has("paise"))offers.put(i,quote);
                return;
            }
        }
        offers.put(quote);
    }

    // Each page has one best offer per game. A separate shop filter preserves alternatives
    // and lets logged-in users compare eligible stores without distributing a shared key.
    private JSONObject listPrices(JSONArray games,boolean wishlist,int ttl) throws Exception {
        Set<String> wanted = new TreeSet<>();
        for (JSONObject g : Market.objects(games)) wanted.add(g.getString("id"));
        if (wanted.isEmpty()) return new JSONObject();
        String ids = String.join(",",wanted);
        String cacheName = wishlist ? "waitPrices" : "collectionPrices";
        JSONObject cache = saved(cacheName);
        String generation=generation();
        long completed = cache.optLong("completed");
        if (!cache.has("offers") || !cache.has("pages") || !ids.equals(cache.optString("ids")) || !generation.equals(cache.optString("generation")) || (completed>0 && completed+ttl<=now())
                || cache.optLong("started")+86400<=now()) {
            cache = new JSONObject().put("generation",generation).put("ids",ids).put("started",now()).put("offers",new JSONObject()).put("pages",new JSONObject());
        }
        JSONObject offers = cache.getJSONObject("offers"), pages = cache.getJSONObject("pages");
        if (cache.has("completed")) return offers;
        // For the library, a single multi-store query supplies the best verified price.
        // Many collections contain thousands of games, so request these pages only on entry.
        int pagesSinceWrite=0;
        try {
            for (int shop : wishlist ? Market.INR_SHOPS : new int[]{0}) {
                String shopKey = String.valueOf(shop);
                JSONArray shops = new JSONArray();
                if (wishlist) shops.put(shop);
                else for(int known : Market.INR_SHOPS) shops.put(known);
                int offset = pages.optInt(shopKey,0);
                while (offset >= 0) {
                    JSONObject filters = new JSONObject().put(wishlist ? "inWaitlist" : "inCollection",true);
                    JSONObject response = dealPage(new JSONObject().put("shops",shops)
                            .put("filter",filters).put("nondeals",true).put("mature",true).put("limit",BATCH).put("offset",offset));
                    for (JSONObject game : Market.objects(response.getJSONArray("list"))) {
                        if (wanted.contains(game.optString("id"))) addOffer(offers,game);
                    }
                    int next = response.optInt("nextOffset",-1);
                    if (response.optBoolean("hasMore") && next <= offset) throw new IOException("ITAD returned an invalid price page.");
                    offset = response.optBoolean("hasMore") ? next : -1;
                    pages.put(shopKey,offset);
                    if (++pagesSinceWrite >= 5) {
                        store.write(cacheName,cache.toString());
                        pagesSinceWrite = 0;
                    }
                }
            }
            cache.put("completed",now());
            store.write(cacheName,cache.toString());
            pagesSinceWrite = 0;
            return offers;
        } finally {
            if (pagesSinceWrite > 0) {
                try { store.write(cacheName,cache.toString()); } catch (Exception ignored) {}
            }
        }
    }

    JSONArray library(JSONArray collection) throws Exception {
        return games(collection,listPrices(collection,false,CACHE_SECONDS));
    }

    JSONObject detailPrices(JSONObject game) throws Exception {
        String key = pricingKey();
        if (key.isEmpty() && !stagingProxy) return game;
        String id = game.getString("id");
        JSONObject book = new JSONObject();
        try {
            quotes(Collections.singleton(id),key,book,CACHE_SECONDS);
        } catch (IOException unavailable) {
            if(book.optJSONObject(id)==null)throw unavailable;
            game=new JSONObject(game.toString()).put("offerWarning","Showing saved offers. Couldn’t update prices.");
        }
        JSONObject quote=book.getJSONObject(id);
        return new JSONObject(game.toString()).put("offers",consistentLows(quote.getJSONArray("items"))).put("periods",quote.optJSONObject("periods"));
    }

    private static final String[] DISCOVERY_SECTIONS = {"deals","trending","lows","best","free"};
    private JSONObject accountLists() throws Exception {
        String generation = generation();
        long ts = now();
        JSONObject lists = saved("lists");
        if (lists.has("best") && generation.equals(lists.optString("generation")) && fresh(lists.optLong("saved"),ts)) return lists;
        JSONObject fresh = new JSONObject();
        JSONObject cachedDiscovery = saved("discoveryCache");
        boolean reuseDiscovery = cachedDiscovery.has("best")
                && generation.equals(cachedDiscovery.optString("generation"))
                && fresh(cachedDiscovery.optLong("saved"),ts);
        if (reuseDiscovery) {
            fresh.put("name", Market.text(cachedDiscovery,"name"));
        } else {
            JSONObject profile = (JSONObject)account("/user/info/v2","GET",null);
            String username=Market.text(profile,"username");
            fresh.put("name",username.isEmpty()?Market.text(lists,"name"):username);
        }
        fresh.put("wishlist",account("/waitlist/games/v1","GET",null));
        fresh.put("library",account("/collection/games/v1","GET",null));
        fresh.put("ignored",account("/ignored/games/v1","GET",null));
        if (reuseDiscovery) {
            for (String section : DISCOVERY_SECTIONS) fresh.put(section,cachedDiscovery.getJSONArray(section));
            fresh.put("saved",cachedDiscovery.getLong("saved")).put("generation",generation);
        } else {
            JSONObject discoveryOut = new JSONObject().put("name",Market.text(fresh,"name"))
                    .put("saved",ts).put("generation",generation);
            for (String section : DISCOVERY_SECTIONS) {
                JSONArray feed = discovery(section);
                fresh.put(section,feed);
                discoveryOut.put(section,feed);
            }
            fresh.put("saved",ts).put("generation",generation);
            store.write("discoveryCache",discoveryOut.toString());
        }
        store.write("lists",fresh.toString());
        return fresh;
    }

    JSONObject dashboard() throws Exception {
        String key = pricingKey();
        boolean catalogQuotes=stagingProxy || !key.isEmpty();
        JSONObject lists = accountLists();
        JSONObject amounts = new JSONObject();
        List<String> priced = Arrays.asList("wishlist","deals","trending","lows","best","free");
        Map<String,JSONObject> titles = new LinkedHashMap<>();
        for (String section : priced) collect(titles,lists.getJSONArray(section));
        String warning = "";
        int retryAfter = 0;
        boolean proxyRetry=false;
        try {
            if (!catalogQuotes) {
                amounts = listPrices(lists.getJSONArray("wishlist"),true,CACHE_SECONDS);
            } else {
                JSONObject book = new JSONObject();
                quotes(titles.keySet(),key,book,CACHE_SECONDS);
                for (String id : titles.keySet()) amounts.put(id,book.getJSONObject(id).getJSONArray("items"));
            }
        } catch (IOException ex) {
            if (ex instanceof Failure && ((Failure)ex).status == 401) throw ex;
            warning = ex instanceof Failure ? ex.getMessage() : "The store price check was interrupted.";
            if (ex instanceof Failure){
                Failure failure=(Failure)ex;
                retryAfter=failure.retry;
                proxyRetry=failure.proxy;
            }
            // Keep dated same-account observations during outages. Expired offers are hidden by Market.
            JSONObject previous = saved("snapshot");
            if (previous.optLong("schema")==2) {
                for (String section : priced) for (JSONObject game : Market.objects(previous.optJSONArray(section))) {
                    JSONArray prior=game.optJSONArray("offers");if(prior==null || prior.length()==0)continue;
                    for(JSONObject row:Market.objects(prior))if(!row.has("cachedAt"))row.put("cachedAt",previous.optLong("saved"));
                    amounts.put(game.getString("id"),prior);
                }
                if(amounts.length()>0)warning+=" Showing saved offers.";
            }
        }
        // A feed's best offer is independently usable if the private price query failed.
        for (String section : Arrays.asList("deals","trending","lows","best","free")) {
            for (JSONObject g : Market.objects(lists.getJSONArray(section))) {
                JSONArray existing=amounts.optJSONArray(g.getString("id"));
                boolean verified=false;
                for(JSONObject row:Market.objects(existing))if(row.has("paise") && Market.pcOffer(row) && Market.active(row,now())){verified=true;break;}
                if(!catalogQuotes || !verified)addOffer(amounts,g);
            }
        }
        JSONObject result = new JSONObject().put("name",Market.accountName(lists)).put("schema",2)
                .put("saved",catalogQuotes?now():lists.getLong("saved")).put("personal",catalogQuotes)
                .put("warning",warning).put("retryAfter",retryAfter);
        if(stagingProxy)result.put("stagingProxy",2);
        if(proxyRetry)result.put("proxyRetry",true);
        for (String section : Arrays.asList("wishlist","deals","trending","lows","best","free","library","ignored")) {
            result.put(section,games(lists.getJSONArray(section),amounts));
        }
        return result;
    }

    JSONArray cachedSearch(String query) throws Exception {
        String term=TitleIndex.words(query);
        if(term.length()<2)return new JSONArray();
        String generation=generation();
        synchronized(SEARCH_LOCK) {
            JSONObject cached = saved("searchCache");
            if(!generation.equals(cached.optString("generation")))return null;
            JSONArray history=cached.optJSONArray("entries");
            long ts=now();
            for(JSONObject entry:Market.objects(history)){
                if(!fresh(entry.optLong("saved"),ts))continue;
                if(term.equals(entry.optString("query")))return entry.getJSONArray("results");
            }
        }
        return null;
    }

    private void cacheSearch(String term,JSONArray result) throws Exception {
        String generation=generation();
        synchronized(SEARCH_LOCK) {
            JSONObject cached = saved("searchCache");
            JSONArray history=generation.equals(cached.optString("generation"))?cached.optJSONArray("entries"):null;
            JSONArray recent=new JSONArray();
            long ts=now();
            for(JSONObject entry:Market.objects(history)){
                if(!fresh(entry.optLong("saved"),ts))continue;
                if(term.equals(entry.optString("query")))continue;
                recent.put(entry);
            }
            while(recent.length()>=16)recent.remove(0);
            recent.put(new JSONObject().put("query",term).put("saved",ts).put("results",result));
            store.write("searchCache",new JSONObject().put("generation",generation).put("entries",recent).toString());
        }
    }

    JSONArray searchTitles(String query) throws Exception {
        String key = pricingKey();
        if (key.isEmpty() && !stagingProxy) throw new Failure(403,0,"Add a personal key in Account to search the full catalog.");
        return (JSONArray)pricing("/games/search/v1?results=25&title="+encode(query.trim()),"GET",key,null);
    }

    private static void classifyPcCandidates(JSONArray games,Set<String> pending,Set<String> confirmed) throws Exception {
        for(JSONObject game:Market.objects(games)){
            if(!Market.pcEdition(game))continue;
            String id=game.getString("id");
            boolean desktop=false;
            for(JSONObject offer:Market.objects(game.optJSONArray("offers"))){
                if(Market.supports(offer,"PC") || Market.pcOffer(offer) && offer.optInt("shopId")==61){desktop=true;break;}
            }
            if(desktop)confirmed.add(id);else pending.add(id);
        }
    }

    private static final long PC_MAP_HIT_TTL = 7L * 24 * 60 * 60;
    private static final long PC_MAP_MISS_TTL = CACHE_SECONDS;
    private static final int PC_MAP_MAX = 1000;

    private JSONObject readPcMappings() {
        synchronized (SEARCH_LOCK) {
            try { return saved("pcMappings"); }
            catch (Exception corrupt) { return new JSONObject(); }
        }
    }
    private void savePcMappings(Collection<String> hits, Collection<String> misses) {
        if (hits.isEmpty() && misses.isEmpty()) return;
        synchronized (SEARCH_LOCK) {
            try {
                JSONObject cached = saved("pcMappings");
                long ts = now();
                List<String> stale = new ArrayList<>();
                for (Iterator<String> it = cached.keys(); it.hasNext(); ) {
                    String k = it.next();
                    long raw = cached.optLong(k, 0);
                    long age = ts - Math.abs(raw);
                    long limit = raw > 0 ? PC_MAP_HIT_TTL : PC_MAP_MISS_TTL;
                    if (raw == 0 || age >= limit || age < 0) stale.add(k);
                }
                for (String k : stale) cached.remove(k);
                for (String id : hits) cached.put(id, ts);
                for (String id : misses) cached.put(id, -ts);
                while (cached.length() > PC_MAP_MAX) {
                    Iterator<String> it = cached.keys();
                    if (!it.hasNext()) break;
                    it.next();
                    it.remove();
                }
                store.write("pcMappings", cached.toString());
            } catch (Exception ignored) {}
        }
    }
    private void applyPcMappingCache(Set<String> pending, Set<String> confirmed) {
        if (pending.isEmpty()) return;
        JSONObject cached = readPcMappings();
        long ts = now();
        for (Iterator<String> it = pending.iterator(); it.hasNext(); ) {
            String id = it.next();
            long raw = cached.optLong(id, 0);
            if (raw > 0 && ts >= raw && ts - raw < PC_MAP_HIT_TTL) {
                confirmed.add(id);
                it.remove();
            } else if (raw < 0 && ts >= -raw && ts - (-raw) < PC_MAP_MISS_TTL) {
                it.remove();
            }
        }
    }
    private static void applyMappedShop(JSONObject mapped, Set<String> pending, Set<String> confirmed, Set<String> newHits) {
        if (mapped == null) return;
        for (Iterator<String> it = pending.iterator(); it.hasNext(); ) {
            String id = it.next();
            JSONArray ids = mapped.optJSONArray(id);
            if (ids != null && ids.length() > 0) {
                confirmed.add(id);
                newHits.add(id);
                it.remove();
            }
        }
    }

    JSONArray filterPcSearchParallel(String query,JSONArray games,java.util.concurrent.ExecutorService pool) throws Exception {
        String key = pricingKey();
        Set<String> pending=new LinkedHashSet<>(),confirmed=new HashSet<>(),newHits=new HashSet<>();
        classifyPcCandidates(games,pending,confirmed);
        applyPcMappingCache(pending,confirmed);
        if(!pending.isEmpty()){
            IOException firstError=null;
            boolean allQueried=true;
            // Query Steam (61) first; most PC titles resolve there, avoiding 2 extra lookup calls.
            try{
                JSONObject steam=(JSONObject)pricing("/lookup/shop/61/id/v1","POST",key,new JSONArray(pending).toString());
                applyMappedShop(steam,pending,confirmed,newHits);
            }catch(IOException ex){
                firstError=ex;
                allQueried=false;
            }
            if(!pending.isEmpty()){
                String body=new JSONArray(pending).toString();
                int[] rest={35,16};
                List<java.util.concurrent.Future<JSONObject>> futures=new ArrayList<>(rest.length);
                for(int shop:rest){
                    final String path="/lookup/shop/"+shop+"/id/v1";
                    futures.add(pool.submit(()->(JSONObject)pricing(path,"POST",key,body)));
                }
                for(java.util.concurrent.Future<JSONObject> future:futures){
                    try{
                        applyMappedShop(future.get(),pending,confirmed,newHits);
                    }catch(Exception ex){
                        allQueried=false;
                        if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
                        Throwable cause=ex instanceof java.util.concurrent.ExecutionException && ex.getCause()!=null?ex.getCause():ex;
                        if(cause instanceof IOException && firstError==null)firstError=(IOException)cause;
                    }
                }
            }
            savePcMappings(newHits,allQueried?pending:Collections.emptySet());
            if(confirmed.isEmpty() && firstError!=null)throw firstError;
        }
        JSONArray result=new JSONArray();
        for(JSONObject game:Market.objects(games))if(confirmed.contains(game.optString("id")))result.put(game);
        String term=TitleIndex.words(query);
        if(term.length()>=2)cacheSearch(term,result);
        return result;
    }

    JSONArray search(String query) throws Exception {
        String key = pricingKey();
        if (key.isEmpty() && !stagingProxy) throw new Failure(403,0,"Add a personal key in Account to search the full catalog.");
        String term=TitleIndex.words(query);
        if(term.length()<2)return new JSONArray();
        JSONArray hit=cachedSearch(query);
        if(hit!=null)return hit;
        JSONArray found=(JSONArray)pricing("/games/search/v1?results=25&title="+encode(query.trim()),"GET",key,null);
        JSONArray result=pcSearchResults(priceCatalog(found,key),key);
        cacheSearch(term,result);
        return result;
    }

    private JSONArray pcSearchResults(JSONArray games,String key) throws Exception {
        Set<String> pending=new LinkedHashSet<>(),confirmed=new HashSet<>(),newHits=new HashSet<>();
        classifyPcCandidates(games,pending,confirmed);
        applyPcMappingCache(pending,confirmed);
        boolean allQueried=true;
        // Catalog mappings survive a delisting. They identify the edition without furnishing a price.
        for(int shop:new int[]{61,35,16}){
            if(pending.isEmpty())break;
            JSONObject mapped;
            try{
                String path="/lookup/shop/"+shop+"/id/v1";
                String body=new JSONArray(pending).toString();
                mapped=(JSONObject)pricing(path,"POST",key,body);
            }
            catch(IOException unavailable){
                allQueried=false;
                if(confirmed.isEmpty())throw unavailable;
                break;
            }
            applyMappedShop(mapped,pending,confirmed,newHits);
        }
        savePcMappings(newHits,allQueried?pending:Collections.emptySet());
        JSONArray result=new JSONArray();
        for(JSONObject game:Market.objects(games))if(confirmed.contains(game.optString("id")))result.put(game);
        return result;
    }

    JSONArray priceCatalog(JSONArray found) throws Exception {return priceCatalog(found,pricingKey());}
    private JSONArray priceCatalog(JSONArray found,String key) throws Exception {
        Map<String,JSONObject> titles=new LinkedHashMap<>();
        collect(titles,found);
        JSONObject book=new JSONObject(),prices=new JSONObject();
        quotes(titles.keySet(),key,book,CACHE_SECONDS);
        for(String id:titles.keySet())prices.put(id,book.getJSONObject(id).getJSONArray("items"));
        return games(found,prices);
    }
    void changeWaitlist(String id,boolean add) throws Exception {
        changeList("wishlist",id,add);
    }
    private void pruneListPriceCache(String cacheName, String removedId) {
        try {
            JSONObject cache = saved(cacheName);
            if (!cache.has("completed") || !cache.has("offers")) {
                store.remove(cacheName);
                return;
            }
            String rawIds = cache.optString("ids");
            if (rawIds.isEmpty()) {
                store.remove(cacheName);
                return;
            }
            List<String> kept = new ArrayList<>();
            boolean found = false;
            for (String part : rawIds.split(",")) {
                if (removedId.equals(part)) found = true;
                else if (!part.isEmpty()) kept.add(part);
            }
            if (!found) return;
            cache.put("ids", String.join(",", kept));
            cache.getJSONObject("offers").remove(removedId);
            store.write(cacheName, cache.toString());
        } catch (Exception ignored) {
            store.remove(cacheName);
        }
    }
    void changeList(String list,String id,boolean add) throws Exception {
        UUID.fromString(id);
        String path,scope;
        switch(list){
            case "wishlist":path="/waitlist/games/v1";scope="wait_write";break;
            case "library":path="/collection/games/v1";scope="coll_write";break;
            case "ignored":path="/ignored/games/v1";scope="ignored_write";break;
            default:throw new IllegalArgumentException("Unknown account list");
        }
        if(!permits(scope))throw new Consent(scope);
        account(path,add?"PUT":"DELETE",new JSONArray().put(id).toString());
        store.remove("lists");
        if(list.equals("wishlist")){
            if(add)store.remove("waitPrices");
            else pruneListPriceCache("waitPrices",id);
        }
        if(list.equals("library")){
            if(add)store.remove("collectionPrices");
            else pruneListPriceCache("collectionPrices",id);
        }
    }
    private JSONArray freshCachedWishlist() {
        try {
            JSONObject lists = saved("lists");
            long ts = now(), savedAt = lists.optLong("saved");
            if (lists.has("wishlist") && generation().equals(lists.optString("generation"))
                    && savedAt > 0 && ts >= savedAt && ts - savedAt < WINDOW) {
                return lists.optJSONArray("wishlist");
            }
        } catch (Exception ignored) {}
        return null;
    }
    JSONObject monitoredPrices(PriceAlerts alerts) throws Exception {
        JSONArray wishlist=null;
        if(alerts.universalEnabled()){
            wishlist=freshCachedWishlist();
            if(wishlist==null)wishlist=(JSONArray)account("/waitlist/games/v1","GET",null);
            alerts.reconcileUniversal(wishlist);
        }
        return monitoredPrices(alerts.rules,wishlist);
    }
    private JSONObject monitoredPrices(JSONObject rules,JSONArray wishlist) throws Exception {
        List<String> ids=new ArrayList<>();rules.keys().forEachRemaining(ids::add);
        JSONObject result=new JSONObject();
        if(ids.isEmpty())return result;
        String key=pricingKey();
        if(stagingProxy || !key.isEmpty()){
            JSONObject book=new JSONObject();quotes(ids,key,book,WINDOW);
            for(String id:ids)result.put(id,consistentLows(book.getJSONObject(id).getJSONArray("items")));
            return result;
        }
        if(wishlist==null){
            wishlist=freshCachedWishlist();
            if(wishlist==null)wishlist=(JSONArray)account("/waitlist/games/v1","GET",null);
        }
        JSONObject all=listPrices(wishlist,true,WINDOW);
        for(String id:ids)result.put(id,consistentLows(all.optJSONArray(id)));
        return result;
    }
    JSONObject gameNote(String id) throws Exception {
        UUID.fromString(id);
        if(!permits("notes_read"))throw new Consent("notes_read notes_write");
        JSONObject cache=saved("gameNotes");
        if(!fresh(cache.optLong("saved"),now()) || !generation().equals(cache.optString("generation"))){
            try{
                JSONArray notes=(JSONArray)account("/user/notes/v1","GET",null);JSONObject entries=new JSONObject();
                for(JSONObject row:Market.objects(notes))entries.put(row.getString("gid"),row.getString("note"));
                cache=new JSONObject().put("generation",generation()).put("saved",now()).put("entries",entries);store.write("gameNotes",cache.toString());
            }catch(IOException e){
                if(!cache.has("entries"))throw e;
                return new JSONObject().put("note",cache.getJSONObject("entries").optString(id)).put("cached",true);
            }
        }
        return new JSONObject().put("note",cache.getJSONObject("entries").optString(id));
    }
    void writeNote(String id,String text) throws Exception {
        UUID.fromString(id);
        if(!permits("notes_write"))throw new Consent("notes_read notes_write");
        JSONArray body=new JSONArray();
        if(text.isEmpty())body.put(id);else body.put(new JSONObject().put("gid",id).put("note",text));
        account("/user/notes/v1",text.isEmpty()?"DELETE":"PUT",body.toString());
        store.remove("gameNotes");
    }
}
