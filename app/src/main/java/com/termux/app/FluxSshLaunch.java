package com.termux.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;

/** Builds the flux-ssh argument vector shared by persistent tmux, native tmux and ProxyJump launches. */
final class FluxSshLaunch {
    private FluxSshLaunch() {}

    /**
     * flux-ssh (termux-tools revision 18) parses --native-tmux, --state-id and --identity only before its
     * option loop; --session and every other switch are parsed inside the loop. Therefore --identity must
     * always precede --session, otherwise revision 18 treats --identity as a positional argument, prints
     * Usage and exits with code 2. This ordering works with revision 18 and with older/newer wrappers.
     */
    static String[] build(JSONObject p, String target, int port, String tmuxSession, String jump,
                          String identityPath, String jumpKeyPath, String hostKeyAlias,
                          int retryCount, int keepaliveSeconds, int timeoutSeconds,
                          String stateId, String nativeToken) {
        boolean persistent = p.optBoolean("persistent");
        boolean hasJump = jump != null && !jump.isEmpty();
        boolean hasIdentity = identityPath != null && !identityPath.isEmpty();
        if (!persistent && !hasJump) throw new IllegalArgumentException("flux-ssh requires tmux or ProxyJump");
        if (persistent && (tmuxSession == null || tmuxSession.isEmpty())) throw new IllegalArgumentException("Missing tmux session");
        if (hasJump && (hostKeyAlias == null || hostKeyAlias.isEmpty())) throw new IllegalArgumentException("Jump requires host key alias");

        List<String> args = new ArrayList<>();
        if (persistent) args.add("--tmux");
        // Must stay before --session: flux-ssh revision 18 only recognises --identity before its option loop.
        if (hasIdentity) {
            args.add("--identity");
            args.add(identityPath);
        }
        if (persistent) {
            args.add("--session");
            args.add(tmuxSession);
        }
        if (!persistent) {
            args.addAll(Arrays.asList("--retries", "0", "--keepalive", String.valueOf(keepaliveSeconds), "--connect-timeout", String.valueOf(timeoutSeconds)));
        }
        if (FluxSshAuthMode.explicit(p)) {
            args.add("--target-auth");
            args.add(FluxSshAuthMode.forRole(p, "target"));
            if (hasJump) {
                args.add("--jump-auth");
                args.add(FluxSshAuthMode.forRole(p, "jump"));
            }
        } else if (p.optBoolean("use_agent") || (!persistent && !hasJump)) {
            args.add("--agent");
        }
        if (persistent) {
            args.addAll(Arrays.asList("--retries", String.valueOf(retryCount), "--keepalive", String.valueOf(keepaliveSeconds), "--connect-timeout", String.valueOf(timeoutSeconds)));
        }
        if (hasJump) {
            if (jumpKeyPath != null && !jumpKeyPath.isEmpty()) {
                args.add("--jump-identity");
                args.add(jumpKeyPath);
            }
            args.addAll(Arrays.asList("--jump", jump, "--host-key-alias", hostKeyAlias));
        }
        args.add(target);
        args.add(String.valueOf(port));

        if (persistent && stateId != null && !stateId.isEmpty()) {
            List<String> managed = new ArrayList<>();
            managed.add(args.get(0));
            managed.add("--state-id");
            managed.add(stateId);
            managed.addAll(args.subList(1, args.size()));
            args = managed;
        }
        if (nativeToken != null && !nativeToken.isEmpty()) {
            if (!persistent || args.isEmpty() || !"--tmux".equals(args.get(0))) throw new IllegalStateException("Invalid native tmux arguments");
            List<String> nativeArgs = new ArrayList<>();
            nativeArgs.add("--native-tmux");
            nativeArgs.add(nativeToken);
            nativeArgs.addAll(args.subList(1, args.size()));
            args = nativeArgs;
        }
        return args.toArray(new String[0]);
    }
}
