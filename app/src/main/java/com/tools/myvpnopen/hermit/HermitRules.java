package com.tools.myvpnopen.hermit;

import com.tools.myvpnopen.vpn.SplitTunnel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** What the seller fixed for a hermit configuration. The user cannot change any of it. */
public final class HermitRules {

    /** The same configuration added again replaces the first one. */
    public final String id;
    /** Null leaves split tunnelling to the user. */
    public final SplitTunnel.Mode splitMode;
    /** Package name to label, as the seller saw it. */
    public final Map<String, String> apps;
    /** Text for the home page, or empty. */
    public final String notice;
    /** Web address, or empty. */
    public final String link;
    /** Open {@link #link} whenever the user has connected. */
    public final boolean openLink;
    /** Milliseconds since 1970; 0 means never. */
    public final long expires;
    /** When it was made: a phone whose clock is before that is wrong. */
    public final long created;
    /** JPEG for the home page; not secret. Null for none. */
    public final byte[] image;
    /** The user has a name and password of their own. */
    public final boolean ownLogin;
    /** The key of this phone that protected it is gone, e.g. after a restore. */
    public final boolean unreadable;

    public HermitRules(String id, SplitTunnel.Mode splitMode, Map<String, String> apps, String notice, String link,
                       boolean openLink, long expires, long created, byte[] image, boolean ownLogin) {
        this(id, splitMode, apps, notice, link, openLink, expires, created, image, ownLogin, false);
    }

    private HermitRules(String id, SplitTunnel.Mode splitMode, Map<String, String> apps, String notice, String link,
                        boolean openLink, long expires, long created, byte[] image, boolean ownLogin,
                        boolean unreadable) {
        this.id = id;
        this.splitMode = splitMode;
        this.apps = Collections.unmodifiableMap(new LinkedHashMap<>(apps));
        this.notice = notice;
        this.link = link;
        this.openLink = openLink;
        this.expires = expires;
        this.created = created;
        this.image = image;
        this.ownLogin = ownLogin;
        this.unreadable = unreadable;
    }

    public static HermitRules lost() {
        return new HermitRules("", null, Collections.emptyMap(), "", "", false, 0, 0, null, true, true);
    }

    public HermitRules withImage(byte[] image) {
        return new HermitRules(id, splitMode, apps, notice, link, openLink, expires, created, image, ownLogin, unreadable);
    }

    /** @param seen the latest time this phone has shown while using it: turning the clock back does not help */
    public boolean expired(long now, long seen) {
        return expires != 0 && Math.max(now, Math.max(seen, created)) >= expires;
    }

    /** Only web pages: other addresses could start things in other apps. */
    public static boolean isLink(String link) {
        return link.matches("(?i)https?://[^\\s/?#]+\\.[^\\s]+") && link.length() <= 2000;
    }

    /** Without the image. */
    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject().put("id", id).put("notice", notice).put("link", link)
                .put("openLink", openLink).put("expires", expires).put("created", created).put("ownLogin", ownLogin);
        if (splitMode != null) {
            JSONArray list = new JSONArray();
            for (Map.Entry<String, String> a : apps.entrySet()) {
                list.put(new JSONObject().put("package", a.getKey()).put("label", a.getValue()));
            }
            o.put("split", splitMode.name()).put("apps", list);
        }
        return o;
    }

    /** @throws JSONException also for rules this version does not know: ignoring them would be wrong */
    public static HermitRules fromJson(JSONObject o, byte[] image) throws JSONException {
        SplitTunnel.Mode mode = null;
        Map<String, String> apps = new LinkedHashMap<>();
        if (o.has("split")) {
            try {
                mode = SplitTunnel.Mode.valueOf(o.getString("split"));
            } catch (IllegalArgumentException e) {
                throw new JSONException("split");
            }
            JSONArray list = o.getJSONArray("apps");
            for (int i = 0; i < list.length(); i++) {
                JSONObject a = list.getJSONObject(i);
                apps.put(a.getString("package"), a.optString("label", a.getString("package")));
            }
        }
        String link = o.optString("link");
        if (!link.isEmpty() && !isLink(link)) throw new JSONException("link");
        return new HermitRules(o.getString("id"), mode, apps, o.optString("notice"), link,
                o.optBoolean("openLink") && !link.isEmpty(), o.optLong("expires"), o.optLong("created"), image,
                o.optBoolean("ownLogin"));
    }
}
