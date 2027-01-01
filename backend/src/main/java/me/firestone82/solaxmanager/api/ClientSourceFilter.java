package me.firestone82.solaxmanager.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import me.firestone82.solaxmanager.activity.ClientSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Notes which device an API request came from, so what it changes is logged with it: the name
 * the dashboard sends in {@value #NAME_HEADER} (URL-encoded - a header is ASCII), the browser
 * from the User-Agent and the client's address.
 */
@Component
public class ClientSourceFilter extends OncePerRequestFilter {

    public static final String NAME_HEADER = "X-Device-Name";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        ClientSource.bind(ClientSource.of(name(request), request.getHeader("User-Agent"), address(request)));
        try {
            chain.doFilter(request, response);
        } finally {
            ClientSource.unbind();
        }
    }

    private static String name(HttpServletRequest request) {
        String header = request.getHeader(NAME_HEADER);
        if (header == null) {
            return null;
        }
        try {
            return URLDecoder.decode(header, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return header;
        }
    }

    /** The client's address; behind a proxy on this machine, the address it forwarded. */
    private static String address(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank() && isLoopback(remote)) {
            return forwarded.split(",")[0].strip();
        }
        return remote;
    }

    private static boolean isLoopback(String address) {
        return address != null && (address.startsWith("127.") || address.equals("::1") || address.equals("0:0:0:0:0:0:0:1"));
    }
}
