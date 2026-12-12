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
        URI demo = URI.create(demoServiceUrl);
        if (!isLoopback(target.getHost()) || isLoopback(demo.getHost())) {
            return target;
        }
        int port = demo.getPort() > 0 ? demo.getPort() : target.getPort();
        try {
            return new URI(
                demo.getScheme(),
                null,
                demo.getHost(),
                port,
                target.getPath(),
                target.getQuery(),
                target.getFragment()
            );
        } catch (Exception ex) {
            throw new IllegalArgumentException("Could not resolve demo target", ex);
        }
    }

    static boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("::1");
    }

    static boolean isLinkLocal(String host) {
        if (host == null) {
            return false;
        }
        // 169.254.x.x — link-local range used by cloud metadata services (AWS, GCP, Azure)
        if (host.startsWith("169.254.")) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(host);
            return addr.isLinkLocalAddress();
        } catch (Exception ex) {
            return false;
        }
    }
}
