package in.rupeeraid.mobile;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Supplemental fields published on the public game pages. No account credentials travel with these requests. */
final class PublicGameDetails {
    private static final Pattern PAGE = Pattern.compile("(?m)^\\s*var page\\s*=\\s*(\\[.*\\]);\\s*$");
    private static final Pattern CONTEXT = Pattern.compile("(?m)^\\s*var g\\s*=\\s*(\\{.*\\});\\s*$");
    private static final Pattern PURCHASE = Pattern.compile("(?is)<h2\\b[^>]*\\bid=\"(bundle_purchase_label_|game_area_purchase_section_add_to_cart_title_)(\\d+)\"[^>]*>\\s*Buy\\s+([^<]+)");
    private static final long INFO_TTL_MS = 5 * 60_000L;
    private static final class CachedInfo {
        final long savedAt;
        final JSONObject editorial;
        final CookieManager guest;
        final String token;
        CachedInfo(long savedAt,JSONObject editorial,CookieManager guest,String token){
            this.savedAt=savedAt;this.editorial=editorial;this.guest=guest;this.token=token;
        }
    }
    private static final Map<String,CachedInfo> INFO_CACHE = new LinkedHashMap<String,CachedInfo>(8,0.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,CachedInfo> eldest){return size()>8;}
    };

    private static CachedInfo getCachedInfo(String key){
        synchronized(INFO_CACHE){
            CachedInfo entry=INFO_CACHE.get(key);
            if(entry==null)return null;
            if(System.currentTimeMillis()-entry.savedAt>=INFO_TTL_MS){INFO_CACHE.remove(key);return null;}
            return entry;
        }
    }
    private static CachedInfo fetchInfo(String id,String slug) throws Exception {
        String key=id+"|"+slug;
        CachedInfo hit=getCachedInfo(key);
        if(hit!=null)return hit;
        CookieManager guest=new CookieManager(null,CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        String html=read(URI.create("https://isthereanydeal.com/game/"+slug+"/info/"),guest,null,null);
        JSONObject editorial=null;
        try{editorial=parseEditorial(id,html);}catch(Exception ignored){}
        String token=null;
        try{
            Matcher context=CONTEXT.matcher(html);
            if(context.find())token=new JSONObject(context.group(1)).getJSONObject("user").getString("token");
        }catch(Exception ignored){}
        CachedInfo info=new CachedInfo(System.currentTimeMillis(),editorial,guest,token);
        if(editorial!=null || token!=null){
            synchronized(INFO_CACHE){INFO_CACHE.put(key,info);}
        }
        return info;
    }

    static JSONObject editorial(String id,String slug) throws Exception {
        if(!slug.matches("[a-z0-9][a-z0-9-]*"))throw new IOException("Missing game slug");
        CachedInfo info=fetchInfo(id,slug);
        if(info.editorial!=null)return new JSONObject(info.editorial.toString());
        return parseEditorial(id,read("https://isthereanydeal.com/game/"+slug+"/info/"));
    }

    static JSONObject parseEditorial(String id,String html) throws Exception {
        Matcher match=PAGE.matcher(html);
        if(!match.find())throw new IOException("Game metadata unavailable");
        JSONObject page=new JSONArray(match.group(1)).getJSONObject(1);
        if(!id.equals(page.getJSONObject("game").getString("id")))throw new IOException("Game mismatch");
        JSONObject detail=page.getJSONObject("detail");
        return new JSONObject().put("summary",detail.optJSONObject("summary")).put("hltb",detail.optJSONObject("hltb"));
    }

    static JSONArray relations(String id,String slug) throws Exception {
        if(!slug.matches("[a-z0-9][a-z0-9-]*"))throw new IOException("Missing game slug");
        CachedInfo info=fetchInfo(id,slug);
        if(info.editorial==null || info.token==null)throw new IOException("Game context unavailable");
        String response=read(URI.create("https://isthereanydeal.com/api/game/info/"),info.guest,info.token,new JSONObject().put("gid",id).toString());
        return relatedGames(new JSONObject(response).getJSONObject("games"));
    }

    static JSONArray relatedGames(JSONObject games) throws Exception {
        JSONArray rows=new JSONArray();
        for(String field:new String[]{"packages","dlcs"}){
            if(!games.has(field))throw new IOException("Missing game relationships");
            if(games.isNull(field))continue;
            appendRelated(rows,games.getJSONArray(field),field.equals("packages")?"package":"dlc");
        }
        if(games.has("packageContents") && !games.isNull("packageContents"))
            appendRelated(rows,games.getJSONArray("packageContents"),"included");
        return rows;
    }

    private static void appendRelated(JSONArray target,JSONArray items,String type) throws Exception {
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);
            target.put(new JSONObject().put("id",UUID.fromString(item.getString("id")).toString())
                    .put("title",item.getString("title")).put("slug",item.opt("slug")).put("assets",item.optJSONObject("assets"))
                    .put("type",type));
        }
    }

    static JSONArray packages(int appid,String country) throws Exception {
        if(appid<=0 || !country.matches("[A-Z]{2}"))throw new IOException("Missing Steam app or region");
        return parsePackages(appid,read("https://store.steampowered.com/app/"+appid+"/?cc="+country+"&l=english"));
    }

    static JSONArray parsePackages(int appid,String html) throws Exception {
        if(!html.contains("game_area_purchase") && !html.contains("bundle_purchase_label_"))
            throw new IOException("Steam purchase options unavailable");
        JSONArray rows=new JSONArray();
        Set<String> seen=new HashSet<>();
        Matcher item=PURCHASE.matcher(html);
        while(item.find()){
            String number=item.group(2);
            boolean bundle=item.group(1).startsWith("bundle");
            // Ordinary Steam subs can represent just the base game. Require an explicit contents list.
            if(!bundle && !html.contains("id=\"package-item-"+number+"-"+appid+"\""))continue;
            String path=(bundle?"bundle/":"sub/")+number;
            if(seen.add(path))rows.put(new JSONObject().put("steamPath",path).put("type","package")
                    .put("title",decode(item.group(3).trim())));
        }
        return rows;
    }

    private static String decode(String text){
        return text.replace("&quot;","\"").replace("&#039;","'").replace("&#39;","'").replace("&apos;","'")
                .replace("&lt;","<").replace("&gt;",">").replace("&amp;","&");
    }

    private static String read(String address) throws IOException {
        return read(URI.create(address),null,null,null);
    }
    private static String read(URI uri,CookieManager guest,String token,String body) throws IOException {
        HttpURLConnection conn=(HttpURLConnection)uri.toURL().openConnection();
        conn.setRequestProperty("User-Agent","Mozilla/5.0 (compatible; RupeeRaid Android)");
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(6500);conn.setReadTimeout(9000);
        try{
            if(body!=null){
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Accept","application/json");
                conn.setRequestProperty("Content-Type","application/json");
                conn.setRequestProperty("ITAD-SessionToken",token);
                for(Map.Entry<String,List<String>> header:guest.get(uri,Collections.emptyMap()).entrySet())
                    if(!header.getValue().isEmpty())conn.setRequestProperty(header.getKey(),String.join("; ",header.getValue()));
                conn.setDoOutput(true);
                try(OutputStream out=conn.getOutputStream()){out.write(body.getBytes(StandardCharsets.UTF_8));}
            }
            if(conn.getResponseCode()!=200)throw new IOException("Game page unavailable");
            if(guest!=null)guest.put(uri,conn.getHeaderFields());
            try(InputStream stream=conn.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buf=new byte[8192];int n;
                while((n=stream.read(buf))!=-1){
                    if(bytes.size()+n>3*1024*1024)throw new IOException("Page too large");
                    bytes.write(buf,0,n);
                }
                return bytes.toString(StandardCharsets.UTF_8.name());
            }
        }finally{conn.disconnect();}
    }
}
