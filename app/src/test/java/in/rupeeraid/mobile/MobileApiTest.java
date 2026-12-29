package in.rupeeraid.mobile;

import static org.junit.Assert.*;
import org.junit.Test;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.*;

public class MobileApiTest {
    static final String ID="018d937f-012f-73b8-ab2c-898516969e6a";
    static class Memory extends HashMap<String,String> implements MobileApi.Storage {
        public String read(String name){return getOrDefault(name,"");}
        public void write(String name,String value){put(name,value);}
        public void remove(String name){super.remove(name);}
    }
    static JSONObject game() throws Exception {return new JSONObject().put("id",ID).put("title","Contract test").put("slug","contract-test");}
    static JSONObject offer(String shop,String currency) throws Exception {
        return new JSONObject().put("shop",new JSONObject().put("name",shop))
            .put("price",new JSONObject().put("currency",currency).put("amountInt",0))
            .put("regular",new JSONObject().put("currency",currency).put("amountInt",15000))
            .put("url","https://itad.link/example/?affiliate=test").put("cut",100)
            .put("timestamp","2026-01-01T12:00:00+05:30").put("voucher","INDIA");
    }
    @Test public void stagingSearchAndPricesUseItadSessionWithoutSendingKeyOrRefreshToken() throws Exception {
        Memory disk=new Memory();
        disk.write("oauth",new JSONObject().put("access_token","old").put("refresh_token","renew")
            .put("expires",Long.MAX_VALUE).toString());
        disk.write("personalKey","saved-personal-key");
        String proxy="https://rupeeraid-api-staging.rupeeraid-api.workers.dev";
        List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(disk,"client",(url,method,header,credential,format,body)->{
            calls.add(url);
            if(url.equals("https://isthereanydeal.com/oauth/token/")){
                assertEquals("",header);
                assertTrue(body.contains("refresh_token=renew"));
                return new JSONObject().put("access_token","new").put("token_type","Bearer");
            }
            assertTrue(url.startsWith(proxy+"/v1/games/"));
            assertEquals("Authorization",header);
            if(credential.equals("Bearer old"))throw new MobileApi.Failure(401,0,"Expired");
            assertEquals("Bearer new",credential);
            if(method.equals("GET"))return new JSONArray().put(game());
            assertEquals(ID,new JSONArray(body).getString(0));
            return new JSONArray().put(new JSONObject().put("id",ID)
                .put("deals",new JSONArray().put(offer("Steam","INR"))));
        },true);
        assertEquals(1,api.search("contract").length());
        assertEquals(Arrays.asList(proxy+"/v1/games/search?results=25&title=contract",
            "https://isthereanydeal.com/oauth/token/",proxy+"/v1/games/search?results=25&title=contract",
            proxy+"/v1/games/prices?country=IN&vouchers=true"),calls);
        assertEquals("saved-personal-key",disk.read("personalKey"));
    }
    @Test public void stagingCatalogRoutesNeedNoPersonalKeyAndAccountWritesStayDirect() throws Exception {
        Memory disk=new Memory();
        disk.write("oauth",new JSONObject().put("access_token","session").put("expires",Long.MAX_VALUE)
            .put("scope",MobileApi.OLD_SCOPE).toString());
        List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(disk,"client",(url,method,header,credential,format,body)->{
            assertEquals("Authorization",header);
            assertEquals("Bearer session",credential);
            calls.add(method+" "+url);
            return new JSONObject();
        },true);
        assertTrue(api.hasCatalogAccess());
        String proxy="https://rupeeraid-api-staging.rupeeraid-api.workers.dev/v1";
        for(String path:Arrays.asList("/games/info/v2","/stats/waitlist/v1","/games/history/v2",
                "/games/bundles/v2","/games/giveaways/v1")){
            api.gameData(path+"?id="+ID,"GET",null);
            assertEquals("GET "+proxy+path+"?id="+ID,calls.get(calls.size()-1));
        }
        for(String path:Arrays.asList("/games/storelow/v2","/games/historylow/v1","/games/subs/v1",
                "/lookup/id/shop/61/v1","/lookup/shop/61/id/v1","/lookup/shop/35/id/v1","/lookup/shop/16/id/v1")){
            api.gameData(path,"POST","[]");
            assertEquals("POST "+proxy+path,calls.get(calls.size()-1));
        }
        assertThrows(MobileApi.Failure.class,()->api.gameData("/user/info/v2","GET",null));
        api.changeWaitlist(ID,true);
        assertEquals("PUT https://api.isthereanydeal.com/waitlist/games/v1",calls.get(calls.size()-1));
    }
    @Test public void stagingCatalogCooldownDoesNotBlockAnAccountWrite() throws Exception {
        Memory disk=new Memory();
        disk.write("oauth",new JSONObject().put("access_token","session").put("expires",Long.MAX_VALUE)
            .put("scope",MobileApi.OLD_SCOPE).toString());
        List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(disk,"client",(url,method,header,credential,format,body)->{
            calls.add(url);
            if(url.contains(".workers.dev/"))throw new MobileApi.Failure(429,30,"Catalog rate limited");
            return new JSONObject();
        },true);
        MobileApi.Failure first=assertThrows(MobileApi.Failure.class,()->api.search("portal"));
        assertEquals(429,first.status);
        assertTrue(first.proxy);
        assertTrue(api.cooldownUntil(true)>0);
        assertEquals(0,api.cooldownUntil(false));
        assertTrue(assertThrows(MobileApi.Failure.class,()->api.search("quake")).proxy);
        api.changeWaitlist(ID,true);
        assertEquals(2,calls.size());
        assertEquals("https://api.isthereanydeal.com/waitlist/games/v1",calls.get(1));
    }
    @Test public void earlyAccessTokenRejectionRenewsOnceAndKeepsPricingKey() throws Exception {
        Memory disk=new Memory();
        disk.write("oauth",new JSONObject().put("access_token","old").put("refresh_token","renew")
            .put("expires",Long.MAX_VALUE).toString());
        disk.write("personalKey","personal");
        List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(disk,"client",(url,method,header,credential,format,body)->{
            calls.add(credential);
            if(credential.equals("Bearer old"))throw new MobileApi.Failure(401,0,"Expired");
            if(url.endsWith("/oauth/token/")){
                assertTrue(body.contains("refresh_token=renew"));
                return new JSONObject().put("access_token","new").put("token_type","Bearer");
            }
            return new JSONObject().put("list",new JSONArray().put(game().put("deal",offer("Steam","INR"))));
        });
        api.resolveRegion("IN");
        assertEquals(Arrays.asList("Bearer old","","Bearer new"),calls);
        assertEquals("renew",new JSONObject(disk.read("oauth")).getString("refresh_token"));
        assertEquals("personal",disk.read("personalKey"));
    }
    @Test public void regionUsesCurrencyReturnedByItad() throws Exception {
        Memory memory=new Memory();
        memory.write("oauth",new JSONObject().put("expires",Long.MAX_VALUE).put("access_token","test").toString());
        MobileApi api=new MobileApi(memory,"client",(url,method,header,credential,format,body)->{
            assertEquals("JP",new JSONObject(body).getString("country"));
            return new JSONObject().put("list",new JSONArray().put(game().put("deal",offer("Steam","JPY"))));
        });
        PricingRegion original=PricingRegion.current;
        try {
            PricingRegion.current=api.resolveRegion("JP");
            assertEquals("JPY",PricingRegion.current.currency);
            assertEquals("JP",MobileApi.offer(offer("Steam","JPY")).getString("country"));
            assertFalse(MobileApi.offer(offer("Steam","INR")).has("paise"));
        } finally { PricingRegion.current=original; }
    }
    @Test public void directOAuthCacheAndPersonalPricing() throws Exception {
        Memory memory=new Memory();List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(memory,"public-id",(url,method,header,credential,format,body)->{
            calls.add(url);
            if(url.equals("https://isthereanydeal.com/oauth/token/")){
                assertTrue(body.contains("code_verifier="));assertFalse(body.contains("secret"));
                assertTrue(body.contains("redirect_uri=in.rupeeraid.mobile%3A%2F%2Fsignin"));
                return new JSONObject().put("access_token","OAuth").put("token_type","bearer").put("expires_in",3600);
            }
            assertTrue(url.startsWith("https://api.isthereanydeal.com/"));
            if(header.equals("Authorization"))assertEquals("Bearer OAuth",credential);
            if(url.contains("/user/info/"))return new JSONObject().put("username","One");
            if(url.contains("/waitlist/"))return method.equals("GET")?new JSONArray().put(game()):new JSONObject();
            if(url.contains("/collection/") || url.contains("/ignored/"))return new JSONArray();
            if(url.contains("/deals/")){
                if(method.equals("POST"))assertEquals("IN",new JSONObject(body).getString("country"));
                else assertTrue(url.contains("country=IN"));
                return new JSONObject().put("list",new JSONArray().put(game().put("deal",offer("Steam","INR"))));
            }
            assertEquals("ITAD-API-Key",header);assertEquals("personal",credential);
            assertTrue(url.contains("country=IN")); assertEquals(ID,new JSONArray(body).get(0));
            return new JSONArray().put(new JSONObject().put("id",ID).put("deals",new JSONArray()
                .put(offer("Other store","INR")).put(offer("Steam","USD")).put(offer("Steam","INR"))));
        });
        api.login("code","verifier");
        JSONObject first=api.dashboard();
        assertEquals(14,calls.size());assertFalse(first.getBoolean("personal"));
        assertEquals(0,first.getJSONArray("wishlist").getJSONObject(0).getJSONArray("offers").getJSONObject(0).getInt("paise"));
        api.dashboard();assertEquals(14,calls.size());
        api.setKey("personal");JSONObject personal=api.dashboard();assertEquals(16,calls.size());
        JSONArray offers=personal.getJSONArray("wishlist").getJSONObject(0).getJSONArray("offers");
        assertEquals(3,offers.length());assertEquals("INDIA",offers.getJSONObject(0).getString("voucher"));
        assertTrue(offers.getJSONObject(0).getString("url").endsWith("affiliate=test"));
        assertTrue(offers.getJSONObject(1).has("paise"));assertFalse(offers.getJSONObject(2).has("paise"));
        api.dashboard();assertEquals(16,calls.size());api.changeWaitlist(ID,true);assertFalse(memory.containsKey("lists"));
        api.setKey("");assertTrue(memory.read("personalKey").isEmpty());
    }
    @Test public void detailsSurviveReopenAndManualSyncKeepsOfflineFallback() throws Exception {
        Memory disk=new Memory();
        disk.write("personalKey","test");
        int[] calls={0};
        MobileApi.Transport transport=(url,method,header,key,format,body)->{
            if(++calls[0]==2)throw new java.io.IOException("offline");
            return new JSONObject().put("releaseDate","2012-11-28");
        };
        MobileApi api=new MobileApi(disk,"app",transport);
        JSONObject first=new GameCatalog(api,disk).load(game(),"about");
        assertEquals(1,calls[0]);
        long saved=first.getLong("saved");
        assertTrue(MobileApi.fresh(saved,saved+3599));
        assertFalse(MobileApi.fresh(saved,saved+3600));
        MobileApi reopened=new MobileApi(disk,"app",transport);
        GameCatalog catalog=new GameCatalog(reopened,disk);
        catalog.load(game(),"about");
        assertEquals(1,calls[0]);
        reopened.beginRefresh();
        JSONObject stale=catalog.load(game(),"about");
        assertTrue(stale.has("message"));
        assertEquals("2012-11-28",stale.getJSONObject("data").getString("releaseDate"));
        assertFalse(catalog.load(game(),"about").has("message"));
        catalog.load(game(),"about");
        assertEquals(3,calls[0]);
    }
    @Test public void localBudgetAndProviderBackoffSurviveReopen() throws Exception {
        Memory m=new Memory();JSONArray calls=new JSONArray();long now=System.currentTimeMillis()/1000;
        for(int i=0;i<100;i++)calls.put(now);
        m.write("quota",new JSONObject().put("calls",calls).toString());
        int[] n={0}; MobileApi.Transport t=(a,b,c,d,e,f)->{n[0]++;throw new MobileApi.Failure(429,75,"later");};
        MobileApi api=new MobileApi(m,"id",t);
        assertEquals(429,assertThrows(MobileApi.Failure.class,()->api.login("a","b")).status);assertEquals(0,n[0]);
        assertEquals(75,assertThrows(MobileApi.Failure.class,()->api.setKey("private")).retry);
        assertTrue(assertThrows(MobileApi.Failure.class,()->new MobileApi(m,"id",t).setKey("private")).retry>0);
        assertEquals(1,n[0]);assertTrue(m.read("personalKey").isEmpty());
    }
    @Test public void expiredOffersAndUnsafeLinksAreOmitted() throws Exception {
        assertNull(MobileApi.offer(offer("Steam","INR").put("expiry","2020-01-01T00:00:00Z")));
        assertNull(MobileApi.offer(offer("Steam","INR").put("url","javascript:void(0)")));
        assertEquals(300,MobileApi.retry(null));assertEquals(65,MobileApi.retry("65"));
    }

