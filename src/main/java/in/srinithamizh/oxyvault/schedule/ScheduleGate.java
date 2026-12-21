package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
@RequiredArgsConstructor
class ScheduleGate implements WebMvcConfigurer {
    private final ScheduleRepository schedules;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                                     jakarta.servlet.http.HttpServletResponse response, Object handler)
                    throws java.io.IOException {
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth == null || !(auth.getPrincipal() instanceof UserPrincipal user)) return true;
                if ("OPTIONS".equals(request.getMethod())) return true;
                String path = request.getRequestURI().substring(request.getContextPath().length());
                if ("GET".equals(request.getMethod()) && (path.equals("/sources") || path.equals("/payments"))) return true;
                if (!schedules.existsByOwnerIdAndFailureIsNotNull(user.getId())) return true;
                response.setStatus(423);
                response.setContentType("application/json");
                response.getWriter().write("{\"message\":\"Resolve the failed scheduled transaction first.\"}");
                return false;
            }
        }).excludePathPatterns("/auth/**", "/finance/changes", "/changes", "/changes/ws", "/profile/appearance", "/error", "/profile", "/health", "/schedules/notifications", "/schedules/*/resolve");
    }
}
