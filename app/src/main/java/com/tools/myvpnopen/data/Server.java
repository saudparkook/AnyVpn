package com.tools.myvpnopen.data;

import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.vpn.VpnProtocol;

import java.util.UUID;

/** One entry of the server list, whatever its protocol. */
public final class Server {
    /**
     * Start of the {@link #source} of public free servers, which the app looks for itself.
     * The region they were found for follows; in version 2.6 there was none.
     */
    public static final String FREE = "free";

    public final String id;
    public final VpnProtocol protocol;
    public String name = "";
    /** Shown below the name. */
    public String address = "";
    /** What the engine needs: the profile of OpenVPN, host[:port] of SSTP, the link or JSON of V2Ray. */
    public String config = "";
    public String user = "";
    /** Empty when the user wants to be asked. */
    public String password = "";
    public String keyPassword = "";
    /** OpenVPN: allow the algorithms of old servers. */
    public boolean legacy;
    /** SSTP and V2Ray: the certificate the user confirmed for {@link #config}, or empty. */
    public String pin = "";
    /** Address of the subscription that listed this server, {@link #FREE} and a region, or empty. */
    public String source = "";
    /** HTTP path the user typed for a V2Ray link that came without one, or empty. */
    public String path = "";

    /** Not null for a hermit configuration: nothing of it may be shown, changed or exported. */
    public HermitRules hermit;
    /** Hermit: the latest time this phone has shown, against turning the clock back. */
    public long seen;
    /** Hermit: what could not be read, kept as it is. */
    String sealed = "";

    public Server(VpnProtocol protocol) {
        this(UUID.randomUUID().toString(), protocol);
    }

    Server(String id, VpnProtocol protocol) {
        this.id = id;
        this.protocol = protocol;
    }

    public boolean isFree() {
        return source.equals(FREE) || source.startsWith(FREE + ":");
    }

    /** The same server as one of the user's own. */
    Server own() {
        Server s = copy(UUID.randomUUID().toString());
        s.source = "";
        return s;
    }

    Server copy() {
        return copy(id);
    }

    private Server copy(String id) {
        Server s = new Server(id, protocol);
        s.name = name;
        s.address = address;
        s.config = config;
        s.user = user;
        s.password = password;
        s.keyPassword = keyPassword;
        s.legacy = legacy;
        s.pin = pin;
        s.source = source;
        s.path = path;
        s.hermit = hermit;
        s.seen = seen;
        s.sealed = sealed;
        return s;
    }
}
