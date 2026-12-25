package com.tools.myvpnopen.vpn;

/** One VPN session of some protocol. Instances are used once. */
public interface VpnEngine {

    /** What the protocol needs from, and reports to, the Android service. */
    interface Host {
        /** Keeps a socket outside the tunnel. */
        boolean protectSocket(int fd);

        boolean protectSocket(java.net.Socket socket);

        /** A builder that already has the per-app rules applied. */
        android.net.VpnService.Builder newTunnel() throws Exception;

        void onPhase(VpnState.Phase phase, String detail);

        void onLog(String line);
    }

    /** How a session ended. */
    final class Result {
        /** Null when the session ended normally. */
        public final String error;
        /** Non-null when the server asks for a second factor. */
        public final String challengeCookie;
        /** Fingerprint of a server certificate that the user has to confirm. */
        public final String untrustedCertificate;

        /** The V2Ray link lacks the HTTP path that the server seems to insist on. */
        public final boolean pathNeeded;

        public Result(String error, String challengeCookie) {
            this(error, challengeCookie, null, false);
        }

        private Result(String error, String challengeCookie, String untrustedCertificate, boolean pathNeeded) {
            this.error = error;
            this.challengeCookie = challengeCookie;
            this.untrustedCertificate = untrustedCertificate;
            this.pathNeeded = pathNeeded;
        }

        public static Result untrusted(String fingerprint) {
            return new Result(null, null, fingerprint, false);
        }

        public static Result pathNeeded(String error) {
            return new Result(error, null, null, true);
        }
    }

    /** Runs the session; returns only when it is over. */
    Result run(Host host);

    /** Ends the session. Callable from any thread, also before {@link #run}. */
    void stop();

    /** The device has no network. */
    void onNetworkLost();

    /** The device got a network, or moved to another one. */
    void onNetworkChanged();

    /** {received, sent} bytes. */
    long[] traffic();
}
