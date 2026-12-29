package in.rupeeraid.mobile;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Cached, on-demand reads for a single game. All monetary endpoints are scoped to the selected country. */
final class GameCatalog {
    private static final Map<String, Object> IN_FLIGHT_LOCKS = new HashMap<>();
    private static final Map<String, Integer> IN_FLIGHT_COUNTS = new HashMap<>();
    private final MobileApi api;
    private final MobileApi.Storage storage;
    GameCatalog(MobileApi api,MobileApi.Storage storage){this.api=api;this.storage=storage;}

    static String seriesQuery(String title){
        String base=title.split("[:：]",2)[0].replaceFirst("(?i)\\s+(?:[0-9]+|II|III|IV|VI|VII|VIII|IX)$","").trim();
        return base.isEmpty()?title:base;
    }
    static String words(String title){
        return title.toLowerCase(java.util.Locale.ROOT).replace('®',' ').replace('™',' ')
                .replaceAll("[^\\p{L}\\p{N}]+"," ").trim();
    }
    private JSONObject readCached(String file){
        String cached=storage.read(file);
        try{return cached.isEmpty()?new JSONObject():new JSONObject(cached);}
        catch(Exception corrupt){return new JSONObject();}
    }
    private static JSONArray filterSince(JSONArray rows, long cutoffMillis){
        JSONArray filtered=new JSONArray();
        for(JSONObject row:Market.objects(rows)){
            String ts=Market.text(row,"timestamp");
            if(ts.isEmpty())continue;
            try{
                if(java.time.Instant.parse(ts).toEpochMilli()>=cutoffMillis)filtered.put(row);
            }catch(Exception ignored){}
        }
        return filtered;
    }
    private JSONObject reuseHistorySuperset(String id, String section, String generation, long now) throws Exception {
        String[] candidates;
        int days;
        if("history".equals(section)){candidates=new String[]{"historyAll","historyYear"};days=90;}
        else if("historyYear".equals(section)){candidates=new String[]{"historyAll"};days=365;}
        else return null;
        long cutoffMillis=java.time.Instant.now().minus(days,java.time.temporal.ChronoUnit.DAYS).toEpochMilli();
        for(String source:candidates){
            JSONObject parent=readCached("guide-"+id+"-"+source);
            if(parent.has("data") && MobileApi.fresh(parent.optLong("saved"),now)
                    && generation.equals(parent.optString("generation"))){
                JSONArray rows=parent.optJSONArray("data");
                if(rows!=null){
                    return new JSONObject().put("data",filterSince(rows,cutoffMillis))
                            .put("generation",generation).put("saved",parent.optLong("saved"));
                }
            }
        }
        return null;
    }
    private static Object acquireLock(String key){
        synchronized(IN_FLIGHT_LOCKS){
            Object lock=IN_FLIGHT_LOCKS.computeIfAbsent(key,k->new Object());
            IN_FLIGHT_COUNTS.put(key,IN_FLIGHT_COUNTS.getOrDefault(key,0)+1);
            return lock;
        }
    }
    private static void releaseLock(String key){
        synchronized(IN_FLIGHT_LOCKS){
            int left=IN_FLIGHT_COUNTS.getOrDefault(key,1)-1;
            if(left<=0){IN_FLIGHT_COUNTS.remove(key);IN_FLIGHT_LOCKS.remove(key);}
            else IN_FLIGHT_COUNTS.put(key,left);
        }
    }
    JSONObject load(JSONObject game,String section) throws Exception {
        String id=UUID.fromString(game.getString("id")).toString();
        String file="guide-"+id+"-"+section;
        String lockKey=api.generation()+"|"+file;
        Object lock=acquireLock(lockKey);
        try {
            synchronized(lock) {
                JSONObject prior=readCached(file);
                long now=System.currentTimeMillis()/1000;
                String generation=api.generation();
                if(prior.has("data") && MobileApi.fresh(prior.optLong("saved"),now)
                        && generation.equals(prior.optString("generation")))return prior;
                JSONObject superset=reuseHistorySuperset(id,section,generation,now);
                if(superset!=null)return superset;
                try{
                    Object content=fetch(id,game,section);
                    JSONObject result=new JSONObject().put("data",content).put("generation",generation).put("saved",System.currentTimeMillis()/1000);
                    storage.write(file,result.toString());return result;
                }catch(Exception ex){
                    String message=ex instanceof MobileApi.Failure?ex.getMessage():"Couldn’t reach IsThereAnyDeal. Try again when you’re online.";
                    return prior.put("message",message).put("needsKey",ex instanceof MobileApi.Failure && ((MobileApi.Failure)ex).status==428);
                }
            }
        } finally {
            releaseLock(lockKey);
        }
    }
    private Object fetch(String id,JSONObject game,String section) throws Exception {
        String title=game.getString("title");
        String gid="?id="+id,body=new JSONArray().put(id).toString();
        switch(section){
            case "editorial":return PublicGameDetails.editorial(id,Market.text(game,"slug"));
            case "relations":{
                JSONArray items=PublicGameDetails.relations(id,Market.text(game,"slug"));
                if(items.length()>0 && api.hasCatalogAccess()){
                    try{return api.priceCatalog(items);}
                    catch(java.io.IOException unavailable){/* The catalog rows also work without prices. */}
                }
                return items;
            }
            case "memberships":return memberships(game.optInt("appid"));
            case "about":return api.gameData("/games/info/v2"+gid,"GET",null);
            case "stats":return api.gameData("/stats/waitlist/v1"+gid+"&country="+PricingRegion.current.country,"GET",null);
            case "lows":return matching((JSONArray)api.gameData("/games/storelow/v2?country="+PricingRegion.current.country,"POST",body),id,"lows");
            case "record":{
                for(JSONObject row:Market.objects((JSONArray)api.gameData("/games/historylow/v1?country="+PricingRegion.current.country,"POST",body)))
                    if(id.equals(Market.text(row,"id")) && row.optJSONObject("low")!=null)return row.getJSONObject("low");
                return new JSONObject();
            }
            case "history":return api.gameData("/games/history/v2"+gid+"&country="+PricingRegion.current.country,"GET",null);
            case "historyYear":case "historyAll":{
                String since=section.equals("historyAll")?"1970-01-01T00:00:00Z":java.time.Instant.now()
                        .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).minus(365,java.time.temporal.ChronoUnit.DAYS).toString();
                return api.gameData("/games/history/v2"+gid+"&country="+PricingRegion.current.country+"&since="+MobileApi.encode(since),"GET",null);
            }
            case "bundles":return api.gameData("/games/bundles/v2"+gid+"&country="+PricingRegion.current.country+"&expired=true","GET",null);
            case "giveaways":return api.gameData("/games/giveaways/v1"+gid+"&expired=true","GET",null);
            case "subscriptions":return matching((JSONArray)api.gameData("/games/subs/v1?country="+PricingRegion.current.country,"POST",body),id,"subs");
            case "packs":case "series":{
                boolean packs=section.equals("packs");
                String term=packs?title:seriesQuery(title);
                String needle=" "+words(term)+" ";
                JSONArray results=(JSONArray)api.gameData("/games/search/v1?results=100&title="+MobileApi.encode(term),"GET",null);
                JSONArray filtered=new JSONArray();
                for(JSONObject item:Market.objects(results)){
                    String type=Market.text(item,"type");
                    if(id.equals(Market.text(item,"id")) || !Market.pcEdition(item))continue;
                    if(!(" "+words(Market.text(item,"title"))+" ").contains(needle))continue;
                    if(packs?(type.equals("dlc") || type.equals("package")):type.equals("game"))filtered.put(item);
                }
                if(packs && filtered.length()>0){
                    try{return api.priceCatalog(filtered);}
                    catch(java.io.IOException unavailable){/* Keep matching titles if their quotes are temporarily unavailable. */}
                }
                return filtered;
            }
            default:throw new IllegalArgumentException("Unknown game section");
        }
    }
    private JSONArray memberships(int appid) throws Exception {
        JSONArray rows=PublicGameDetails.packages(appid,PricingRegion.current.country);
        if(rows.length()==0)return rows;
        JSONArray paths=new JSONArray(),mapped=new JSONArray();
        for(JSONObject row:Market.objects(rows))paths.put(row.getString("steamPath"));
        try{
            JSONObject ids=(JSONObject)api.gameData("/lookup/id/shop/61/v1","POST",paths.toString());
            for(JSONObject row:Market.objects(rows)){
                String gid=Market.text(ids,row.getString("steamPath"));
                if(!gid.isEmpty()){row.put("id",gid);mapped.put(row);}
            }
            if(mapped.length()>0){
                java.util.Map<String,JSONObject> quoted=new java.util.HashMap<>();
                for(JSONObject row:Market.objects(api.priceCatalog(mapped)))
                    quoted.put(row.getString("id"),row);
                for(JSONObject row:Market.objects(mapped)){
                    JSONObject quote=quoted.get(row.getString("id"));
                    if(quote!=null)row.put("offers",quote.optJSONArray("offers"));
                }
            }
        }catch(java.io.IOException unavailable){/* Steam membership and links remain usable offline from cache. */}
        return rows;
    }

    private static JSONArray matching(JSONArray rows,String id,String field){
        for(JSONObject row:Market.objects(rows))if(id.equals(Market.text(row,"id")) && row.optJSONArray(field)!=null)return row.optJSONArray(field);
        return new JSONArray();
    }
}