    @Test public void oauthPricesWaitlistedGamesOutsideDiscoveryIncludingFullPriceAndPagination() throws Exception {
        Memory m=new Memory();
        m.write("oauth",new JSONObject().put("access_token","oauth").put("expires",System.currentTimeMillis()/1000+1000).toString());
        JSONObject unseen=game().put("title","Far Cry 3").put("assets",new JSONObject().put("banner300","https://assets.isthereanydeal.com/example.jpg"));
        int[] pages={0};
        MobileApi api=new MobileApi(m,"public",(url,method,header,credential,format,body)->{
            assertEquals("Bearer oauth",credential);
            if(url.endsWith("/user/info/v2"))return new JSONObject().put("username",JSONObject.NULL);
            if(url.endsWith("/waitlist/games/v1"))return new JSONArray().put(unseen);
            if(!url.endsWith("/deals/v2"))return new JSONArray();
            JSONObject req=new JSONObject(body);
            assertEquals("IN",req.getString("country"));
            JSONObject response=new JSONObject().put("list",new JSONArray()).put("hasMore",false);
            if(!req.getJSONObject("filter").optBoolean("inWaitlist"))return response;
            assertTrue(req.getBoolean("nondeals"));assertTrue(req.getBoolean("mature"));
            int shop=req.getJSONArray("shops").getInt(0);pages[0]++;
            if(shop==61 && req.getInt("offset")==0)return response.put("hasMore",true).put("nextOffset",200);
            if(shop!=36 && shop!=61)return response;
            JSONObject record=offer(shop==36?"GreenManGaming":"Steam","INR")
                    .put("shop",new JSONObject().put("id",shop).put("name",shop==36?"GreenManGaming":"Steam"))
                    .put("cut",0).put("price",new JSONObject().put("amountInt",24900).put("currency","INR"))
                    .put("regular",new JSONObject().put("amountInt",24900).put("currency","INR")).put("url","https://itad.link/test/"+shop);
            return response.put("list",new JSONArray().put(new JSONObject().put("id",ID).put("deal",record)));
        });
        JSONObject data=api.dashboard(), farCry=data.getJSONArray("wishlist").getJSONObject(0);
        assertEquals("IsThereAnyDeal member",data.getString("name"));
        assertEquals(0,data.getJSONArray("deals").length());assertEquals(5,pages[0]);assertEquals(2,farCry.getJSONArray("offers").length());
        assertEquals(24900,Market.best(farCry,"All").getLong("paise"));
        assertTrue(Market.art(farCry,"banner300").startsWith("https://assets.isthereanydeal.com/"));
        api.dashboard();assertEquals(5,pages[0]);
    }

