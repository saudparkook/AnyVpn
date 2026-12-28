package com.tools.myvpnopen.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.AtomicFile;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.tools.myvpnopen.hermit.HermitContent;
import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.openvpn.ProfileInfo;
import com.tools.myvpnopen.vpn.VpnProtocol;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The server list, kept in app-private storage. Passwords are encrypted. */
public final class ServerStore {

    private static final String TAG = "ServerStore";
    private static final String SELECTED = "selected_server";

    private static ServerStore instance;

    private final Context context;
    private final AtomicFile file;
    private final SharedPreferences prefs;
    private final List<Server> servers = new ArrayList<>();
    private final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
    private int version;

    public static synchronized ServerStore get(Context context) {
        if (instance == null) instance = new ServerStore(context.getApplicationContext(), "servers.json", "vpn", "profile.ovpn");
        return instance;
    }

    /** @param oldProfile where version 1.0 kept its only profile */
    ServerStore(Context context, String fileName, String prefsName, String oldProfile) {
        this.context = context;
        file = new AtomicFile(new File(context.getFilesDir(), fileName));
        prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        if (file.getBaseFile().exists()) load();
        else migrate(new AtomicFile(new File(context.getFilesDir(), oldProfile)));
    }

    /** Ticks whenever the list or the selection changes. */
    public LiveData<Integer> changes() {
        return changes;
    }

    /** Copies: edits take effect with {@link #put}. */
    public synchronized List<Server> list() {
        List<Server> copy = new ArrayList<>();
        for (Server s : servers) copy.add(s.copy());
        return copy;
    }

    /** Null when there is no such server. */
    public synchronized Server find(String id) {
        int i = index(id);
        return i < 0 ? null : servers.get(i).copy();
    }

    /** The server to connect to; null only when the list is empty. */
    public synchronized Server selected() {
        if (servers.isEmpty()) return null;
        int i = index(prefs.getString(SELECTED, null));
        return servers.get(Math.max(i, 0)).copy();
    }

    public synchronized void select(String id) {
        prefs.edit().putString(SELECTED, id).apply();
        changed();
    }

    /** Something shown next to the list has changed. */
    public synchronized void touch() {
        changed();
    }

    /** Adds a server or replaces the one with the same id. */
    public synchronized void put(Server server) throws IOException {
        List<Server> before = new ArrayList<>(servers);
        int i = index(server.id);
        if (i < 0) servers.add(server.copy());
        else servers.set(i, server.copy());
        saveOrRestore(before);
    }

    public void remove(String id) throws IOException {
        remove(Collections.singleton(id));
    }

    /** All of them or, when saving fails, none. */
    public synchronized void remove(Set<String> ids) throws IOException {
        List<Server> before = new ArrayList<>(servers);
        if (servers.removeIf(s -> ids.contains(s.id))) saveOrRestore(before);
    }

    public synchronized void addAll(List<Server> added) throws IOException {
        List<Server> before = new ArrayList<>(servers);
        for (Server s : added) servers.add(s.copy());
        saveOrRestore(before);
    }

    /**
     * Replaces what a subscription listed before, in place. Servers that are still
     * listed keep their identity, so the selection and a confirmed certificate stay.
     */
    public void replaceSource(String source, List<Server> listed) throws IOException {
        replaceSource(source, source, listed);
    }

    /** The same when the address of the subscription changes as well. */
    public synchronized void replaceSource(String oldSource, String source, List<Server> listed) throws IOException {
        List<Server> before = new ArrayList<>(servers);
        Map<String, Server> old = new HashMap<>();
        int at = -1;
        for (int i = servers.size() - 1; i >= 0; i--) {
            if (!servers.get(i).source.equals(oldSource)) continue;
            Server s = servers.remove(i);
            old.put(s.config, s);
            at = i;
        }
        if (at < 0) at = servers.size();
        for (Server s : listed) {
            Server kept = old.remove(s.config);
            if (kept == null) {
                kept = s.copy();
                kept.source = source;
            } else {
                kept = kept.copy();
                kept.name = s.name;
                kept.source = source;
            }
            servers.add(at++, kept);
        }
        saveOrRestore(before);
    }

    /** Copies a free server to the user's own ones, where it stays. */
    public synchronized void keep(String id) throws IOException {
        int i = index(id);
        if (i < 0) return;
        List<Server> before = new ArrayList<>(servers);
        servers.add(servers.get(i).own());
        saveOrRestore(before);
    }

    public synchronized void removeSource(String source) throws IOException {
        List<Server> before = new ArrayList<>(servers);
        servers.removeIf(s -> s.source.equals(source));
        saveOrRestore(before);
    }

