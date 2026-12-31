package com.yumu.reviewpilot.config;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
@Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE+1)
public class ApiAccessFilter extends OncePerRequestFilter {
    private final SecurityProperties access;
    private final LlmProperties llm;
    private final GitHubProperties github;
    private final com.yumu.reviewpilot.service.StoredSecretScrubber scrubber;
    public ApiAccessFilter(SecurityProperties access,LlmProperties llm,GitHubProperties github,com.yumu.reviewpilot.service.StoredSecretScrubber scrubber) {
        this.access=access;this.llm=llm;this.github=github;this.scrubber=scrubber;
    }
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException {
        String path=req.getServletPath();
        if (path.isEmpty()) path=req.getRequestURI().substring(req.getContextPath().length());
        if(!path.startsWith("/api/")){chain.doFilter(req,res);return;}
        if(!scrubber.isReady()){res.setStatus(503);return;}
        if(path.equals("/api/webhooks/github")){chain.doFilter(req,res);return;}
        String auth=req.getHeader("Authorization");
        String token=auth!=null&&auth.startsWith("Bearer ")?auth.substring(7):"";
        if (equal(token,access.adminToken())) {chain.doFilter(req,res);return;}
        if (equal(token,access.readToken())) {
            if ("GET".equals(req.getMethod())) {chain.doFilter(req,res);return;}
            deny(res,403);return;
        }
        // Explicit offline demo only: no forwarded host trust, no model or GitHub credentials.
        boolean local=Set.of("127.0.0.1","0:0:0:0:0:0:0:1","::1").contains(req.getRemoteAddr());
        boolean demo=access.localDemo()&&access.adminToken().isEmpty()&&access.readToken().isEmpty()
                &&local&&!access.localModelEnabled()&&!llm.isConfigured()&&!github.hasToken()&&!github.hasWebhookSecret()&&!github.writebackEnabled()
                &&access.allowed().isEmpty();
        if(demo && (path.equals("/api/reviews/local-diff") || ("GET".equals(req.getMethod()) && path.startsWith("/api/reviews/")))) {chain.doFilter(req,res);return;}
        deny(res,401);
    }
    static boolean equal(String a,String b) {return !b.isEmpty()&&MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));}
    private static void deny(HttpServletResponse res,int status) throws IOException {
        res.setStatus(status);res.setContentType("application/json");
        res.getWriter().write(status==401?"{\"error\":\"Authentication required\"}":"{\"error\":\"Access denied\"}");
    }
}
