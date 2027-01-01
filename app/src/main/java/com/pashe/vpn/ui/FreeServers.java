package com.pashe.vpn.ui;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.pashe.vpn.data.Download;
import com.pashe.vpn.data.Server;
import com.pashe.vpn.data.ServerStore;
import com.pashe.vpn.free.FreeLists;
import com.pashe.vpn.free.FreeLists.Region;
import com.pashe.vpn.free.VpnGate;
import com.pashe.vpn.v2ray.V2rayConfig;
import com.pashe.vpn.v2ray.V2rayCore;
import com.pashe.vpn.vpn.VpnProtocol;
import com.pashe.vpn.vpn.VpnState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Looks for public free servers and keeps the few that answer this phone. Off until the user agrees. */
final class FreeServers {

    enum Step {IDLE, LISTS, TESTING, VPN_GATE, NOTHING_FOUND}

    static final class Status {
        /** The region that is searched. */
        final Region region;
        final Step step;
        final int tested;
        final int found;

        private Status(Region region, Step step, int tested, int found) {
            this.region = region;
            this.step = step;
            this.tested = tested;
            this.found = found;
        }

        boolean running() {
            return step == Step.LISTS || step == Step.TESTING || step == Step.VPN_GATE;
        }
    }

    private static final String REGION = "region";
    private static final String UPDATED = "updated";
    private static final long MAX_AGE_MS = 6 * 3_600_000L;
    /** After a round without success, before the next one starts by itself. */
    private static final long PAUSE_MS = 10 * 60_000L;

    private static final int WANTED = 20;
    /** So that the servers do not all depend on one list. */
    private static final int WANTED_PER_LIST = 7;
    private static final int MAX_TESTS = 100;
    /** So that one outdated list does not use up all tests. */
    private static final int TESTS_PER_LIST = 20;
    private static final int PARALLEL = 6;
    private static final int LIST_TIMEOUT_MS = 10_000;
    private static final int MAX_LIST_SIZE = 5 * 1024 * 1024;
    /** For all lists together. */
    private static final long TEST_TIME_MS = 75_000;
    /** The first lists are the best ones, so they get enough of it even when many follow. */
    private static final long MIN_LIST_TIME_MS = 18_000;
    private static final int CONNECT_TIMEOUT_MS = 3_000;

    private static final int GATE_WANTED = 5;
    /** The rest is added as OpenVPN: some networks let only one of the two through. */
    private static final int GATE_SSTP = 3;
    private static final int GATE_PER_COUNTRY = 2;
    private static final int GATE_TESTS = 30;
    private static final long GATE_TIME_MS = 40_000;

    private static final int MAX_NAME = 50;

    private static FreeServers instance;

    private final Context context;
    private final ServerStore store;
    private final SharedPreferences prefs;
    private final MutableLiveData<Status> status = new MutableLiveData<>(new Status(null, Step.IDLE, 0, 0));
    /** Counts up when the current search is no longer wanted. */
    private volatile int round;
    private boolean running;
    private Region searching;
    private final Map<Region, Long> attempted = new EnumMap<>(Region.class);

    static synchronized FreeServers get(Context c) {
        if (instance == null) instance = new FreeServers(c.getApplicationContext());
        return instance;
    }

    private FreeServers(Context context) {
        this.context = context;
        store = ServerStore.get(context);
        prefs = context.getSharedPreferences("free", Context.MODE_PRIVATE);
        adoptOld();
    }

    /** Version 2.6 kept the servers of one region only, without its name. */
    private void adoptOld() {
        Region region = region();
        if (region == null || !prefs.contains(UPDATED)) return;
        List<Server> old = store.list();
        old.removeIf(s -> !s.source.equals(Server.FREE));
        try {
            if (!old.isEmpty()) store.replaceSource(Server.FREE, source(region), old);
            prefs.edit().putLong(UPDATED + region, prefs.getLong(UPDATED, 0)).remove(UPDATED).apply();
        } catch (IOException e) {
            // Next time.
        }
    }

