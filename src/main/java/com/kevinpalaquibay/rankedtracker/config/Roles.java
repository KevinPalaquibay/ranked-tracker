package com.kevinpalaquibay.rankedtracker.config;

/**
 * Conditions for role-specific beans. The poller is the only process that writes derived data,
 * so it must run as exactly one replica (Kubernetes strategy: Recreate). The API role holds no
 * state and scales freely, which is what lets PatchDay canary it.
 */
public final class Roles {

    /** Beans that poll the API, run the engine and write commentary. */
    public static final String POLLER = "'${rt.role:all}' != 'api' and '${rt.mode:run}' == 'run'";

    /** Beans that serve live updates to browsers. */
    public static final String SERVES_LIVE = "'${rt.role:all}' != 'poller' and '${rt.mode:run}' == 'run'";

    private Roles() {}
}
