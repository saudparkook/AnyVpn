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
        Server server = ServerStore.get(this).selected();
        VpnState.server(server == null ? null : server.id);
        VpnState.phase(VpnState.Phase.CONNECTING, "");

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
            next = createEngine(server, credentials);
        } catch (IllegalStateException | LinkageError e) {
            finish(id, new VpnEngine.Result(String.valueOf(e.getMessage()), null));
            return;
        }
        engine = next;
        // The worker is single: a replaced session ends before this one runs.
        worker.execute(() -> {
            VpnEngine.Result result;
            try {
                result = next.run(new EngineHost(id));
            } catch (RuntimeException e) {
                result = new VpnEngine.Result(e.toString(), null);
            }
            final VpnEngine.Result r = result;
            main.post(() -> finish(id, r));
        });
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
                    throw new IllegalStateException(getString(R.string.link_problem, e.getMessage()));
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

        EngineHost(int id) {
            this.id = id;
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
            SplitTunnel.Mode mode = settings.splitMode();
            try {
                SplitTunnel.apply(b, mode, settings.splitApps(mode), getPackageManager(), getPackageName());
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
            main.post(() -> TunnelVpnService.this.onPhase(id, phase, detail));
        }

        @Override
        public void onLog(String line) {
            VpnState.log(line);
        }
    }
}