    /** The {@link Server#source} of what was found for a region. */
    static String source(Region region) {
        return Server.FREE + ":" + region;
    }

    /** The region of a {@link Server#source}; null when it is not one of the free servers. */
    @Nullable
    static Region regionOf(String source) {
        for (Region r : Region.values()) if (source(r).equals(source)) return r;
        return null;
    }

    LiveData<Status> status() {
        return status;
    }

    /** Where the user is; null while the user has not turned this on. */
    @Nullable
    Region region() {
        try {
            String name = prefs.getString(REGION, null);
            return name == null ? null : Region.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** When servers were found last for a region; 0 for never. */
    long updated(Region region) {
        return prefs.getLong(UPDATED + region, 0);
    }

    /** What was found for other regions stays. */
    synchronized void turnOn(Region region) {
        prefs.edit().putString(REGION, region.name()).apply();
        cancel();
        search(region);
    }

    synchronized void turnOff() throws IOException {
        cancel();
        store.removeSource(Server.FREE);
        for (Region r : Region.values()) store.removeSource(source(r));
        prefs.edit().clear().apply();
    }

    private void cancel() {
        round++;
        running = false;
        status.postValue(new Status(searching, Step.IDLE, 0, 0));
    }

    /** Only where the user is, and only when the servers are old: they rarely live long. */
    synchronized void searchIfOld() {
        Region region = region();
        if (region == null) return;
        long now = System.currentTimeMillis();
        if (Math.abs(now - updated(region)) > MAX_AGE_MS
                && Math.abs(now - attempted.getOrDefault(region, 0L)) > PAUSE_MS) search(region);
    }

    synchronized void search(Region region) {
        if (region() == null || running) return;
        running = true;
        searching = region;
        attempted.put(region, System.currentTimeMillis());
        int mine = ++round;
        report(mine, Step.LISTS, 0, 0);
        new Thread(() -> {
            boolean[] found = new boolean[2];
            Thread gate = new Thread(() -> {
                try {
                    found[1] = vpnGate(mine, region);
                } catch (InterruptedException e) {
                    // Nobody interrupts this thread.
                }
            }, "vpn-gate");
            gate.start();
            try {
                found[0] = v2ray(mine, region);
                if (gate.isAlive()) report(mine, Step.VPN_GATE, 0, 0);
                gate.join(GATE_TIME_MS);
            } catch (InterruptedException e) {
                // Nor this one.
            } finally {
                finish(mine, found[0] || found[1]);
            }
        }, "free-servers").start();
    }

    private synchronized void finish(int mine, boolean found) {
        if (mine != round) return;
        // A test that is still under way comes too late.
        round++;
        running = false;
        if (found) prefs.edit().putLong(UPDATED + searching, System.currentTimeMillis()).apply();
        status.postValue(new Status(searching, found ? Step.IDLE : Step.NOTHING_FOUND, 0, 0));
    }

    private synchronized void report(int mine, Step step, int tested, int found) {
        if (mine == round) status.postValue(new Status(searching, step, tested, found));
    }

    // ---- V2Ray ----

    private boolean v2ray(int mine, Region region) throws InterruptedException {
        List<List<String>> lists = FreeLists.of(region);
        Set<String> seen = new HashSet<>();
        Map<Server, Long> good = new HashMap<>();
        AtomicInteger tested = new AtomicInteger();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TEST_TIME_MS);
        for (int i = 0; i < lists.size() && mine == round; i++) {
            long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
            if (size(good) >= WANTED || left <= 0) break;
            String text = fetch(mine, lists.get(i));
            if (text == null) continue;
            List<V2rayConfig.Entry> found = FreeLists.candidates(text, seen);
            int tests = MAX_TESTS - tested.get();
            if (i < lists.size() - 1) tests = Math.min(tests, TESTS_PER_LIST);
            int enough = i < lists.size() - 1 ? Math.min(WANTED, size(good) + WANTED_PER_LIST) : WANTED;
            report(mine, Step.TESTING, tested.get(), size(good));
            // The lists that follow get their part of the time as well.
            inParallel(found.subList(0, Math.max(0, Math.min(tests, found.size()))),
                    Math.min(left, Math.max(MIN_LIST_TIME_MS, left / (lists.size() - i))),
                    () -> mine != round || size(good) >= enough, e -> {
                        long ms = measure(e);
                        if (ms > 0) {
                            synchronized (good) {
                                if (good.size() < enough) good.put(server(e), ms);
                            }
                            // Each one can be used at once; the old ones go at the end.
                            publish(mine, region, sorted(good), true, true);
                        }
                        report(mine, Step.TESTING, tested.incrementAndGet(), size(good));
                    });
        }
        return publish(mine, region, sorted(good), true, false);
    }

    /** 0 when the server does not work. */
    private long measure(V2rayConfig.Entry e) {
        if (!V2rayCore.answers(e.config, CONNECT_TIMEOUT_MS)) return 0;
        try {
            return V2rayCore.delay(context, e.config, "", "");
        } catch (Exception x) {
            return 0;
        }
    }

    private static int size(Map<Server, Long> good) {
        synchronized (good) {
            return good.size();
        }
    }

    /** The fastest first. */
    private static Map<Server, Long> sorted(Map<Server, Long> good) {
        synchronized (good) {
            List<Server> servers = new ArrayList<>(good.keySet());
            servers.sort(Comparator.comparing(good::get));
            Map<Server, Long> result = new LinkedHashMap<>();
            for (Server s : servers) result.put(s, good.get(s));
            return result;
        }
    }

    /** The first address that answers; null when none does. */
    private String fetch(int mine, List<String> addresses) {
        for (String address : addresses) {
            if (mine != round) return null;
            try {
                String text = Download.fetch(address, MAX_LIST_SIZE, LIST_TIMEOUT_MS).text;
                // A filter may answer with a page of its own.
                if (!text.trim().isEmpty() && !text.trim().startsWith("<")) return text;
            } catch (IOException | RuntimeException e) {
                // Blocked or gone: the next one.
            }
        }
        return null;
    }

    private static Server server(V2rayConfig.Entry e) {
        Server s = new Server(VpnProtocol.V2RAY);
        String name = e.name.replaceAll("\\p{Cntrl}+", " ").trim();
        // Not between the two halves of an emoji.
        int end = name.codePointCount(0, name.length()) <= MAX_NAME ? name.length() : name.offsetByCodePoints(0, MAX_NAME);
        s.name = end == name.length() ? name : name.substring(0, end) + "…";
        s.address = e.address;
        s.config = e.config;
        return s;
    }

    // ---- VPN Gate ----

    private boolean vpnGate(int mine, Region region) throws InterruptedException {
        String text = fetch(mine, Collections.singletonList(VpnGate.LIST));
        if (text == null) return false;
        List<VpnGate.Entry> entries = VpnGate.parse(text);
        entries = entries.subList(0, Math.min(GATE_TESTS, entries.size()));
        Map<VpnGate.Entry, Boolean> sstp = Collections.synchronizedMap(new HashMap<>());
        Map<VpnGate.Entry, Boolean> openVpn = Collections.synchronizedMap(new HashMap<>());
        inParallel(entries, GATE_TIME_MS, () -> mine != round, e -> {
            if (VpnGate.speaksSstp(e)) sstp.put(e, true);
            if (VpnGate.speaksOpenVpn(e)) openVpn.put(e, true);
        });
        // They have no delay: these servers were only asked for an answer.
        Map<Server, Long> servers = new LinkedHashMap<>();
        Map<String, Integer> countries = new HashMap<>();
        // First only a few of each country, then whatever is there.
        for (int limit : new int[]{GATE_PER_COUNTRY, GATE_WANTED}) {
            for (VpnGate.Entry e : entries) {
                if (servers.size() >= GATE_WANTED) break;
                int same = countries.getOrDefault(e.country, 0);
                boolean asSstp = sstp.containsKey(e) && (servers.size() < GATE_SSTP || !openVpn.containsKey(e));
                if (same >= limit || !asSstp && !openVpn.containsKey(e)) continue;
                countries.put(e.country, same + 1);
                servers.put(asSstp ? sstp(e) : openVpn(e), null);
                sstp.remove(e);
                openVpn.remove(e);
            }
        }
        return publish(mine, region, servers, false, false);
    }

    private static Server sstp(VpnGate.Entry e) {
        Server s = new Server(VpnProtocol.SSTP);
        s.name = "VPN Gate · " + e.country;
        s.address = s.config = e.port == 443 ? e.host : e.host + ":" + e.port;
        s.user = s.password = VpnGate.LOGIN;
        return s;
    }

    private static Server openVpn(VpnGate.Entry e) {
        Server s = new Server(VpnProtocol.OPENVPN);
        s.name = "VPN Gate · " + e.country;
        s.address = e.ip + ":" + e.port;
        s.config = e.profile;
        s.user = s.password = VpnGate.LOGIN;
        // They only offer AES-128-CBC with SHA-1.
        s.legacy = true;
        return s;
    }

    // ---- both ----

    private interface Condition {
        boolean met();
    }

    private interface Work<T> {
        void on(T item);
    }

    /** Returns when all is done, when enough is found, or when the time is over. */
    private static <T> void inParallel(List<T> items, long timeMs, Condition enough, Work<T> work)
            throws InterruptedException {
        ExecutorService workers = Executors.newFixedThreadPool(PARALLEL);
        for (T item : items) {
            workers.execute(() -> {
                if (!enough.met()) work.on(item);
            });
        }
        workers.shutdown();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeMs);
        while (!workers.awaitTermination(250, TimeUnit.MILLISECONDS)) {
            if (enough.met() || System.nanoTime() > end) break;
        }
        workers.shutdownNow();
    }

