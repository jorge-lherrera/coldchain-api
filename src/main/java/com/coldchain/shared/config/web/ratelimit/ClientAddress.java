package com.coldchain.shared.config.web.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

@Component
public class ClientAddress {

    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final List<IpAddressMatcher> trustedProxies;

    public ClientAddress(RateLimitProperties properties) {
        this.trustedProxies = properties.trustedProxies().stream()
                .filter(proxy -> !proxy.isBlank())
                .map(IpAddressMatcher::new)
                .toList();
    }

    public String of(HttpServletRequest request) {
        String socketAddress = request.getRemoteAddr();
        if (!trusted(socketAddress)) {
            return socketAddress;
        }
        String forwarded = request.getHeader(FORWARDED_FOR);
        if (forwarded == null || forwarded.isBlank()) {
            return socketAddress;
        }
        String[] hops = forwarded.split(",");
        for (int hop = hops.length - 1; hop >= 0; hop--) {
            String address = hops[hop].trim();
            if (!address.isEmpty() && !trusted(address)) {
                return address;
            }
        }
        return socketAddress;
    }

    private boolean trusted(String address) {
        return trustedProxies.stream().anyMatch(proxy -> matches(proxy, address));
    }

    private static boolean matches(IpAddressMatcher proxy, String address) {
        try {
            return proxy.matches(address);
        } catch (IllegalArgumentException notAnAddress) {
            return false;
        }
    }
}