    private int index(String id) {
        for (int i = 0; i < servers.size(); i++) {
            if (servers.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private void changed() {
        changes.postValue(++version);
    }

    private void saveOrRestore(List<Server> before) throws IOException {
        try {
            save();
        } catch (IOException e) {
            servers.clear();
            servers.addAll(before);
            throw e;
        }
        changed();
    }

    private void save() throws IOException {
        JSONArray all = new JSONArray();
        try {
            for (Server s : servers) {
                if (s.hermit != null) {
                    all.put(hermit(s));
                    continue;
                }
                all.put(new JSONObject()
                        .put("id", s.id)
                        .put("protocol", s.protocol.name())
                        .put("name", s.name)
                        .put("address", s.address)
                        .put("config", s.config)
                        .put("user", s.user)
                        .put("password", seal(s.password))
                        .put("keyPassword", seal(s.keyPassword))
                        .put("legacy", s.legacy)
                        .put("pin", s.pin)
                        .put("source", s.source)
                        .put("path", s.path));
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        FileOutputStream out = file.startWrite();
        try {
            out.write(all.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
    }

    private void load() {
        try {
            JSONArray all = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                Server s;
                try {
                    s = new Server(o.getString("id"), VpnProtocol.valueOf(o.getString("protocol")));
                } catch (IllegalArgumentException e) {
                    // Written by a newer version of the app.
                    continue;
                }
                s.name = o.optString("name");
                s.address = o.optString("address");
                s.config = o.optString("config");
                s.user = o.optString("user");
                s.password = open(o.optString("password"));
                s.keyPassword = open(o.optString("keyPassword"));
                s.legacy = o.optBoolean("legacy");
                s.pin = o.optString("pin");
                s.source = o.optString("source");
                s.path = o.optString("path");
                if (o.has("hermit")) openHermit(s, o);
                servers.add(s);
            }
        } catch (IOException | JSONException e) {
            Log.e(TAG, "the server list is unreadable", e);
        }
    }

    /** Its name and image are for everyone; the rest leaves this class only to connect. */
    private static JSONObject hermit(Server s) throws JSONException, IOException {
        String sealed = s.sealed;
        if (!s.hermit.unreadable) {
            try {
                sealed = SecretBox.seal(HermitContent.secrets(s).put("seen", s.seen).toString());
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
        }
        JSONObject o = new JSONObject().put("id", s.id).put("protocol", s.protocol.name()).put("name", s.name)
                .put("hermit", sealed);
        if (s.hermit.image != null) o.put("image", Base64.encodeToString(s.hermit.image, Base64.NO_WRAP));
        return o;
    }

    private static void openHermit(Server s, JSONObject o) throws JSONException {
        String sealed = o.getString("hermit");
        String image = o.optString("image");
        try {
            JSONObject secrets = new JSONObject(SecretBox.open(sealed));
            HermitContent.readSecrets(s, secrets, image.isEmpty() ? null : Base64.decode(image, Base64.NO_WRAP));
            s.seen = secrets.optLong("seen");
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException e) {
            // Restored on another phone, for example. It has to be added again.
            Log.w(TAG, "a hermit configuration is unreadable");
            s.hermit = HermitRules.lost();
            s.sealed = sealed;
        }
    }

    private static String seal(String plain) {
        if (plain.isEmpty()) return "";
        try {
            return SecretBox.seal(plain);
        } catch (GeneralSecurityException e) {
            Log.w(TAG, "secret was not saved", e);
            return "";
        }
    }

    private static String open(String sealed) {
        if (sealed.isEmpty()) return "";
        try {
            return SecretBox.open(sealed);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // The keystore key is gone, e.g. after a restore: ask again.
            Log.w(TAG, "saved secret is unreadable", e);
            return "";
        }
    }

    /** Takes over the single profile and the single SSTP server of version 1.0. */
    private void migrate(AtomicFile oldProfile) {
        Server openVpn = null;
        try {
            openVpn = new Server(VpnProtocol.OPENVPN);
            openVpn.config = new String(oldProfile.readFully(), StandardCharsets.UTF_8);
            openVpn.name = prefs.getString("profile_name", "").replaceFirst("(?i)\\.(ovpn|conf)$", "");
            if (openVpn.name.isEmpty()) openVpn.name = openVpn.protocol.title;
            openVpn.user = prefs.getString("user", "");
            openVpn.password = open(prefs.getString("password", ""));
            openVpn.keyPassword = open(prefs.getString("key_password", ""));
            openVpn.legacy = prefs.getBoolean("legacy", false);
            openVpn.address = ProfileInfo.parse(openVpn.config, openVpn.legacy).server;
            servers.add(openVpn);
        } catch (IOException e) {
            openVpn = null;
        }
        String address = prefs.getString("sstp_server", "");
        Server sstp = null;
        if (!address.isEmpty()) {
            sstp = new Server(VpnProtocol.SSTP);
            sstp.name = address;
            sstp.address = address;
            sstp.config = address;
            sstp.user = prefs.getString("sstp_user", "");
            sstp.password = open(prefs.getString("sstp_password", ""));
            if (address.equals(prefs.getString("sstp_pin_server", null))) sstp.pin = prefs.getString("sstp_pin", "");
            servers.add(sstp);
        }
        if (servers.isEmpty()) return;
        try {
            save();
        } catch (IOException e) {
            // The old data stays, so the next start tries again.
            Log.e(TAG, "the old profile was not taken over", e);
            return;
        }
        SharedPreferences.Editor edit = prefs.edit();
        if (sstp != null && "SSTP".equals(prefs.getString("protocol", null))) edit.putString(SELECTED, sstp.id);
        for (String key : new String[]{"profile_name", "user", "password", "key_password", "legacy", "protocol",
                "sstp_server", "sstp_user", "sstp_password", "sstp_pin", "sstp_pin_server"}) {
            edit.remove(key);
        }
        edit.apply();
        oldProfile.delete();
    }
}
