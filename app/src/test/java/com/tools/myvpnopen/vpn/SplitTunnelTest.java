package com.tools.myvpnopen.vpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class SplitTunnelTest {

    private static final String OWN = "own";

    private static SplitTunnel.Rules rules(SplitTunnel.Mode mode, List<String> selected) throws Exception {
        return SplitTunnel.resolve(mode, selected, app -> !app.equals("gone"), OWN);
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    @Test
    public void allIgnoresTheSelection() throws Exception {
        SplitTunnel.Rules r = rules(SplitTunnel.Mode.ALL, Arrays.asList("a", "b"));
        assertTrue(r.allowed.isEmpty());
        assertEquals(set(OWN), r.disallowed);
    }

    @Test
    public void onlySelectedAllowsJustThose() throws Exception {
        SplitTunnel.Rules r = rules(SplitTunnel.Mode.ONLY_SELECTED, Arrays.asList("a", "gone", OWN));
        assertEquals(set("a"), r.allowed);
        assertTrue(r.disallowed.isEmpty());
    }

    @Test
    public void exceptSelectedExcludesThose() throws Exception {
        SplitTunnel.Rules r = rules(SplitTunnel.Mode.EXCEPT_SELECTED, Arrays.asList("a", "gone"));
        assertTrue(r.allowed.isEmpty());
        assertEquals(set("a", OWN), r.disallowed);
    }

    @Test
    public void onlySelectedNeverFallsBackToAllApps() {
        assertThrows(SplitTunnel.NoAppsException.class,
                () -> rules(SplitTunnel.Mode.ONLY_SELECTED, Collections.emptyList()));
        assertThrows(SplitTunnel.NoAppsException.class,
                () -> rules(SplitTunnel.Mode.ONLY_SELECTED, Collections.singletonList("gone")));
    }
}
