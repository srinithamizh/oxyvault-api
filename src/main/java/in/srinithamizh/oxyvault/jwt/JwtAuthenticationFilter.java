package in.srinithamizh.oxyvault.jwt;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.CustomUserDetailsService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final SessionCookie cookie;
    public static final String SOCKET_EXPIRY = JwtAuthenticationFilter.class.getName() + ".expiry";
    private final CustomUserDetailsService userDetailsService;

    // An asynchronous response completes on a new servlet dispatch with a fresh security context.
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String token = cookie.read(request);
        boolean login = request.getRequestURI().equals(request.getContextPath() + "/auth/login");
        // Cross-origin scripts need an approved CORS preflight to send this header.
        if ((login || token != null) && !java.util.Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())
                && !"web".equals(request.getHeader("X-OxyVault-Client"))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (token == null && authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            token = authorization.substring(BEARER_PREFIX.length()).trim();
        }
        if (!login && token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            authenticate(token, request);
        }
        var auth = SecurityContextHolder.getContext().getAuthentication();
        String expected = request.getHeader("X-OxyVault-User");
        if (expected != null && auth != null && auth.getPrincipal() instanceof UserPrincipal user
                && !expected.equals(user.getId().toString())) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        // An invalid token simply leaves the request unauthenticated. Protected endpoints then
        // answer 401 via the entry point, while public ones (login, register) keep working even
        // when the client still sends a stale token.
        filterChain.doFilter(request, response);
    }

    private void authenticate(String token, HttpServletRequest request) {
        try {
            Claims claims = jwtService.extractClaims(token);

            String username = claims.getSubject();
            if (username == null || claims.getExpiration() == null) {
                log.debug("Rejected JWT reason=missingSubject");
                return;
            }

            // One database lookup per request: the same row supplies authorities and token version.
            UserPrincipal principal = userDetailsService.loadByUsername(username);

            if (!jwtService.isTokenVersionCurrent(claims, principal)) {
                log.debug("Rejected JWT reason=revoked");
                return;
            }

            UsernamePasswordAuthenticationToken authentication =
                    UsernamePasswordAuthenticationToken.authenticated(
                            principal, null, principal.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

            SecurityContextHolder.getContext().setAuthentication(authentication);
            request.setAttribute(SOCKET_EXPIRY, claims.getExpiration().getTime());

        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException e) {
            log.debug("Rejected JWT reason={}", e.getClass().getSimpleName());
        }
    }
}
