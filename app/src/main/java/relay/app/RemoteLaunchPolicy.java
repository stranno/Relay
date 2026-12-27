package relay.app;

import java.util.Set;
import java.util.regex.Pattern;

/** Pure parsing and authorization for the public local deep-link entry point. */
final class RemoteLaunchPolicy {
    static final String SELF = "relay.app";
    private static final String OPEN = "relay://open";
    private static final String PREFIX = "relay://launch?id=";
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    private RemoteLaunchPolicy() {}

    static boolean validPackage(String id) {
        return id != null && id.length() <= 200 && PACKAGE.matcher(id).matches();
    }

    /** Return a launcher package only for an exact, supported URI. No decoding or nested intent syntax. */
    static String target(String uri) {
        if (OPEN.equals(uri)) return SELF;
        if (uri == null || !uri.startsWith(PREFIX) || uri.length() > PREFIX.length() + 200) return null;
        String id = uri.substring(PREFIX.length());
        return validPackage(id) ? id : null;
    }

    static boolean permitted(String id, boolean enabled, Set<String> allowed) {
        if (!validPackage(id)) return false;
        return SELF.equals(id) || (enabled && allowed != null && allowed.contains(id));
    }
}
