package in.srinithamizh.oxyvault.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Configuration
class AuthCodeConfig implements WebMvcConfigurer, HandlerInterceptor {
    private final byte[] expected;

    AuthCodeConfig(@Value("${AUTH_SECURITY_CODE}") String code) {
        if (!code.matches("[A-Za-z0-9]{20,128}")) {
            throw new IllegalArgumentException("AUTH_SECURITY_CODE must contain 20–128 letters or digits");
        }
        expected = code.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/auth/login", "/auth/register",
                "/auth/validate-username", "/auth/reset-password");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equals(request.getMethod())) return true;
        String supplied = request.getHeader("X-OxyVault-Code");
        if (supplied != null && MessageDigest.isEqual(expected, supplied.getBytes(StandardCharsets.UTF_8))) return true;
        response.setStatus(403);
        return false;
    }
}