    /**
     * Replaces the servers of one kind that were found for the same region. When none was found, the old ones stay.
     *
     * @param found   the servers and their delays, if these are known
     * @param keepOld whether the old ones stay in any case, after the new ones
     */
    private synchronized boolean publish(int mine, Region region, Map<Server, Long> found, boolean v2ray,
                                         boolean keepOld) {
        if (mine != round || found.isEmpty()) return false;
        String source = source(region);
        List<Server> all = new ArrayList<>(found.keySet());
        Set<String> configs = new HashSet<>();
        for (Server s : all) configs.add(s.config);
        Server selected = store.selected();
        String running = VpnState.current().phase == VpnState.Phase.IDLE ? null : VpnState.serverId();
        for (Server s : store.list()) {
            if (!s.source.equals(source) || configs.contains(s.config)) continue;
            // Nothing may vanish from under a running or a chosen connection.
            boolean used = selected != null && s.id.equals(selected.id) || s.id.equals(running);
            if (keepOld || used || (s.protocol == VpnProtocol.V2RAY) != v2ray) all.add(s);
        }
        // V2Ray comes first.
        all.sort(Comparator.comparing(s -> s.protocol != VpnProtocol.V2RAY));
        try {
            store.replaceSource(source, all);
        } catch (IOException e) {
            return false;
        }
        // Servers that were there before keep their id.
        Map<String, Long> byConfig = new HashMap<>();
        for (Map.Entry<Server, Long> e : found.entrySet()) byConfig.put(e.getKey().config, e.getValue());
        Map<String, Long> byId = new HashMap<>();
        for (Server s : store.list()) {
            Long ms = s.source.equals(source) ? byConfig.get(s.config) : null;
            if (ms != null) byId.put(s.id, ms);
        }
        DelayTester.know(byId);
        return true;
    }
}
