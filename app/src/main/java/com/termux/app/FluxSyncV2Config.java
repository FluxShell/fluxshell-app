package com.termux.app;

/** Public build configuration for Sync 2.0 / Relay (no secrets: a public HTTPS address is not a secret). */
final class FluxSyncV2Config {
    private FluxSyncV2Config() {}
    /** Official FluxShell Cloud Relay address; empty until the project owner deploys it. */
    static final String OFFICIAL_CLOUD_URL = "";
}