    @Test public void cheapestVerifiedOfferRespectsPlatformAndHistoricalFlags() throws Exception {
        JSONObject raw=offer("Steam","INR").put("flag","N")
            .put("platforms",new JSONArray().put(new JSONObject().put("name","Windows")));
        JSONObject pc=MobileApi.offer(raw);
        JSONObject xbox=new JSONObject(pc.toString()).put("paise",99900).put("flag","S")
            .put("platforms",new JSONArray().put(new JSONObject().put("name","Xbox Series X")));
        JSONObject unknown=new JSONObject(pc.toString());unknown.remove("paise");
        JSONObject item=game().put("offers",new JSONArray().put(unknown).put(xbox).put(pc));
        JSONObject data=new JSONObject().put("lows",new JSONArray().put(item)).put("deals",new JSONArray().put(item));
        assertTrue(Market.historical(Market.best(item,"All")));assertEquals(xbox,Market.best(item,"Xbox"));
        assertTrue(Market.rows(data,"lows","Xbox","","Default").isEmpty());assertTrue(Market.rows(data,"deals","Switch","","Price").isEmpty());
        assertEquals(1,Market.rows(data,"free","PC","","Default").size());assertNull(Market.best(item,"PlayStation"));
        assertEquals(139084,Market.nativeAmount(new JSONObject().put("id",20).put("name","GameBillet"),new JSONObject().put("currency","INR").put("amountInt",139084)));
        assertEquals("",Market.art(game().put("assets",new JSONObject().put("boxart","https://example.org/pic")),"boxart"));
    }
    @Test public void currentPriceDoesNotDependOnReferencePrice() throws Exception {
        JSONObject raw=offer("Steam","INR");raw.remove("regular");
        JSONObject price=MobileApi.offer(raw);
        assertEquals(0,price.getLong("paise"));assertFalse(price.has("regular"));assertFalse(price.has("cut"));
        raw.put("regular",new JSONObject().put("currency","USD").put("amountInt",2999));
        assertFalse(MobileApi.offer(raw).has("regular"));
        assertFalse(MobileApi.offer(offer("Steam","USD")).has("paise"));
    }
    @Test public void searchKeepsExactUnpricedEditionAndExcludesConsoleOnly() throws Exception {
        JSONArray hits=new JSONArray();
        for(String title:new String[]{"Game","Game - PS5","Game (Xbox Series X/S)","Game Enhanced","Game Collection"}){
            JSONObject match=game().put("id",title).put("title",title);
            if(title.equals("Game Enhanced"))match.put("offers",new JSONArray().put(MobileApi.offer(offer("Steam","INR"))));
            hits.put(match);
        }
        List<JSONObject> rows=Market.rows(new JSONObject().put("results",hits),"search",Market.ALL,"","Default");
        assertEquals(3,rows.size());assertEquals("Game Enhanced",rows.get(0).getString("title"));
        assertNull(Market.best(rows.get(1),Market.ALL));
    }
    @Test public void lowRequiresStoreEvidenceAndResolvesWhenHistoryArrives() throws Exception {
        JSONObject record=new JSONObject("{\"shop\":{\"id\":20,\"name\":\"GameBillet\"},\"price\":{\"amountInt\":106352,\"currency\":\"INR\"},\"timestamp\":\"2025-07-25T18:45:31+05:30\"}");
        PriceRecords.Low global=new PriceRecords(game(),record,null,null).period(0);
        assertEquals(106352,global.amount);
        assertEquals("GameBillet",global.store);
        assertEquals(record.getString("timestamp"),global.time);
        java.time.Instant now=java.time.Instant.now();
        JSONObject shop=new JSONObject().put("id",61).put("name","Steam");
        JSONObject historical=new JSONObject().put("amountInt",25000).put("currency","INR");
        JSONObject period=new JSONObject().put("amountInt",39000).put("currency","INR");
        JSONObject game=game().put("periods",new JSONObject().put("all",historical).put("y1",period).put("m3",period));
        JSONObject low=new JSONObject().put("shop",shop).put("price",historical).put("timestamp",now.minusSeconds(400L*86400).toString());
        JSONObject event=new JSONObject().put("shop",shop).put("deal",new JSONObject().put("price",period)).put("timestamp",now.minusSeconds(120L*86400).toString());
        PriceRecords records=new PriceRecords(game,low,null,new JSONArray().put(event));
        assertEquals(25000,records.period(0).amount);assertEquals("Steam",records.period(1).store);
        assertEquals(39000,records.period(2).amount);assertEquals(event.getString("timestamp"),records.period(2).time);
        JSONObject withdrawn=new JSONObject().put("shop",shop).put("deal",JSONObject.NULL)
                .put("timestamp",now.minusSeconds(100L*86400).toString());
        PriceRecords ended=new PriceRecords(game,low,null,new JSONArray().put(withdrawn).put(event));
        assertNull(ended.period(2));
        withdrawn.put("timestamp",now.minusSeconds(80L*86400).toString());
        PriceRecords overlapping=new PriceRecords(game,low,null,new JSONArray().put(withdrawn).put(event));
        assertEquals("Steam",overlapping.period(2).store);
        assertEquals(event.getString("timestamp"),overlapping.period(2).time);
        event.put("shop",new JSONObject().put("id",999).put("name","FX store"));
        assertEquals("FX store",new PriceRecords(game,low,null,new JSONArray().put(event)).period(1).store);
        period.put("currency","USD");
        assertNull(new PriceRecords(game,low,null,new JSONArray().put(event)).period(2));
    }
    @Test public void onlineSearchConfirmsDelistedPcIdsAndCachesLookup() throws Exception {
        Memory memory=new Memory();memory.put("personalKey","private");List<String> calls=new ArrayList<>();
        MobileApi api=new MobileApi(memory,"client",(url,method,header,key,format,body)->{
            calls.add(url);
            if(url.contains("/search/"))return new JSONArray().put(game().put("id","old-pc"))
                    .put(game().put("id","unknown")).put(game().put("id","new-pc").put("title","Enhanced"));
            if(url.contains("/prices/"))return new JSONArray().put(new JSONObject().put("id","new-pc").put("deals",new JSONArray().put(offer("Steam","INR"))));
            if(url.contains("/lookup/shop/61/"))return new JSONObject().put("old-pc",new JSONArray().put("app/111"));
            assertEquals(1,new JSONArray(body).length());assertEquals("unknown",new JSONArray(body).getString(0));
            return new JSONObject();
        });
        JSONArray hits=api.search("game");assertEquals(2,hits.length());
        assertEquals("old-pc",hits.getJSONObject(0).getString("id"));assertNull(Market.best(hits.getJSONObject(0),Market.ALL));
        assertEquals("new-pc",hits.getJSONObject(1).getString("id"));
        int count=calls.size();api.search("game");assertEquals(count,calls.size());
    }
    @Test public void localSuggestionsRankPrefixesTokensAndInitials() throws Exception {
        JSONArray games=new JSONArray();
        for(String title:new String[]{"Grand Theft Auto V","Red Dead Redemption","God of War Ragnarök","Red Dead Redemption II"})
            games.put(new JSONObject().put("id",title).put("title",title));
        TitleIndex index=new TitleIndex(new JSONObject().put("wishlist",games));
        assertEquals("Grand Theft Auto V",index.suggestions("GTA V").get(0).getString("title"));
        assertEquals("God of War Ragnarök",index.suggestions("ragnarok").get(0).getString("title"));
        assertEquals(2,index.suggestions("red redemp").size());
        assertEquals("Red Dead Redemption",index.suggestions("red dead redemption").get(0).getString("title"));
        assertTrue(index.suggestions("no-match").isEmpty());
    }
    @Test public void repeatedTermsReuseCacheAndCredentialBudgetStopsCalls() throws Exception {
        Memory store=new Memory();store.put("personalKey","device");List<String> requested=new ArrayList<>();
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{requested.add(url);return new JSONArray();});
        api.search("portal");api.search("hades");api.search("PORTAL");
        assertEquals(2,requested.size());
        JSONArray used=new JSONArray();for(int i=0;i<100;i++)used.put(System.currentTimeMillis()/1000);
        store.write("quota",new JSONObject().put("keyCalls",used).toString());
        assertEquals(429,assertThrows(MobileApi.Failure.class,()->api.search("fallout")).status);
        assertEquals(2,requested.size());api.search("portal");assertEquals(2,requested.size());
    }
    @Test public void oauthScopePreservedWhenTokenResponseReturnsEmptyOrBlankOrArrayScope() throws Exception {
        Memory store=new Memory();
        String[] serverScope={""};
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.endsWith("/oauth/token/")){
                Object sc=serverScope[0].equals("ARRAY")?new JSONArray(Arrays.asList("user_info","wait_write","coll_write")):serverScope[0];
                return new JSONObject().put("token_type","Bearer").put("access_token","tok")
                    .put("refresh_token","rt").put("expires_in",3600).put("scope",sc);
            }
            return new JSONObject();
        });
        api.login("code","verifier",MobileApi.SCOPE);
        assertTrue(api.permits("coll_write"));
        assertTrue(api.permits("ignored_write"));
        assertTrue(api.permits("wait_write"));
        // Force refresh with whitespace-only scope in response
        JSONObject saved=new JSONObject(store.read("oauth")).put("expires",0);
        store.write("oauth",saved.toString());
        serverScope[0]="   ";
        api.changeList("library",ID,true);
        assertTrue(api.permits("coll_write"));
        assertEquals(MobileApi.SCOPE,new JSONObject(store.read("oauth")).getString("scope"));
        // Array scope should also parse cleanly
        store.write("oauth",new JSONObject(store.read("oauth")).put("expires",0).toString());
        serverScope[0]="ARRAY";
        api.changeWaitlist(ID,true);
        assertTrue(api.permits("coll_write"));
        assertFalse(api.permits("ignored_write"));
        // Even if stored scope was wiped empty externally, permits() falls back to OLD_SCOPE
        store.write("oauth",new JSONObject(store.read("oauth")).put("scope","").toString());
        assertTrue(api.permits("wait_write"));
        assertFalse(api.permits("coll_write"));
        assertEquals(MobileApi.OLD_SCOPE+" notes_read notes_write",api.requestedScopes("notes_read notes_write"));
    }
    @Test public void oauthNonPositiveExpiresInDoesNotCauseRefreshStorm() throws Exception {
        Memory store=new Memory();
        int[] tokenCalls={0};
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.endsWith("/oauth/token/")){
                tokenCalls[0]++;
                return new JSONObject().put("token_type","Bearer").put("access_token","tok-"+tokenCalls[0])
                    .put("refresh_token","rt").put("expires_in",0);
            }
            return new JSONObject().put("list",new JSONArray().put(game().put("deal",offer("Steam","INR"))));
        });
        api.login("code","verifier");
        api.resolveRegion("IN");
        api.resolveRegion("IN");
        assertEquals(1,tokenCalls[0]);
        assertTrue(new JSONObject(store.read("oauth")).getLong("expires_in")>0);
    }
    @Test public void sameAccountReauthKeepsRefreshTokenAndEmptyPreviousDoesNotConflict() throws Exception {
        java.util.function.Function<String,String> jwt=id->"e30."+Base64.getUrlEncoder().withoutPadding()
            .encodeToString(("{\"sub\":\""+id+"\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8))+".sig";
        Memory store=new Memory();
        store.write("oauth",new JSONObject().put("access_token","").put("scope","").toString());
        boolean[] includeRefresh={true};
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            JSONObject resp=new JSONObject().put("token_type","Bearer").put("access_token",jwt.apply("u1"))
                .put("expires_in",3600);
            if(includeRefresh[0])resp.put("refresh_token","keep-me");
            return resp;
        });
        api.login("c1","v1",MobileApi.OLD_SCOPE);
        includeRefresh[0]=false;
        api.login("c2","v2",MobileApi.SCOPE);
        JSONObject saved=new JSONObject(store.read("oauth"));
        assertEquals("keep-me",saved.getString("refresh_token"));
        assertTrue(api.permits("coll_write"));
    }
    @Test public void oauthTokenErrorMapsTransientFailuresWithoutForcingReauth() {
        assertEquals(503,MobileApi.tokenError(400,null,"{\"error\":\"temporarily_unavailable\"}").status);
        assertEquals(503,MobileApi.tokenError(400,null,"{\"error\":\"server_error\"}").status);
        MobileApi.Failure slow=MobileApi.tokenError(400," 45 ","{\"error\":\"slow_down\"}");
        assertEquals(429,slow.status);
        assertEquals(45,slow.retry);
        assertEquals(401,MobileApi.tokenError(400,null,"{\"error\":\"invalid_grant\"}").status);
        assertEquals(401,MobileApi.tokenError(400,null,"not-json").status);
        assertEquals(65,MobileApi.retry(" 65 "));
    }
    @Test public void emptyClientIdAndProactiveSkewWindowWorkCleanly() throws Exception {
        Memory store=new Memory();
        MobileApi missing=new MobileApi(store,"  ",(url,m,h,k,f,b)->{fail("Must not hit network");return null;});
        assertEquals(400,assertThrows(MobileApi.Failure.class,()->missing.login("c","v")).status);

        long now=System.currentTimeMillis()/1000;
        int[] refreshes={0};
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.endsWith("/oauth/token/")){
                refreshes[0]++;
                return new JSONObject().put("token_type","Bearer").put("access_token","fresh")
                    .put("refresh_token","rt").put("expires_in",3600);
            }
            return new JSONObject().put("list",new JSONArray().put(game().put("deal",offer("Steam","INR"))));
        });
        // Token within 60s skew window for a 3600s token should proactively refresh
        store.write("oauth",new JSONObject().put("access_token","dying").put("refresh_token","rt")
            .put("expires_in",3600).put("expires",now+30).toString());
        api.resolveRegion("IN");
        assertEquals(1,refreshes[0]);
        // Very short-lived token (30s TTL with 25s left) should NOT spuriously refresh
        store.write("oauth",new JSONObject().put("access_token","short").put("refresh_token","rt")
            .put("expires_in",30).put("expires",now+25).toString());
        api.resolveRegion("IN");
        assertEquals(1,refreshes[0]);
    }
    @Test public void quotesReadOnceAndGameCatalogRecoversFromCorruptCache() throws Exception {
        int[] reads={0};
        Memory store=new Memory(){
            @Override public String read(String name){if("quotes".equals(name))reads[0]++;return super.read(name);}
        };
        store.write("personalKey","key");
        store.write("guide-"+ID+"-about","{not-json");
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.contains("/info/"))return new JSONObject().put("releaseDate","2025-01-01");
            return new JSONArray().put(new JSONObject().put("id",ID).put("deals",new JSONArray().put(offer("Steam","INR"))));
        });
        api.detailPrices(game());
        assertEquals(2,reads[0]); // 1 initial check + 1 write-merge inside QUOTES_LOCK
        JSONObject about=new GameCatalog(api,store).load(game(),"about");
        assertEquals("2025-01-01",about.getJSONObject("data").getString("releaseDate"));
    }
    @Test public void discoveryCacheReusedAfterListToggleAndRemovePrunesListPriceCache() throws Exception {
        Memory store=new Memory();
        long future=System.currentTimeMillis()/1000+3600;
        store.write("oauth",new JSONObject().put("access_token","tok").put("expires",future).put("scope",MobileApi.SCOPE).toString());
        List<String> calls=new ArrayList<>();
        String secondId="018d937f-012f-73b8-ab2c-898516969e6b";
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            calls.add(m+" "+url);
            if(url.endsWith("/user/info/v2"))return new JSONObject().put("username","Owner");
            if(url.endsWith("/waitlist/games/v1"))return m.equals("GET")?new JSONArray().put(game()):new JSONObject();
            if(url.endsWith("/collection/games/v1"))return m.equals("GET")
                    ?new JSONArray().put(game()).put(game().put("id",secondId)):new JSONObject();
            if(url.endsWith("/ignored/games/v1"))return new JSONArray();
            if(url.endsWith("/deals/v2"))return new JSONObject().put("list",new JSONArray()).put("hasMore",false);
            return new JSONObject();
        });
        api.dashboard();
        // 1 user/info + 3 lists + 5 discovery + 4 waitlist shop queries = 13
        assertEquals(13,calls.size());
        // Pre-seed completed collectionPrices cache for both games
        String gen=api.generation();
        long now=System.currentTimeMillis()/1000;
        store.write("collectionPrices",new JSONObject().put("generation",gen)
                .put("ids",ID+","+secondId).put("started",now).put("completed",now)
                .put("offers",new JSONObject().put(ID,new JSONArray()).put(secondId,new JSONArray()))
                .put("pages",new JSONObject().put("0",-1)).toString());
        calls.clear();
        api.changeList("library",ID,false);
        assertFalse(store.containsKey("lists"));
        // Removing 1 game prunes collectionPrices instead of deleting it
        JSONObject colCache=new JSONObject(store.read("collectionPrices"));
        assertEquals(secondId,colCache.getString("ids"));
        assertFalse(colCache.getJSONObject("offers").has(ID));
        assertTrue(colCache.getJSONObject("offers").has(secondId));
        calls.clear();
        // Next dashboard reuses discoveryCache + profile + completed waitPrices: only 3 list GETs (no user/info, no 5 discovery feeds, no 4 waitlist shop queries!)
        api.dashboard();
        assertEquals(3,calls.size());
        for(String call:calls){
            assertFalse(call.contains("/user/info/v2"));
            assertFalse(call.contains("/deals/v2"));
        }
    }
    @Test public void parallelPcLookupQueriesSteamFirstAndCachesMappings() throws Exception {
        Memory store=new Memory();
        store.write("personalKey","key");
        List<String> lookups=new ArrayList<>();
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.contains("/lookup/shop/"))lookups.add(url);
            if(url.contains("/lookup/shop/61/"))return new JSONObject().put(ID,new JSONArray().put("app/220"));
            return new JSONObject();
        });
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            JSONArray games=new JSONArray().put(game());
            JSONArray first=api.filterPcSearchParallel("portal",games,pool);
            assertEquals(1,first.length());
            // Steam resolved 100% of candidates -> GOG (35) & Epic (16) skipped!
            assertEquals(1,lookups.size());
            assertTrue(lookups.get(0).contains("/lookup/shop/61/"));
            // Second search for same UUID hits pcMappings cache -> 0 lookup calls!
            JSONArray second=api.filterPcSearchParallel("portal 2",games,pool);
            assertEquals(1,second.length());
            assertEquals(1,lookups.size());
        } finally {
            pool.shutdownNow();
        }
    }
    @Test public void monitoredPricesReusesFreshCachedWishlist() throws Exception {
        Memory store=new Memory();
        long now=System.currentTimeMillis()/1000;
        store.write("oauth",new JSONObject().put("access_token","tok").put("expires",now+3600).toString());
        store.write("personalKey","key");
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            if(url.endsWith("/waitlist/games/v1"))fail("Should reuse fresh cached wishlist");
            return new JSONArray().put(new JSONObject().put("id",ID).put("deals",new JSONArray().put(offer("Steam","INR"))));
        });
        store.write("lists",new JSONObject().put("generation",api.generation()).put("saved",now)
                .put("wishlist",new JSONArray().put(game())).toString());
        PriceAlerts alerts=new PriceAlerts(store);
        alerts.configureUniversal(new JSONArray().put(game()),PriceAlerts.LOW,new JSONArray("[61]"));
        JSONObject result=api.monitoredPrices(alerts);
        assertEquals(1,result.getJSONArray(ID).length());
    }
    @Test public void gameCatalogSlicesCachedHistoryAllForYearAndQuarter() throws Exception {
        Memory store=new Memory();
        store.write("personalKey","key");
        int[] calls={0};
        java.time.Instant now=java.time.Instant.now();
        JSONArray history=new JSONArray()
                .put(new JSONObject().put("timestamp",now.minus(10,java.time.temporal.ChronoUnit.DAYS).toString()))
                .put(new JSONObject().put("timestamp",now.minus(200,java.time.temporal.ChronoUnit.DAYS).toString()))
                .put(new JSONObject().put("timestamp",now.minus(500,java.time.temporal.ChronoUnit.DAYS).toString()));
        MobileApi api=new MobileApi(store,"client",(url,m,h,k,f,b)->{
            calls[0]++;
            return history;
        });
        GameCatalog catalog=new GameCatalog(api,store);
        assertEquals(3,catalog.load(game(),"historyAll").getJSONArray("data").length());
        assertEquals(1,calls[0]);
        assertEquals(2,catalog.load(game(),"historyYear").getJSONArray("data").length());
        assertEquals(1,catalog.load(game(),"history").getJSONArray("data").length());
        assertEquals(1,calls[0]);
    }
}
