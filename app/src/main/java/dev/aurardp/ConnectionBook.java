package dev.aurardp;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/** Only connection options and display names. Credentials stay in PasswordStore. */
final class ConnectionBook {
    record Pc(String name,String host,int port) {
        String key() { return host.toLowerCase(Locale.ROOT)+":"+port; }
        @Override public String toString() {
            String endpoint=(host.contains(":") ? "["+host+"]" : host)+(port==3389 ? "" : ":"+port);
            return name.isEmpty() || name.equalsIgnoreCase(host) ? endpoint : name+"  ·  "+endpoint;
        }
    }
    record Profile(String host,int port,String user,boolean microsoft,boolean jis,boolean audio,
                   boolean automatic,int size,int scale,int video,int network,int depth,int effects,boolean cache,
                   boolean gpuStream) {
        Profile { gpuStream=depth==32 && gpuStream; }
        private JSONObject json() throws JSONException {
            return new JSONObject().put("host",host).put("port",port).put("user",user)
                    .put("ms",microsoft).put("jis",jis).put("audio",audio).put("auto",automatic)
                    .put("size",size).put("scale",scale).put("video",video).put("network",network)
                    .put("depth",depth).put("effects",effects).put("cache",cache).put("gpuStream",gpuStream);
        }
        private static Profile read(JSONObject j) throws JSONException {
            return new Profile(j.getString("host"),j.getInt("port"),j.getString("user"),
                    j.getBoolean("ms"),j.getBoolean("jis"),j.getBoolean("audio"),j.getBoolean("auto"),
                    j.getInt("size"),j.getInt("scale"),j.getInt("video"),j.getInt("network"),
                    j.getInt("depth"),j.getInt("effects"),j.optBoolean("cache",false),j.optBoolean("gpuStream",false));
        }
    }
    private final SharedPreferences store;
    ConnectionBook(SharedPreferences store) { this.store=store; }

    TreeMap<String,Profile> profiles() {
        TreeMap<String,Profile> entries=new TreeMap<>();
        store.getAll().forEach((key,value)->{
            if (!key.startsWith("pc/") || !(value instanceof String json)) return;
            try { entries.put(key.substring(3),Profile.read(new JSONObject(json))); }
            catch (JSONException ignored) { /* skip only the damaged entry */ }
        });
        return entries;
    }
    void save(String name,Profile profile) {
        try { store.edit().putString("pc/"+name,profile.json().toString()).apply(); }
        catch (JSONException invalid) { throw new IllegalArgumentException(invalid); }
    }
    void delete(String name) { store.edit().remove("pc/"+name).apply(); }
    void clearRecent() { store.edit().remove("recent").apply(); }

    private List<Pc> recent() {
        List<Pc> list=new ArrayList<>();
        try {
            JSONArray a=new JSONArray(store.getString("recent","[]"));
            for (int i=0;i<a.length();i++) {
                JSONObject j=a.getJSONObject(i);
                list.add(new Pc(j.getString("name"),j.getString("host"),j.getInt("port")));
            }
        } catch (JSONException ignored) { /* keep the readable entries */ }
        return list;
    }
    void connected(Pc current) {
        List<Pc> list=recent();
        list.removeIf(p->p.key().equals(current.key()));
        list.add(0,current);
        JSONArray a=new JSONArray();
        try {
            for (Pc p:list.subList(0,Math.min(list.size(),20)))
                a.put(new JSONObject().put("name",p.name).put("host",p.host).put("port",p.port));
            store.edit().putString("recent",a.toString()).apply();
        } catch (JSONException invalid) { throw new IllegalArgumentException(invalid); }
    }
    List<Pc> suggestions() {
        LinkedHashMap<String,Pc> pcs=new LinkedHashMap<>();
        for (Pc p:recent()) pcs.put(p.key(),p);
        profiles().forEach((name,profile)->{
            Pc p=new Pc(name,profile.host,profile.port);
            pcs.putIfAbsent(p.key(),p);
        });
        return new ArrayList<>(pcs.values());
    }
}
