package com.tools.myvpnopen.vpn;

/** What the user typed. Protocols ignore the fields they do not know. */
public final class Credentials {
    public String user = "";
    public String password = "";
    public String keyPassword = "";
    /** Answer to a static or dynamic challenge. */
    public String response = "";
    public String challengeCookie = "";
}
