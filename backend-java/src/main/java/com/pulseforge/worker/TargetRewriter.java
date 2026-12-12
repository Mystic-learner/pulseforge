package com.pulseforge.worker;

import java.net.InetAddress;
import java.net.URI;
import java.util.Set;

public final class TargetRewriter {
    private TargetRewriter() {}

    private static final Set<String> SAFE_HOSTS = Set.of(
        "localhost", "127.0.0.1", "::1", "demo-service", "host.docker.internal"
    );

    public static URI requireHttp(String url) {
        return requireHttp(url, false);
    }

    public static URI requireHttp(String url, boolean allowAnyHost) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("A target URL is required");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Only HTTP(S) targets are allowed");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("Only HTTP(S) targets are allowed");
        }
        String host = uri.getHost();
        if (host == null) {
            throw new IllegalArgumentException("Target URL must include a host");
        }
        if (isLinkLocal(host)) {
            throw new IllegalArgumentException("Link-local and cloud-metadata addresses are not allowed");
        }
        if (!allowAnyHost && !SAFE_HOSTS.contains(host.toLowerCase())) {
            throw new IllegalArgumentException(
                "Host '" + host + "' is not in the allowed list. Set pulseforge.allow-any-host=true to allow external targets."
            );
        }
        return uri;
    }

    public static URI resolve(String url, String demoServiceUrl) {
        return resolve(url, demoServiceUrl, false);
    }

    public static URI resolve(String url, String demoServiceUrl, boolean allowAnyHost) {
        URI target = requireHttp(url, allowAnyHost);
        if (demoServiceUrl == null || demoServiceUrl.isBlank()) {
            return target;
        }
        if (!isLoopback(target.getHost())) {
            return target;
        }
        // target is loopback
        URI demo = URI.create(demoServiceUrl);
        if (isLoopback(demo.getHost())) {
            // Both loopback = running outside Docker; no rewrite needed.
            return target;
        }
        // We're inside Docker (or deployed). Only rewrite the port that matches the demo service.
        // portForMatch: what port the preset URLs use to refer to the demo service (8081 by convention,
        //               or the explicit port in DEMO_SERVICE_URL when one is set).
        // portForUri:   the port to put in the rewritten URI (-1 = omit = use scheme default,
        //               which is correct when DEMO_SERVICE_URL has no port, e.g. on Render).
        int targetPort  = target.getPort() > 0 ? target.getPort() : 80;
        int demoPort    = demo.getPort();                        // -1 when no port in URL
        int portForMatch = demoPort > 0 ? demoPort : 8081;      // convention: :8081 → demo
        int portForUri   = demoPort;                             // -1 → scheme default (443/80)
        if (targetPort != portForMatch) {
            throw new IllegalArgumentException(
                "Inside Docker, localhost refers to the API container. "
                + "Use host.docker.internal:" + targetPort + " to reach a service on your machine."
            );
        }
        try {
            return new URI(
                demo.getScheme(), null, demo.getHost(), portForUri,
                target.getPath(), target.getQuery(), target.getFragment()
            );
        } catch (Exception ex) {
            throw new IllegalArgumentException("Could not resolve demo target", ex);
        }
    }

    static boolean isLoopback(String host) {
        if (host == null) return false;
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1");
    }

    static boolean isLinkLocal(String host) {
        if (host == null) return false;
        if (host.startsWith("169.254.")) return true;
        try {
            return InetAddress.getByName(host).isLinkLocalAddress();
        } catch (Exception ex) {
            return false;
        }
    }
}
