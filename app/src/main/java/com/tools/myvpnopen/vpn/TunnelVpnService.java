package com.tools.myvpnopen.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.openvpn.OpenVpnEngine;
import com.tools.myvpnopen.sstp.SstpAddress;
import com.tools.myvpnopen.sstp.SstpEngine;
import com.tools.myvpnopen.ui.MainActivity;
import com.tools.myvpnopen.v2ray.HttpPaths;
import com.tools.myvpnopen.v2ray.V2rayEngine;
import com.tools.myvpnopen.wireguard.WgConfig;
import com.tools.myvpnopen.wireguard.WireGuardEngine;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the VPN interface and runs one {@link VpnEngine} at a time. */
public final class TunnelVpnService extends VpnService {

    private static final String ACTION_DISCONNECT = "com.tools.myvpnopen.DISCONNECT";
    private static final String CHANNEL = "vpn";
    private static final int NOTIFICATION = 1;
    private static final long TRAFFIC_INTERVAL_MS = 1000;

    /** Handed over in memory so that passwords never travel in an Intent. */
    private static Credentials nextCredentials;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "vpn-session"));
    private Settings settings;
    private NetworkWatcher watcher;

    // Main thread only.
    private VpnEngine engine;
    /** The server of this session. */
    private Server server;
    private boolean expired;
    /** Grows with every connect or disconnect; older sessions are stale. */
    private int session;

    /** Connects to the selected server. The VPN permission must be granted. */
    public static void connect(Context context, Credentials credentials) {
        nextCredentials = credentials;
        ContextCompat.startForegroundService(context, new Intent(context, TunnelVpnService.class));
    }

    public static void disconnect(Context context) {
        if (VpnState.current().phase == VpnState.Phase.IDLE) return;
        context.startService(new Intent(context, TunnelVpnService.class).setAction(ACTION_DISCONNECT));
    }

    /** The notification speaks the language of the app, below Android 13 too. */
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(ContextCompat.getContextForLanguage(base));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new Settings(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW));
        }
        watcher = new NetworkWatcher(this, new NetworkWatcher.Listener() {
            @Override
            public void onLost() {
                if (engine != null) engine.onNetworkLost();
            }

            @Override
            public void onChanged() {
                if (engine != null) engine.onNetworkChanged();
            }
        });
        watcher.start(main);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_DISCONNECT.equals(intent.getAction())) {
            disconnectNow();
            return START_NOT_STICKY;
        }
        // Everything else means "connect": our own UI, "always-on VPN" (the
        // system sends VpnService.SERVICE_INTERFACE) or a restart.
        ServiceCompat.startForeground(this, NOTIFICATION, notification(getString(R.string.state_connecting)),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED : 0);
        connectNow();
        return START_STICKY;
    }

    private void connectNow() {
        final int id = ++session;
        if (engine != null) engine.stop();
        engine = null;
        main.removeCallbacks(trafficTick);
        VpnState.clearLog();
        server = ServerStore.get(this).selected();
        expired = false;
        VpnState.server(server == null ? null : server.id);
        VpnState.phase(VpnState.Phase.CONNECTING, "");
        if (server != null && server.hermit != null) VpnState.log(getString(R.string.hermit_log));

        Credentials credentials = nextCredentials;
        nextCredentials = null;
        if (credentials == null && server != null) {
            credentials = new Credentials();
            credentials.user = server.user;
            credentials.password = server.password;
            credentials.keyPassword = server.keyPassword;
        }
        final VpnEngine next;
        try {
            if (server != null && server.hermit != null) checkHermit(server);
            next = createEngine(server, credentials);
        } catch (IllegalStateException | LinkageError e) {
            finish(id, new VpnEngine.Result(String.valueOf(e.getMessage()), null));
            return;
        }
        engine = next;
        // The worker is single: a replaced session ends before this one runs.
        final EngineHost host = new EngineHost(id, server);
        worker.execute(() -> {
            VpnEngine.Result result;
            try {
                result = next.run(host);
            } catch (RuntimeException e) {
                result = new VpnEngine.Result(e.toString(), null);
            }
            final VpnEngine.Result r = result;
            main.post(() -> finish(id, host.server.hermit == null ? r : hideDetails(r)));
        });
    }

    /** @throws IllegalStateException with a message for the user */
    private void checkHermit(Server s) {
        if (s.hermit.unreadable) throw new IllegalStateException(getString(R.string.hermit_lost));
        remember(s);
        if (s.hermit.expired(System.currentTimeMillis(), s.seen)) {
            throw new IllegalStateException(getString(R.string.hermit_expired));
        }
        if (s.hermit.splitMode == SplitTunnel.Mode.ONLY_SELECTED
                && !SplitTunnel.anyInstalled(s.hermit.apps.keySet(), getPackageManager())) {
            throw new IllegalStateException(getString(R.string.hermit_no_apps,
                    String.join("\n", s.hermit.apps.values())));
        }
    }

    /** Keeps the latest time seen, so that an expired configuration stays expired. */
    private void remember(Server s) {
        long now = System.currentTimeMillis();
        if (s.hermit.expires == 0 || now <= s.seen) return;
        s.seen = now;
        ServerStore store = ServerStore.get(this);
        Server saved = store.find(s.id);
        if (saved == null || saved.hermit == null) return;
        saved.seen = now;
        try {
            store.put(saved);
        } catch (java.io.IOException e) {
            VpnState.log(String.valueOf(e.getMessage()));
        }
    }

    /** The messages of the engines may name the server. */
    private VpnEngine.Result hideDetails(VpnEngine.Result r) {
        if (expired) return new VpnEngine.Result(getString(R.string.hermit_expired), null);
        if (r.error == null) return r;
        return new VpnEngine.Result(r.error.startsWith("AUTH_FAILED") ? "AUTH_FAILED"
                : getString(R.string.hermit_failed), null);
    }

    /** @throws IllegalStateException with a message for the user */
    private VpnEngine createEngine(Server server, Credentials credentials) {
        if (server == null) throw new IllegalStateException(getString(R.string.servers_empty));
        switch (server.protocol) {
            case SSTP:
                SstpAddress address = SstpAddress.parse(server.config);
                if (address == null) throw new IllegalStateException(getString(R.string.error_no_server));
                return new SstpEngine(address, server.pin, credentials);
            case OPENVPN:
                return new OpenVpnEngine(server.config, server.legacy, credentials);
            case V2RAY:
                return new V2rayEngine(this, server.config, server.pin,
                        new HttpPaths(ServerStore.get(this).list()).of(server));
            case WIREGUARD:
                try {
                    return new WireGuardEngine(this, WgConfig.parse(server.config), server.name,
                            getString(R.string.error_wireguard));
                } catch (WgConfig.BadConfigException e) {
                    throw new IllegalStateException(server.hermit != null ? getString(R.string.hermit_failed)
                            : getString(R.string.link_problem, e.getMessage()));
                }
            default:
                throw new IllegalStateException(server.protocol.title);
        }
    }

    private void disconnectNow() {
        if (engine == null) {
            finish(session, new VpnEngine.Result(null, null));
            return;
        }
        VpnState.phase(VpnState.Phase.DISCONNECTING, "");
        engine.stop();
    }

    private void finish(int id, VpnEngine.Result result) {
        if (id != session) return;
        engine = null;
        main.removeCallbacks(trafficTick);
        if (server != null && server.hermit != null && !server.hermit.unreadable) remember(server);
        VpnState.ended(result);
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Another VPN app took over, or the user withdrew the permission. */
    @Override
    public void onRevoke() {
        main.post(this::disconnectNow);
    }

    @Override
    public void onDestroy() {
        session++;
        watcher.stop();
        main.removeCallbacksAndMessages(null);
        if (engine != null) {
            engine.stop();
            engine = null;
            VpnState.ended(new VpnEngine.Result(null, null));
        }
        worker.shutdown();
        super.onDestroy();
    }

    private final Runnable trafficTick = new Runnable() {
        @Override
        public void run() {
            if (engine == null) return;
            long[] t = engine.traffic();
            VpnState.traffic(t[0], t[1]);
            if (server.hermit != null && server.hermit.expired(System.currentTimeMillis(), server.seen)) {
                expired = true;
                disconnectNow();
                return;
            }
            main.postDelayed(this, TRAFFIC_INTERVAL_MS);
        }
    };

    private void onPhase(int id, VpnState.Phase phase, String detail) {
        if (id != session || engine == null
                || VpnState.current().phase == VpnState.Phase.DISCONNECTING) return;
        VpnState.phase(phase, detail);
        main.removeCallbacks(trafficTick);
        int text;
        if (phase == VpnState.Phase.CONNECTED) {
            text = R.string.state_connected;
            main.post(trafficTick);
        } else if (phase == VpnState.Phase.WAITING_NETWORK) {
            text = R.string.state_waiting_network;
        } else {
            text = R.string.state_connecting;
        }
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(getString(text)));
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, TunnelVpnService.class).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_vpn)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(open)
                .addAction(0, getString(R.string.disconnect), stop)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private final class EngineHost implements VpnEngine.Host {
        private final int id;
        private final Server server;

        EngineHost(int id, Server server) {
            this.id = id;
            this.server = server;
        }

        @Override
        public boolean protectSocket(int fd) {
            return protect(fd);
        }

        @Override
        public boolean protectSocket(java.net.Socket socket) {
            return protect(socket);
        }

        @Override
        public Builder newTunnel() throws Exception {
            Builder b = new Builder();
            // The seller of a hermit configuration may have decided this for the user.
            boolean fixed = server.hermit != null && server.hermit.splitMode != null;
            SplitTunnel.Mode mode = fixed ? server.hermit.splitMode : settings.splitMode();
            try {
                SplitTunnel.apply(b, mode, fixed ? server.hermit.apps.keySet() : settings.splitApps(mode), getPackageManager(), getPackageName());
            } catch (SplitTunnel.NoAppsException e) {
                throw new Exception(getString(R.string.error_no_apps));
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) b.setMetered(false);
            b.setConfigureIntent(PendingIntent.getActivity(TunnelVpnService.this, 0,
                    new Intent(TunnelVpnService.this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
            return b;
        }

        @Override
        public void onPhase(VpnState.Phase phase, String detail) {
            // Steps have fixed names; anything else may be an address.
            String shown = server.hermit == null || detail.matches("[A-Z_]*") ? detail : "";
            main.post(() -> TunnelVpnService.this.onPhase(id, phase, shown));
        }

        @Override
        public void onLog(String line) {
            if (server.hermit == null) VpnState.log(line);
        }
    }
}
