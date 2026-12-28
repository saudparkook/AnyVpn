package com.tools.myvpnopen.data;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

/** Names of the subscriptions and when they were loaded; their servers are in the {@link ServerStore}. */
public final class Sources {

    public static final class Source {
        public final String address;
        public final String name;
        /** 0 when unknown. */
        public final long updated;

        Source(String address, String name, long updated) {
            this.address = address;
            this.name = name;
            this.updated = updated;
        }
    }

    private static final String LIST = "list";
    private static final int MAX_NAME = 40;

    private final SharedPreferences prefs;

    public Sources(Context context) {
        this(context, "subscriptions");
    }

    Sources(Context context, String prefsName) {
        prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
    }

    /** Also those that were added before subscriptions had names. */
    public List<Source> list(List<Server> servers) {
        List<Source> all = saved();
        for (Server s : servers) {
            if (s.source.isEmpty() || s.isFree() || find(all, s.source) >= 0) continue;
            all.add(new Source(s.source, free(all, nameOf(s.source, "")), 0));
        }
        return all;
    }

    /**
     * Notes that a subscription was loaded.
     *
     * @param before its address until now; the same unless the user changed it
     * @param title  what the server calls it, or empty
     */
    public void loaded(String before, String address, String title, long now) {
        synchronized (Sources.class) {
            List<Source> all = saved();
            int i = find(all, before);
            if (i < 0) all.add(new Source(address, free(all, nameOf(address, title)), now));
            else all.set(i, new Source(address, all.get(i).name, now));
            save(all);
        }
    }

    public void rename(String address, String name) {
        synchronized (Sources.class) {
            List<Source> all = saved();
            int i = find(all, address);
            Source s = new Source(address, shorten(name), i < 0 ? 0 : all.get(i).updated);
            if (i < 0) all.add(s);
            else all.set(i, s);
            save(all);
        }
    }

    public void forget(String address) {
        synchronized (Sources.class) {
            List<Source> all = saved();
            if (all.removeIf(s -> s.address.equals(address))) save(all);
        }
    }

    /** What follows "#" in the address, else the title, else the host. */
    static String nameOf(String address, String title) {
        int hash = address.indexOf('#');
        if (hash >= 0 && hash < address.length() - 1) {
            String name = address.substring(hash + 1);
            try {
                name = URLDecoder.decode(name, "UTF-8");
            } catch (java.io.UnsupportedEncodingException | IllegalArgumentException e) {
                // A stray "%".
            }
            if (!name.trim().isEmpty()) return shorten(name);
        }
        if (!title.trim().isEmpty()) return shorten(title);
        return shorten(address.replaceFirst("(?i)^https://(?:[^/@]*@)?", "").replaceFirst("[/:?#].*", ""));
    }

    private static String shorten(String name) {
        name = name.replaceAll("\\p{Cntrl}+", " ").trim();
        return name.length() <= MAX_NAME ? name : name.substring(0, MAX_NAME).trim() + "…";
    }

    /** Two subscriptions of one host must not look the same. */
    private static String free(List<Source> all, String name) {
        String result = name;
        for (int n = 2; taken(all, result); n++) result = name + " " + n;
        return result;
    }

    private static boolean taken(List<Source> all, String name) {
        for (Source s : all) if (s.name.equals(name)) return true;
        return false;
    }

    private static int find(List<Source> all, String address) {
        for (int i = 0; i < all.size(); i++) if (all.get(i).address.equals(address)) return i;
        return -1;
    }

    private List<Source> saved() {
        List<Source> all = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString(LIST, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                all.add(new Source(o.getString("address"), o.getString("name"), o.optLong("updated")));
            }
        } catch (JSONException e) {
            // The servers still know their addresses.
        }
        return all;
    }

    private void save(List<Source> all) {
        JSONArray a = new JSONArray();
        try {
            for (Source s : all) {
                a.put(new JSONObject().put("address", s.address).put("name", s.name).put("updated", s.updated));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs.edit().putString(LIST, a.toString()).apply();
    }
}
