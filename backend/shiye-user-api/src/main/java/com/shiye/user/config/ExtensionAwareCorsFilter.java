package com.shiye.user.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;

/**
 * 用户端 CORS 过滤器。
 *
 * <p>浏览器扩展的 background 请求会携带 {@code Origin: chrome-extension://...} 或
 * {@code moz-extension://...}，但它们依靠 host permission 读取响应，并不需要 CORS。
 * 这里让这类非预检请求直接通过且不返回 CORS 头，避免 Spring 默认的
 * “Invalid CORS request” 403；Web 来源仍走标准 CORS 校验。</p>
 *
 * <p>安全边界仍是 Bearer token：扩展来源不会被授予跨域读取权限，也不会绕过鉴权。</p>
 */
public class ExtensionAwareCorsFilter extends CorsFilter {

    private static final String[] EXTENSION_SCHEMES = {
            "chrome-extension://",
            "moz-extension://",
            "safari-web-extension://",
    };

    public ExtensionAwareCorsFilter(CorsConfigurationSource source) {
        super(source);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (isExtensionOrigin(request.getHeader(HttpHeaders.ORIGIN))) {
            if (CorsUtils.isPreFlightRequest(request)) {
                // 即使配置里误加了扩展来源通配符，也不授予扩展预检 CORS。
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            // 扩展 background 依靠 host permission 读取响应，不需要 CORS 头。
            response.addHeader(HttpHeaders.VARY, HttpHeaders.ORIGIN);
            filterChain.doFilter(request, response);
            return;
        }
        super.doFilterInternal(request, response, filterChain);
    }

    private static boolean isExtensionOrigin(String origin) {
        if (origin == null) {
            return false;
        }
        for (String scheme : EXTENSION_SCHEMES) {
            if (origin.startsWith(scheme)) {
                return true;
            }
        }
        return false;
    }
}
