package com.tools.myvpnopen.ui;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.v2ray.HttpPaths;
import com.tools.myvpnopen.v2ray.V2rayCore;
import com.tools.myvpnopen.vpn.VpnProtocol;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Measures how fast V2Ray servers answer. Results last as long as the app runs. */
final class DelayTester {

    static final long RUNNING = -2;
    private static final long FAILED = -1;
    private static final int PARALLEL = 4;

    private static final MutableLiveData<Map<String, Long>> RESULTS = new MutableLiveData<>(new HashMap<>());
    private static final Map<String, Long> DELAYS = new HashMap<>();
    private static ExecutorService workers;

    private DelayTester() {
    }

    /** Milliseconds by server id; negative for the two states above. */
    static LiveData<Map<String, Long>> results() {
        return RESULTS;
    }

    /** Results of another test. */
    static synchronized void know(Map<String, Long> delays) {
        DELAYS.putAll(delays);
        RESULTS.postValue(new HashMap<>(DELAYS));
    }

    /** @param all the whole list: what one link lacks may be in another one */
    static synchronized void start(Context context, List<Server> servers, List<Server> all) {
        if (workers != null) workers.shutdownNow();
        ExecutorService mine = Executors.newFixedThreadPool(PARALLEL);
        workers = mine;
        // Those of an interrupted round would never end.
        DELAYS.values().removeIf(ms -> ms == RUNNING);
        Context app = context.getApplicationContext();
        HttpPaths paths = new HttpPaths(all);
        for (Server s : servers) {
            if (s.protocol != VpnProtocol.V2RAY) continue;
            DELAYS.put(s.id, RUNNING);
            mine.execute(() -> {
                long ms;
                try {
                    ms = V2rayCore.delay(app, s.config, s.pin, paths.of(s));
                } catch (Exception e) {
                    ms = FAILED;
                }
                done(mine, s.id, ms);
            });
        }
        mine.shutdown();
        RESULTS.setValue(new HashMap<>(DELAYS));
    }

    private static synchronized void done(ExecutorService from, String id, long ms) {
        // A newer round has started meanwhile.
        if (from != workers) return;
        DELAYS.put(id, ms);
        RESULTS.postValue(new HashMap<>(DELAYS));
    }
}
