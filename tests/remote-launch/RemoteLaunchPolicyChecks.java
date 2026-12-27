package relay.app;

import java.util.Set;

public final class RemoteLaunchPolicyChecks {
    private static int checks;
    private static void check(boolean value) {
        checks++;
        if (!value) throw new AssertionError("Check " + checks + " failed");
    }

    public static void main(String[] args) {
        check("relay.app".equals(RemoteLaunchPolicy.target("relay://open")));
        check("org.xbmc.kodi".equals(RemoteLaunchPolicy.target("relay://launch?id=org.xbmc.kodi")));
        check("com.stremio.one".equals(RemoteLaunchPolicy.target("relay://launch?id=com.stremio.one")));
        for (String invalid : new String[]{null, "", "relay://open?foo=bar", "relay://open/",
                "relay://launch?id=", "relay://launch?id=org.xbmc.kodi&extra=1",
                "relay://launch?id=org.xbmc.kodi#Intent", "relay://launch?id=org.xbmc.kodi/",
                "relay://launch?id=org%2exbmc.kodi", "relay://launch?id=org.xbmc.kodi\n",
                "relay://launch?id=org.xbmc.kodi%00", "relay://launch?id=file:///data/",
                "relay://launch?id=org..kodi", "relay://launch?id=org.1kodi",
                "relay://launch?id=org." + "a".repeat(200), "relay://launch?package=org.xbmc.kodi",
                "relay://launch/?id=org.xbmc.kodi", "relay://launch@evil?id=org.xbmc.kodi",
                "intent://launch?id=org.xbmc.kodi", "relay://launch:123?id=org.xbmc.kodi"}) {
            check(RemoteLaunchPolicy.target(invalid) == null);
        }
        Set<String> allow = Set.of("org.xbmc.kodi");
        check(RemoteLaunchPolicy.permitted("relay.app", false, Set.of()));
        check(RemoteLaunchPolicy.permitted("org.xbmc.kodi", true, allow));
        check(!RemoteLaunchPolicy.permitted("org.xbmc.kodi", false, allow));
        check(!RemoteLaunchPolicy.permitted("com.stremio.one", true, allow));
        check(!RemoteLaunchPolicy.permitted("org.xbmc.kodi", true, Set.of()));
        check(!RemoteLaunchPolicy.permitted(null, true, allow));
        check(!RemoteLaunchPolicy.permitted("bad&extra", true, Set.of("bad&extra")));
        check(!RemoteLaunchPolicy.permitted("org.xbmc.kodi", true, null));
        System.out.println("Remote launch policy: " + checks + " checks passed");
    }
}
