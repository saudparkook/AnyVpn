package com.pashe.vpn.free;

import com.pashe.vpn.v2ray.V2rayConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Public lists of free servers, in the order in which they are worth trying. */
public final class FreeLists {

    /** Where the user is: what works differs. */
    public enum Region {IRAN, RUSSIA, OTHER}

    /** A longer list is a mere collection, so any part of it is as good as its beginning. */
    private static final int RANKED = 500;

    private static final String RAW = "https://raw.githubusercontent.com/";
    private static final String CDN = "https://cdn.jsdelivr.net/gh/";

    private FreeLists() {
    }

    /** Lists, each with all the addresses that lead to it: one of them may be blocked. */
    public static List<List<String>> of(Region region) {
        List<String> russian = igareck("BLACK_VLESS_RUS_mobile.txt");
        // Mixed protocols, renewed several times a day.
        List<String> derafsh = gitHub("Mehinator/Derafsh", "derafsh_sub.txt");
        List<String> large = gitHub("0xRadikal/Free-v2ray-Configs", "verified/configs_base64.txt");
        switch (region) {
            case IRAN:
                // The first four say that they are tested from inside Iran.
                return Arrays.asList(morpheus("verified-iran.txt"),
                        gitHub("CAA-Family/CAA_V2ray", "splitted/iran-verified.txt"),
                        openRay("output/site_access/aistudio_iran_verified.txt"),
                        openRay("output_iran/iran_top100_checked.txt"), russian, derafsh, large);
            case RUSSIA:
                // The second one is for mobile networks that let through a few known addresses only.
                return Arrays.asList(russian, igareck("WHITE-CIDR-RU-checked.txt"), morpheus("verified-lite.txt"),
                        derafsh, large);
            default:
                return Arrays.asList(morpheus("verified-lite.txt"), russian, derafsh,
                        gitHub("MatinGhanbari/v2ray-configs", "subscriptions/v2ray/super-sub.txt"), large);
        }
    }

    private static List<String> gitHub(String repository, String file) {
        return Arrays.asList(RAW + repository + "/main/" + file, CDN + repository + "@main/" + file);
    }

    private static List<String> morpheus(String file) {
        return gitHub("morpheusadam/v2ray-config", "subs/bundles/" + file);
    }

    private static List<String> openRay(String file) {
        return gitHub("sakha1370/OpenRay", file);
    }

    private static List<String> igareck(String file) {
        String repository = "igareck/vpn-configs-for-russia";
        List<String> all = new ArrayList<>();
        all.add("https://gitlab.com/" + repository + "/-/raw/main/" + file);
        all.addAll(gitHub(repository, file));
        all.add("https://codeberg.org/" + repository + "/raw/branch/main/" + file);
        return all;
    }

    /**
     * The servers of a list that may be tried: encrypted, not on a private network, not seen before.
     *
     * @param seen links that were tried already; the new ones are added
     */
    public static List<V2rayConfig.Entry> candidates(String text, Set<String> seen) {
        List<V2rayConfig.Entry> all = new ArrayList<>();
        for (V2rayConfig.Entry e : V2rayConfig.find(text).servers) {
            // The same server under another name is the same server.
            int name = e.config.startsWith("vmess://") ? -1 : e.config.indexOf('#');
            if (V2rayConfig.isSafe(e.config) && seen.add(name < 0 ? e.config : e.config.substring(0, name))) all.add(e);
        }
        if (all.size() > RANKED) Collections.shuffle(all);
        return all;
    }
}
