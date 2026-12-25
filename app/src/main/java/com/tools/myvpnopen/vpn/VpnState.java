package com.tools.myvpnopen.vpn;

import android.os.SystemClock;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayDeque;

/** Snapshot of the VPN, observable by the UI. */
public final class VpnState {

    public enum Phase {IDLE, CONNECTING, CONNECTED, WAITING_NETWORK, DISCONNECTING}

    private static final VpnEngine.Result NOTHING = new VpnEngine.Result(null, null);

    public final Phase phase;
    /** Progress step, or the tunnel address when connected. */
    public final String detail;
    /** How the last session ended, until the UI has shown it. */
    public final VpnEngine.Result result;
    public final long received;
    public final long sent;
    /** When the tunnel came up, in {@link SystemClock#elapsedRealtime()} time. */
    public final long since;

    private VpnState(Phase phase, String detail, VpnEngine.Result result, long received, long sent, long since) {
        this.phase = phase;
        this.detail = detail;
        this.result = result;
        this.received = received;
        this.sent = sent;
        this.since = since;
    }

    private static final int MAX_LOG_LINES = 500;
    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final MutableLiveData<Integer> LOG_VERSION = new MutableLiveData<>(0);
    private static int logVersion;

    private static volatile VpnState current = new VpnState(Phase.IDLE, "", NOTHING, 0, 0, 0);
    private static final MutableLiveData<VpnState> LIVE = new MutableLiveData<>(current);

    private static volatile String serverId;

    /** The server of the current or last session. */
    public static String serverId() {
        return serverId;
    }

    static void server(String id) {
        serverId = id;
    }

    public static LiveData<VpnState> live() {
        return LIVE;
    }

    public static VpnState current() {
        return current;
    }

    private static synchronized void set(VpnState s) {
        current = s;
        LIVE.postValue(s);
    }

    static void phase(Phase phase, String detail) {
        set(new VpnState(phase, detail, NOTHING, 0, 0, SystemClock.elapsedRealtime()));
    }

    static void ended(VpnEngine.Result r) {
        set(new VpnState(Phase.IDLE, "", r, 0, 0, 0));
    }

    static synchronized void traffic(long received, long sent) {
        VpnState s = current;
        if (s.phase == Phase.CONNECTED) {
            set(new VpnState(s.phase, s.detail, NOTHING, received, sent, s.since));
        }
    }

    /** Marks the result as shown, so that it is not shown again. */
    public static synchronized void clearResult() {
        if (current.phase == Phase.IDLE) set(new VpnState(Phase.IDLE, "", NOTHING, 0, 0, 0));
    }

    static void log(String line) {
        synchronized (LOG) {
            LOG.addLast(line);
            while (LOG.size() > MAX_LOG_LINES) LOG.removeFirst();
            LOG_VERSION.postValue(++logVersion);
        }
    }

    static void clearLog() {
        synchronized (LOG) {
            LOG.clear();
            LOG_VERSION.postValue(++logVersion);
        }
    }

    public static LiveData<Integer> logVersion() {
        return LOG_VERSION;
    }

    public static String logText() {
        synchronized (LOG) {
            return String.join("\n", LOG);
        }
    }
}
