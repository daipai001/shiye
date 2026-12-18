package com.shiye.admin.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebConfigTest {

    private static final String PRODUCTION_ORIGINS =
            "https://shiye.myhyw.asia,https://admin.myhyw.asia";

    @Test
    void allowsConfiguredProductionAdminOrigin() throws Exception {
        FilterRegistrationBean<CorsFilter> bean = new WebConfig().corsFilter(PRODUCTION_ORIGINS);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin/api/v1/auth/login");
        request.addHeader("Origin", "https://admin.myhyw.asia");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        bean.getFilter().doFilter(request, response, chain);

        assertEquals("https://admin.myhyw.asia",
                response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("true", response.getHeader("Access-Control-Allow-Credentials"));
        assertNotNull(chain.getRequest());
    }

    @Test
    void answersPreflightForConfiguredProductionAdminOrigin() throws Exception {
        FilterRegistrationBean<CorsFilter> bean = new WebConfig().corsFilter(PRODUCTION_ORIGINS);
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/admin/api/v1/auth/login");
        request.addHeader("Origin", "https://admin.myhyw.asia");
        request.addHeader("Access-Control-Request-Method", "POST");
        request.addHeader("Access-Control-Request-Headers", "content-type");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        bean.getFilter().doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertEquals("https://admin.myhyw.asia",
                response.getHeader("Access-Control-Allow-Origin"));
        assertTrue(response.getHeader("Access-Control-Allow-Methods").contains("POST"));
        assertNull(chain.getRequest());
    }

    @Test
    void rejectsUnknownOrigin() throws Exception {
        FilterRegistrationBean<CorsFilter> bean = new WebConfig().corsFilter(PRODUCTION_ORIGINS);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin/api/v1/auth/login");
        request.addHeader("Origin", "https://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        bean.getFilter().doFilter(request, response, chain);

        assertEquals(403, response.getStatus());
        assertEquals("Invalid CORS request", response.getContentAsString());
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        assertNull(chain.getRequest());
    }
}
