package com.tools.myvpnopen.openvpn;

/** What the official parser says about a profile. */
public final class ProfileInfo {
    /** Null when the profile is usable. */
    public final String error;
    public final String name;
    public final boolean needsCredentials;
    public final String lockedUser;
    public final String staticChallenge;
    public final boolean challengeEcho;
    public final boolean needsKeyPassword;
    public final String server;

    private ProfileInfo(String[] f) {
        boolean externalPki = f[4].equals("1");
        error = f[0].equals("1") ? f[1]
                : externalPki ? "client certificate (cert/key) is missing" : null;
        name = f[2];
        needsCredentials = !f[3].equals("1");
        lockedUser = f[5];
        staticChallenge = f[6];
        challengeEcho = f[7].equals("1");
        needsKeyPassword = f[8].equals("1");
        server = f[9] + ":" + f[10] + " " + f[11];
    }

    public static ProfileInfo parse(String config, boolean legacy) {
        return new ProfileInfo(OpenVpnCore.eval(config, legacy));
    }

    public static final class Challenge {
        public final String text;
        public final boolean echo;

        private Challenge(String text, boolean echo) {
            this.text = text;
            this.echo = echo;
        }

        /** Null when the cookie is not a challenge. */
        public static Challenge parse(String cookie) {
            String[] f = OpenVpnCore.parseChallenge(cookie);
            return f == null ? null : new Challenge(f[0], f[1].equals("1"));
        }
    }

    /** Runs the crypto self test of the core; used by the instrumented tests. */
    public static String coreSelfTest() {
        return OpenVpnCore.selfTest();
    }
}
