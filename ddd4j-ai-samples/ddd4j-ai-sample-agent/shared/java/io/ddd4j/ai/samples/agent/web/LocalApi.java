package io.ddd4j.ai.samples.agent.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Objects;
import java.util.Set;

/** 仅允许本机客户端和同源页面调用，不对外开放工作空间。 */
@Component
class LocalApi implements WebMvcConfigurer, HandlerInterceptor {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse response, Object handler) {
        String host = req.getServerName();
        String origin = req.getHeader("Origin");
        String expected = req.getScheme() + "://" + req.getHeader("Host");
        if (!Set.of("localhost", "127.0.0.1", "[::1]").contains(host)
                || !Set.of("127.0.0.1", "0:0:0:0:0:0:0:1", "::1").contains(req.getRemoteAddr())
                || (Objects.nonNull(origin) && !expected.equals(origin))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }
        response.setHeader("Cache-Control", "no-store");
        return true;
    }
}
