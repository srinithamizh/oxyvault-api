package in.srinithamizh.oxyvault.jwt;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

@Component
public class SessionCookie {
    private final boolean secure;
    private final String name;
    private final boolean crossSite;

    public SessionCookie(Environment environment) {
        secure = environment.matchesProfiles("prod");
        crossSite = secure && environment.getProperty("SESSION_COOKIE_CROSS_SITE", Boolean.class, false);
        name = secure ? "__Host-oxyvault" : "oxyvault-session";
    }

    public String read(HttpServletRequest request) {
        var cookie = WebUtils.getCookie(request, name);
        return cookie == null ? null : cookie.getValue();
    }

    public String header(String token, HttpServletRequest request) {
        return ResponseCookie.from(name, token)
                .httpOnly(true).secure(secure || request.isSecure())
                .path("/").sameSite(crossSite ? "None" : "Strict").partitioned(crossSite)
                .maxAge(token.isEmpty() ? 0 : -1)
                .build().toString();
    }
}
